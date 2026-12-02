package com.headmon.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.TextureView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.headmon.app.data.AppDatabase
import com.headmon.app.data.SessionLog
import com.headmon.app.thermal.ThermalCameraController
import com.headmon.app.thermal.ThermalConfig
import com.headmon.app.thermal.ThermalDiagnostics
import com.headmon.app.thermal.ThermalFrameAnalyzer
import com.headmon.app.thermal.ThermalHeadTrackingSource
import com.headmon.app.thermal.ThermalMetrics
import com.headmon.app.thermal.ThermalMlFrameAnalyzer
import com.headmon.app.thermal.ThermalTrackingEvent
import com.headmon.app.tracking.HeadPoseFrame
import com.headmon.app.util.AppLogger
import com.headmon.app.util.PoseAnalyzer
import com.jiangdg.ausbc.widget.AspectRatioTextureView
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

private const val FACE_STABLE_MS = 2000L
private const val HISTORY_SIZE = 10
private const val THERMAL_ALERT_HOLD_MS_CAMERA = 1500L

private data class ThermalDebugSnapshot(
    val pose: HeadPoseFrame,
    val metrics: ThermalMetrics,
    val raw: ThermalMetrics,
    val diagnostics: ThermalDiagnostics
)

@Composable
fun MonitoringScreen(
    patientName: String,
    db: AppDatabase,
    onStopMonitoring: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("headmon_prefs", Context.MODE_PRIVATE) }

    val soundEnabled by remember { mutableStateOf(prefs.getBoolean("sound_enabled", true)) }
    val detectionMode by remember { mutableStateOf(prefs.getString("detection_mode", "BOTH") ?: "BOTH") }
    val inputSource by remember { mutableStateOf(prefs.getString("input_source", "CAMERA") ?: "CAMERA") }
    val showPoseCard by remember { mutableStateOf(prefs.getBoolean("show_pose_card", false)) }
    val debugOverlayEnabled by remember {
        mutableStateOf(prefs.getBoolean(ThermalConfig.KEY_DEBUG_OVERLAY, false))
    }
    val thermalConfig = remember { ThermalConfig.from(prefs) }
    // Читаем порог из настроек (по умолчанию 20). Используется в режиме камеры.
    val deviationThreshold by remember { mutableStateOf(prefs.getFloat("deviation_threshold", 20f)) }

    var isFrontCamera by remember { mutableStateOf(false) }

    var currentAngles by remember { mutableStateOf<Triple<Float, Float, Float>?>(null) }
    var baselineAngles by remember { mutableStateOf<Triple<Float, Float, Float>?>(null) }

    var currentPoseAngle by remember { mutableStateOf<Float?>(null) }
    var baselinePoseAngle by remember { mutableStateOf<Float?>(null) }

    var statusText by remember { mutableStateOf("Ожидание...") }
    var isDeviated by remember { mutableStateOf(false) }
    var isSoundPlaying by remember { mutableStateOf(false) }
    var thermalConfidence by remember { mutableStateOf<Float?>(null) }
    var thermalOffset by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var thermalAreaPct by remember { mutableStateOf<Float?>(null) }
    var thermalRawAngles by remember { mutableStateOf<Triple<Float, Float, Float>?>(null) }
    var thermalDebugSnapshot by remember { mutableStateOf<ThermalDebugSnapshot?>(null) }

    var baselineOffset by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var baselineAreaPct by remember { mutableStateOf<Float?>(null) }
    var calibrationTimeMs by remember { mutableLongStateOf(0L) }
    var isCalibrating by remember { mutableStateOf(false) }
    var thermalAlarmLatched by remember { mutableStateOf(false) }
    var deviationClearStartTime by remember { mutableLongStateOf(0L) }

    val calibrationAngles = remember { mutableListOf<Triple<Float, Float, Float>>() }
    val calibrationOffsets = remember { mutableListOf<Pair<Float, Float>>() }
    val calibrationAreas = remember { mutableListOf<Float>() }
    val thermalSourceRef = remember { arrayOfNulls<ThermalHeadTrackingSource>(1) }
    val evalLogThrottle = remember { longArrayOf(0L) }

    val toneGenerator = remember { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }
    val currentMinuteLogs = remember { Collections.synchronizedList(mutableListOf<Float>()) }

    var lastFaceSeenTime by remember { mutableLongStateOf(0L) }
    var lastThermalSeenTime by remember { mutableLongStateOf(0L) }
    var faceStableTime by remember { mutableLongStateOf(0L) }
    var deviationStartTime by remember { mutableLongStateOf(0L) }
    val angleHistory = remember { mutableListOf<Triple<Float, Float, Float>>() }

    LaunchedEffect(debugOverlayEnabled) {
        AppLogger.setVerbose(debugOverlayEnabled)
    }

    LaunchedEffect(patientName) {
        AppLogger.log(
            "MONITOR",
            "Started monitoring for patient: $patientName. Source: $inputSource. " +
                "Mode: $detectionMode. Threshold: $deviationThreshold. " +
                "Thermal: method=${thermalConfig.analysisMethod}, metric=${thermalConfig.metricMode}, " +
                "yaw=${thermalConfig.yawThreshold}/${thermalConfig.useYaw}, " +
                "pitch=${thermalConfig.pitchThreshold}/${thermalConfig.usePitch}, " +
                "roll=${thermalConfig.rollThreshold}/${thermalConfig.useRoll}, " +
                "combine=${thermalConfig.combineMode}, fov=${thermalConfig.horizontalFovDeg}"
        )
    }

    LaunchedEffect(inputSource, detectionMode) {
        if (inputSource == "CAMERA" && (detectionMode == "POSE" || detectionMode == "BOTH")) {
            PoseAnalyzer.init(context) { angle ->
                currentPoseAngle = angle
            }
        }
    }

    LaunchedEffect(isSoundPlaying, soundEnabled) {
        if (isSoundPlaying && soundEnabled) {
            while (isSoundPlaying && soundEnabled) {
                toneGenerator.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 300)
                delay(1000)
            }
        } else {
            toneGenerator.stopTone()
        }
    }

    DisposableEffect(toneGenerator) {
        onDispose { toneGenerator.release() }
    }

    // --- Камера: Face + Pose ---
    LaunchedEffect(
        inputSource,
        currentAngles,
        currentPoseAngle,
        lastFaceSeenTime,
        baselineAngles,
        baselinePoseAngle,
        deviationThreshold
    ) {
        if (inputSource != "CAMERA") return@LaunchedEffect

        if (detectionMode == "FACE") {
            if (currentAngles != null) statusText = "Лицо обнаружено"
            else if (System.currentTimeMillis() - lastFaceSeenTime > 2000) statusText = "Лицо не обнаружено"
        } else if (detectionMode == "POSE") {
            if (currentPoseAngle != null) statusText = "Тело обнаружено"
            else statusText = "Тело не обнаружено"
        } else if (detectionMode == "BOTH") {
            if (currentAngles != null) statusText = "Лицо обнаружено"
            else if (currentPoseAngle != null) statusText = "Тело обнаружено (Pose)"
            else statusText = "Лицо и тело не обнаружены"
        }

        val now = System.currentTimeMillis()

        if (currentAngles != null && baselineAngles != null) {
            val (yaw, pitch, roll) = currentAngles!!
            val (bYaw, bPitch, bRoll) = baselineAngles!!
            val deltaYaw = calculateAngleDelta(yaw, bYaw)
            val deltaPitch = calculateAngleDelta(pitch, bPitch)
            val deltaRoll = calculateAngleDelta(roll, bRoll)
            val maxDelta = maxOf(deltaYaw, deltaPitch, deltaRoll)

            if (maxDelta > deviationThreshold) {
                if (deviationStartTime == 0L) deviationStartTime = now
                if (now - deviationStartTime > THERMAL_ALERT_HOLD_MS_CAMERA) {
                    if (!isSoundPlaying) AppLogger.log("ALERT", "Face deviation detected!")
                    isSoundPlaying = true
                }
                isDeviated = true
            } else {
                if (isSoundPlaying && (currentPoseAngle == null || baselinePoseAngle == null)) {
                    isSoundPlaying = false
                    AppLogger.log("ALERT", "Face deviation returned to normal.")
                }
                if (currentPoseAngle == null) {
                    isDeviated = false
                    deviationStartTime = 0L
                }
            }
            currentMinuteLogs.add(maxDelta)
        }

        val shouldCheckPose = (detectionMode == "POSE") || (detectionMode == "BOTH" && currentAngles == null)
        if (shouldCheckPose && currentPoseAngle != null && baselinePoseAngle != null) {
            val deltaPose = calculateAngleDelta(currentPoseAngle!!, baselinePoseAngle!!)

            if (deltaPose > deviationThreshold) {
                if (deviationStartTime == 0L) deviationStartTime = now
                if (now - deviationStartTime > THERMAL_ALERT_HOLD_MS_CAMERA) {
                    if (!isSoundPlaying) AppLogger.log("ALERT", "Pose deviation detected!")
                    isSoundPlaying = true
                }
                isDeviated = true
            } else {
                if (isSoundPlaying && (currentAngles == null || baselineAngles == null)) {
                    isSoundPlaying = false
                    AppLogger.log("ALERT", "Pose deviation returned to normal.")
                }
                if (currentAngles == null) {
                    isDeviated = false
                    deviationStartTime = 0L
                }
            }
            currentMinuteLogs.add(deltaPose)
        }
    }

    // --- Тепловизор: раздельные оси, режимы метрик, гистерезис ---
    LaunchedEffect(
        inputSource,
        currentAngles,
        thermalOffset,
        thermalAreaPct,
        baselineAngles,
        baselineOffset,
        baselineAreaPct,
        lastThermalSeenTime,
        thermalConfig,
        calibrationTimeMs,
        soundEnabled
    ) {
        if (inputSource != "THERMAL") return@LaunchedEffect

        val now = System.currentTimeMillis()
        val current = currentAngles
        val baseline = baselineAngles

        if (current == null) {
            if (now - lastThermalSeenTime > 2000 && thermalAlarmLatched) {
                thermalAlarmLatched = false
                isDeviated = false
                isSoundPlaying = false
                deviationStartTime = 0L
                deviationClearStartTime = 0L
                AppLogger.log("THERMAL_ALERT", "RETURN: head lost")
            }
            return@LaunchedEffect
        }
        if (baseline == null) return@LaunchedEffect

        val deltaYaw = calculateAngleDelta(current.first, baseline.first)
        val deltaPitch = calculateAngleDelta(current.second, baseline.second)
        val deltaRoll = calculateRollDelta(current.third, baseline.third)

        val currentOffset = thermalOffset
        val absoluteBaselineOffset = baselineOffset
        val deltaDx = if (currentOffset != null && absoluteBaselineOffset != null) {
            abs(currentOffset.first - absoluteBaselineOffset.first)
        } else null
        val deltaDy = if (currentOffset != null && absoluteBaselineOffset != null) {
            abs(currentOffset.second - absoluteBaselineOffset.second)
        } else null
        val deltaArea = if (thermalAreaPct != null && baselineAreaPct != null) {
            abs(thermalAreaPct!! - baselineAreaPct!!)
        } else null

        val checks = if (thermalConfig.analysisMethod == ThermalConfig.AnalysisMethod.ML) {
            buildMlChecks(
                config = thermalConfig,
                deltaYaw = deltaYaw,
                deltaPitch = deltaPitch,
                deltaAreaPct = deltaArea
            )
        } else {
            buildThermalChecks(
                config = thermalConfig,
                deltaYaw = deltaYaw,
                deltaPitch = deltaPitch,
                deltaRoll = deltaRoll,
                deltaDx = deltaDx,
                deltaDy = deltaDy,
                deltaAreaPct = deltaArea
            )
        }
        if (checks.isEmpty()) return@LaunchedEffect

        val ratios = checks.map { it.second }
        val maxRatio = ratios.maxOrNull() ?: 0f
        val minRatio = ratios.minOrNull() ?: 0f
        val trigger = when (thermalConfig.combineMode) {
            ThermalConfig.CombineMode.ANY, ThermalConfig.CombineMode.MAX -> maxRatio > 1f
            ThermalConfig.CombineMode.ALL -> minRatio > 1f
        }
        val clearThreshold = thermalConfig.clearThresholdPct.coerceIn(0f, 1f)
        val cleared = when (thermalConfig.combineMode) {
            ThermalConfig.CombineMode.ANY, ThermalConfig.CombineMode.MAX -> maxRatio <= clearThreshold
            ThermalConfig.CombineMode.ALL -> minRatio <= clearThreshold
        }

        val graceActive = now - calibrationTimeMs < thermalConfig.calibrationGraceMs
        val checkDetails = checks.joinToString(", ") { (name, ratio) ->
            String.format(Locale.US, "%s=%.2f", name, ratio)
        }
        if (debugOverlayEnabled && now - evalLogThrottle[0] > 1_000) {
            evalLogThrottle[0] = now
            AppLogger.log(
                "THERMAL_EVAL",
                String.format(
                    Locale.US,
                    "method=%s, delta=(%.1f,%.1f,%.1f), dOffset=(%s,%s), dArea=%s, checks={%s}, " +
                        "max=%.2f, min=%.2f, mode=%s, combine=%s, grace=%b, latched=%b",
                    thermalConfig.analysisMethod,
                    deltaYaw, deltaPitch, deltaRoll,
                    deltaDx?.let { String.format(Locale.US, "%.3f", it) } ?: "-",
                    deltaDy?.let { String.format(Locale.US, "%.3f", it) } ?: "-",
                    deltaArea?.let { String.format(Locale.US, "%.2f", it) } ?: "-",
                    checkDetails, maxRatio, minRatio, thermalConfig.metricMode,
                    thermalConfig.combineMode, graceActive, thermalAlarmLatched
                )
            )
        }

        currentMinuteLogs.add(
            maxOf(
                if (thermalConfig.useYaw) deltaYaw else 0f,
                if (thermalConfig.usePitch) deltaPitch else 0f,
                if (thermalConfig.useRoll) deltaRoll else 0f
            )
        )

        if (graceActive) return@LaunchedEffect

        if (trigger) {
            deviationClearStartTime = 0L
            if (deviationStartTime == 0L) deviationStartTime = now
            if (now - deviationStartTime >= thermalConfig.deviationDelayMs && !thermalAlarmLatched) {
                thermalAlarmLatched = true
                isDeviated = true
                isSoundPlaying = true
                AppLogger.log(
                    "THERMAL_ALERT",
                    String.format(
                        Locale.US,
                        "TRIGGER: %s | baseline=(%.1f,%.1f,%.1f) current=(%.1f,%.1f,%.1f) " +
                            "delta=(%.1f,%.1f,%.1f) maxRatio=%.2f",
                        checkDetails,
                        baseline.first, baseline.second, baseline.third,
                        current.first, current.second, current.third,
                        deltaYaw, deltaPitch, deltaRoll, maxRatio
                    )
                )
            }
        } else if (cleared) {
            deviationStartTime = 0L
            if (thermalAlarmLatched) {
                if (deviationClearStartTime == 0L) deviationClearStartTime = now
                if (now - deviationClearStartTime >= thermalConfig.returnDelayMs) {
                    thermalAlarmLatched = false
                    isDeviated = false
                    isSoundPlaying = false
                    deviationClearStartTime = 0L
                    AppLogger.log(
                        "THERMAL_ALERT",
                        String.format(
                            Locale.US,
                            "RETURN: %s | delta=(%.1f,%.1f,%.1f) maxRatio=%.2f",
                            checkDetails, deltaYaw, deltaPitch, deltaRoll, maxRatio
                        )
                    )
                }
            }
        } else {
            deviationClearStartTime = 0L
        }
    }

    val executor = remember { Executors.newSingleThreadExecutor() }

    val landmarker = remember(inputSource, detectionMode) {
        if (inputSource != "CAMERA" || detectionMode == "POSE") return@remember null

        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("face_landmarker.task")
            .setDelegate(Delegate.CPU)
            .build()

        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setOutputFacialTransformationMatrixes(true)
            .setResultListener { result: FaceLandmarkerResult, _ ->
                val matricesOptional = result.facialTransformationMatrixes()

                if (matricesOptional.isPresent && matricesOptional.get().isNotEmpty()) {
                    val now = System.currentTimeMillis()
                    lastFaceSeenTime = now
                    if (faceStableTime == 0L) faceStableTime = now

                    val matrix = matricesOptional.get()[0]
                    val (rawYaw, rawPitch, rawRoll) = matrixToEulerAngles(matrix)

                    var isValidFrame = true
                    if (angleHistory.isNotEmpty()) {
                        val last = angleHistory.last()
                        if (abs(rawYaw - last.first) > 45f ||
                            abs(rawPitch - last.second) > 45f ||
                            abs(rawRoll - last.third) > 45f) {
                            isValidFrame = false
                        }
                    }

                    if (isValidFrame) {
                        angleHistory.add(Triple(rawYaw, rawPitch, rawRoll))
                        if (angleHistory.size > HISTORY_SIZE) angleHistory.removeAt(0)
                    }
                    if (angleHistory.isEmpty()) {
                        angleHistory.add(Triple(rawYaw, rawPitch, rawRoll))
                    }

                    val smoothYaw = angleHistory.map { it.first }.average().toFloat()
                    val smoothPitch = angleHistory.map { it.second }.average().toFloat()
                    val smoothRoll = angleHistory.map { it.third }.average().toFloat()

                    currentAngles = Triple(smoothYaw, smoothPitch, smoothRoll)
                }
            }
            .setErrorListener { error ->
                AppLogger.log("MEDIAPIPE", "Error: ${error.message}")
            }
            .build()
        FaceLandmarker.createFromOptions(context, options)
    }

    DisposableEffect(landmarker) {
        onDispose { landmarker?.close() }
    }

    val thermalPreviewView = remember { AspectRatioTextureView(context) }
    var thermalSurfaceReady by remember { mutableStateOf(false) }

    fun finalizeThermalCalibration() {
        if (calibrationAngles.isEmpty()) return
        val avgYaw = calibrationAngles.map { it.first }.average().toFloat()
        val avgPitch = calibrationAngles.map { it.second }.average().toFloat()
        val avgRoll = averageRollDegrees(calibrationAngles.map { it.third })
        baselineAngles = Triple(avgYaw, avgPitch, avgRoll)
        baselinePoseAngle = null
        baselineOffset = calibrationOffsets.takeIf { it.isNotEmpty() }?.let { samples ->
            Pair(
                samples.map { it.first }.average().toFloat(),
                samples.map { it.second }.average().toFloat()
            )
        }
        baselineAreaPct = calibrationAreas.takeIf { it.isNotEmpty() }?.average()?.toFloat()
        isCalibrating = false
        calibrationTimeMs = System.currentTimeMillis()
        deviationStartTime = 0L
        deviationClearStartTime = 0L
        thermalAlarmLatched = false
        isDeviated = false
        isSoundPlaying = false
        thermalSourceRef[0]?.resetAnalyzer()
        AppLogger.log(
            "CALIBRATION",
            String.format(
                Locale.US,
                "THERMAL baseline from %d frames: angles=(%.2f,%.2f,%.2f), " +
                    "offset=%s, area=%s",
                calibrationAngles.size, avgYaw, avgPitch, avgRoll,
                baselineOffset?.let { String.format(Locale.US, "(%.3f,%.3f)", it.first, it.second) } ?: "-",
                baselineAreaPct?.let { String.format(Locale.US, "%.2f%%", it) } ?: "-"
            )
        )
        calibrationAngles.clear()
        calibrationOffsets.clear()
        calibrationAreas.clear()
    }

    fun handleThermalEvent(event: ThermalTrackingEvent) {
        when (event) {
            is ThermalTrackingEvent.CameraState -> statusText = formatThermalCameraState(event)
            is ThermalTrackingEvent.Device -> statusText = if (event.name == null) {
                "Тепловизор не найден. Подключите устройство по OTG."
            } else {
                "Тепловизор: ${event.name}"
            }

            is ThermalTrackingEvent.Pose -> {
                statusText = if (thermalConfig.analysisMethod == ThermalConfig.AnalysisMethod.ML) {
                    "Голова обнаружена (тепловизор, ML)"
                } else {
                    "Голова обнаружена (тепловизор, CV)"
                }
                val poseAngles = Triple(
                    event.pose.yaw ?: 0f,
                    event.pose.pitch ?: 0f,
                    event.pose.roll ?: 0f
                )
                currentAngles = poseAngles
                thermalRawAngles = Triple(
                    event.raw.yawDeg,
                    event.raw.pitchDeg,
                    event.raw.rollDeg
                )
                thermalConfidence = event.metrics.confidence
                thermalOffset = event.pose.dx?.let { dx ->
                    event.pose.dy?.let { dy -> Pair(dx, dy) }
                }
                thermalAreaPct = event.metrics.areaRatio * 100f
                if (debugOverlayEnabled) {
                    thermalDebugSnapshot = ThermalDebugSnapshot(
                        pose = event.pose,
                        metrics = event.metrics,
                        raw = event.raw,
                        diagnostics = event.diagnostics
                    )
                }
                val now = System.currentTimeMillis()
                lastFaceSeenTime = now
                lastThermalSeenTime = now
                if (faceStableTime == 0L) faceStableTime = now

                if (isCalibrating) {
                    calibrationAngles.add(poseAngles)
                    thermalOffset?.let { calibrationOffsets.add(it) }
                    thermalAreaPct?.let { calibrationAreas.add(it) }
                    if (calibrationAngles.size >= thermalConfig.calibrationFrames) {
                        finalizeThermalCalibration()
                    }
                } else if (thermalConfig.baselineDriftRate > 0f) {
                    val rate = thermalConfig.baselineDriftRate.coerceIn(0f, 0.5f)
                    baselineAngles = baselineAngles?.let { lerpTriple(it, poseAngles, rate) }
                    baselineOffset = lerpPair(baselineOffset, thermalOffset, rate)
                    baselineAreaPct = lerpFloat(baselineAreaPct, thermalAreaPct, rate)
                }
            }

            ThermalTrackingEvent.NoHead -> {
                statusText = "Голова не обнаружена"
                currentAngles = null
                thermalConfidence = null
                thermalOffset = null
                thermalAreaPct = null
                thermalRawAngles = null
                thermalDebugSnapshot = null
                faceStableTime = 0L
            }

            ThermalTrackingEvent.Ffc -> {
                statusText = "FFC: стабилизация..."
                calibrationTimeMs = System.currentTimeMillis()
                if (isCalibrating) {
                    calibrationAngles.clear()
                    calibrationOffsets.clear()
                    calibrationAreas.clear()
                }
            }
            is ThermalTrackingEvent.Error -> statusText = "Ошибка: ${event.message}"
        }
    }

    val thermalSource = remember(inputSource, thermalConfig.analysisMethod) {
        if (inputSource != "THERMAL") {
            null
        } else {
            val analyzer = when (thermalConfig.analysisMethod) {
                ThermalConfig.AnalysisMethod.CV -> ThermalFrameAnalyzer(config = thermalConfig)
                ThermalConfig.AnalysisMethod.ML -> runCatching {
                    ThermalMlFrameAnalyzer(context, thermalConfig)
                }.getOrElse { error ->
                    AppLogger.log("THERMAL_ML", "ML init failed, fallback to CV: ${error.message}")
                    ThermalFrameAnalyzer(config = thermalConfig)
                }
            }
            ThermalHeadTrackingSource(
                context = context,
                analyzer = analyzer,
                previewView = thermalPreviewView,
                onEvent = { event -> handleThermalEvent(event) }
            )
        }
    }

    SideEffect {
        thermalSourceRef[0] = thermalSource
    }

    DisposableEffect(thermalSource) {
        val source = thermalSource
        onDispose { source?.release() }
    }

    LaunchedEffect(thermalSource, thermalSurfaceReady, lifecycleOwner) {
        if (thermalSource == null) return@LaunchedEffect
        val lifecycle = lifecycleOwner.lifecycle
        fun startIfReady() {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && thermalSurfaceReady) {
                thermalSource.start()
            }
        }
        val observer = object : LifecycleEventObserver {
            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                when (event) {
                    Lifecycle.Event.ON_RESUME -> startIfReady()
                    Lifecycle.Event.ON_PAUSE -> thermalSource.stop()
                    else -> Unit
                }
            }
        }
        lifecycle.addObserver(observer)
        startIfReady()
        try {
            awaitCancellation()
        } finally {
            lifecycle.removeObserver(observer)
            thermalSource.stop()
        }
    }

    val previewView = remember { PreviewView(context) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    LaunchedEffect(inputSource, isFrontCamera, detectionMode) {
        if (inputSource != "CAMERA") {
            cameraProvider?.unbindAll()
            return@LaunchedEffect
        }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            val provider = cameraProviderFuture.get()
            provider.unbindAll()
            cameraProvider = provider

            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()

            imageAnalysis.setAnalyzer(executor) { imageProxy: ImageProxy ->
                var bitmap = imageProxy.toBitmap()

                val rotationDegrees = imageProxy.imageInfo.rotationDegrees
                if (rotationDegrees != 0) {
                    val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                    bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                }

                if (landmarker != null) {
                    val mpImage = BitmapImageBuilder(bitmap).build()
                    landmarker.detectAsync(mpImage, imageProxy.imageInfo.timestamp)
                }

                if (detectionMode == "POSE" || detectionMode == "BOTH") {
                    PoseAnalyzer.detect(bitmap, imageProxy.imageInfo.timestamp)
                }

                imageProxy.close()
            }

            val cameraSelector = if (isFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            try {
                provider.bindToLifecycle(lifecycleOwner, cameraSelector, preview, imageAnalysis)
                AppLogger.log("CAMERA", "Camera bound: ${if (isFrontCamera) "FRONT" else "BACK"}")
            } catch (e: Exception) {
                AppLogger.log("CAMERA", "Bind failed: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    DisposableEffect(Unit) {
        onDispose { cameraProvider?.unbindAll() }
    }

    val hasBaseline = baselineAngles != null || baselinePoseAngle != null
    LaunchedEffect(hasBaseline) {
        if (hasBaseline) {
            AppLogger.log("DB", "Baseline set: Face=$baselineAngles, Pose=$baselinePoseAngle")
            while (true) {
                delay(60_000)
                try {
                    var maxDev = 0f
                    var hasData = false

                    synchronized(currentMinuteLogs) {
                        if (currentMinuteLogs.isNotEmpty()) {
                            maxDev = currentMinuteLogs.maxOrNull() ?: 0f
                            hasData = true
                            currentMinuteLogs.clear()
                        }
                    }

                    if (hasData) {
                        db.sessionLogDao().insert(
                            SessionLog(
                                patientName = patientName,
                                timestamp = System.currentTimeMillis(),
                                maxDeviation = maxDev,
                                isDeviated = isDeviated
                            )
                        )
                        AppLogger.log("DB", "Saved minute log: maxDev=$maxDev, isDev=${isDeviated}")
                    }
                } catch (e: Exception) {
                    AppLogger.log("DB", "Failed to save log: ${e.message}")
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (inputSource == "THERMAL") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .align(Alignment.Center)
            ) {
                AndroidView(
                    factory = {
                        thermalPreviewView.apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(
                                    surface: SurfaceTexture,
                                    width: Int,
                                    height: Int
                                ) {
                                    thermalSurfaceReady = true
                                    thermalSource?.start()
                                }

                                override fun onSurfaceTextureSizeChanged(
                                    surface: SurfaceTexture,
                                    width: Int,
                                    height: Int
                                ) = Unit

                                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                    thermalSurfaceReady = false
                                    thermalSource?.stop()
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (debugOverlayEnabled) {
                    val snapshot = thermalDebugSnapshot
                    if (snapshot != null) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val frameWidth = snapshot.diagnostics.frameWidth.toFloat()
                            val frameHeight = snapshot.diagnostics.frameHeight.toFloat()
                            if (frameWidth <= 0f || frameHeight <= 0f) return@Canvas
                            val sx = size.width / frameWidth
                            val sy = size.height / frameHeight
                            val box = snapshot.metrics.bbox
                            val left = box.left * sx
                            val top = box.top * sy
                            val right = box.right * sx
                            val bottom = box.bottom * sy
                            drawRect(
                                color = Color.Green,
                                topLeft = Offset(left, top),
                                size = Size((right - left).coerceAtLeast(0f), (bottom - top).coerceAtLeast(0f)),
                                style = Stroke(width = 2f)
                            )
                            val cx = (left + right) / 2f
                            val cy = (top + bottom) / 2f
                            drawCircle(color = Color.Yellow, radius = 5f, center = Offset(cx, cy))
                            val angleRad = Math.toRadians(snapshot.metrics.rollDeg.toDouble())
                            val length = max(box.width, box.height) * 0.5f * sx
                            drawLine(
                                color = Color.Cyan,
                                start = Offset(
                                    cx - (length * kotlin.math.cos(angleRad)).toFloat(),
                                    cy - (length * kotlin.math.sin(angleRad)).toFloat()
                                ),
                                end = Offset(
                                    cx + (length * kotlin.math.cos(angleRad)).toFloat(),
                                    cy + (length * kotlin.math.sin(angleRad)).toFloat()
                                ),
                                strokeWidth = 2f
                            )
                        }
                    }
                }
            }
        } else {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        }

        if (baselineAngles != null || baselinePoseAngle != null) {
            Box(modifier = Modifier.fillMaxSize().background(if (isDeviated) Color.Red.copy(alpha = 0.3f) else Color.Green.copy(alpha = 0.1f)))
        }

        // Табло с координатами и debug overlay — в левом нижнем углу.
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, bottom = 8.dp)
                .widthIn(max = 300.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showPoseCard) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
                    )
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text("Пациент: $patientName", style = MaterialTheme.typography.titleSmall)
                        val sourceLabel = if (inputSource == "THERMAL") "Тепловизор" else "Камера ($detectionMode)"
                        Text(
                            "Источник: $sourceLabel, Порог: ${deviationThreshold.toInt()}°",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(statusText, style = MaterialTheme.typography.bodySmall)
                        currentAngles?.let { (yaw, pitch, roll) ->
                            Spacer(Modifier.height(4.dp))
                            Text("Yaw: %.1f°".format(Locale.US, yaw), style = MaterialTheme.typography.bodySmall)
                            Text("Pitch: %.1f°".format(Locale.US, pitch), style = MaterialTheme.typography.bodySmall)
                            Text("Roll: %.1f°".format(Locale.US, roll), style = MaterialTheme.typography.bodySmall)
                        }
                        if (inputSource == "THERMAL") {
                            thermalConfidence?.let { confidence ->
                                Text(
                                    "Confidence: %.2f".format(Locale.US, confidence),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            thermalOffset?.let { (dx, dy) ->
                                Text(
                                    "DX: %.3f  DY: %.3f".format(Locale.US, dx, dy),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            baselineAngles?.let { (by, bp, br) ->
                                Text(
                                    "База: %.1f / %.1f / %.1f".format(Locale.US, by, bp, br),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                        currentPoseAngle?.let { angle ->
                            Text(
                                "Pose: %.1f°".format(Locale.US, angle),
                                color = MaterialTheme.colorScheme.secondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (baselineAngles != null || baselinePoseAngle != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (isDeviated) "ОТКЛОНЕНИЕ!" else "Положение в норме",
                                color = if (isDeviated) Color.Red else Color(0xFF388E3C),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            if (debugOverlayEnabled) {
                ThermalDebugCard(
                    config = thermalConfig,
                    current = currentAngles,
                    baseline = baselineAngles,
                    raw = thermalRawAngles,
                    offset = thermalOffset,
                    baselineOffset = baselineOffset,
                    areaPct = thermalAreaPct,
                    baselineAreaPct = baselineAreaPct,
                    snapshot = thermalDebugSnapshot,
                    isDeviated = isDeviated,
                    latched = thermalAlarmLatched,
                    calibrationTimeMs = calibrationTimeMs,
                    graceMs = thermalConfig.calibrationGraceMs
                )
            }
        }

        Column(
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (baselineAngles == null && baselinePoseAngle == null) {
                val canCalibrateFace = currentAngles != null && (System.currentTimeMillis() - faceStableTime > FACE_STABLE_MS)
                val canCalibratePose = currentPoseAngle != null
                val canCalibrateThermal = currentAngles != null && !isCalibrating

                Button(
                    onClick = {
                        if (inputSource == "THERMAL") {
                            calibrationAngles.clear()
                            calibrationOffsets.clear()
                            calibrationAreas.clear()
                            isCalibrating = true
                            statusText = "Калибровка: сбор кадров ${thermalConfig.calibrationFrames}..."
                            AppLogger.log(
                                "CALIBRATION",
                                "Thermal calibration started, frames=${thermalConfig.calibrationFrames}"
                            )
                            if (thermalConfig.calibrationFrames <= 1) {
                                finalizeThermalCalibration()
                            }
                        } else {
                            AppLogger.log("CALIBRATION", "Raw angles at calibration: Face=$currentAngles, Pose=$currentPoseAngle")
                            baselineAngles = currentAngles
                            baselinePoseAngle = currentPoseAngle
                            calibrationTimeMs = System.currentTimeMillis()
                        }
                    },
                    enabled = if (inputSource == "THERMAL") canCalibrateThermal else canCalibrateFace || canCalibratePose
                ) {
                    Text(if (inputSource == "THERMAL" && isCalibrating) "Сбор кадров..." else "Зафиксировать положение")
                }

                if (inputSource != "THERMAL" && !canCalibrateFace && !canCalibratePose &&
                    (currentAngles != null || currentPoseAngle != null)
                ) {
                    Text("Подождите, данные не стабильны", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                }
            } else {
                Button(
                    onClick = {
                        baselineAngles = null
                        baselinePoseAngle = null
                        baselineOffset = null
                        baselineAreaPct = null
                        isDeviated = false
                        isSoundPlaying = false
                        deviationStartTime = 0L
                        deviationClearStartTime = 0L
                        thermalAlarmLatched = false
                        isCalibrating = false
                        calibrationAngles.clear()
                        calibrationOffsets.clear()
                        calibrationAreas.clear()
                        if (inputSource == "THERMAL") {
                            thermalSourceRef[0]?.resetAnalyzer()
                        }
                        AppLogger.log("CALIBRATION", "Calibration reset")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Сбросить калибровку") }
            }
            if (inputSource == "CAMERA") {
                Spacer(Modifier.height(16.dp))
                Button(onClick = { isFrontCamera = !isFrontCamera }) {
                    Text(if (isFrontCamera) "Задняя камера" else "Передняя камера")
                }
            }

            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    scope.launch {
                        var maxDev = 0f
                        var hasData = false

                        synchronized(currentMinuteLogs) {
                            if (currentMinuteLogs.isNotEmpty()) {
                                maxDev = currentMinuteLogs.maxOrNull() ?: 0f
                                hasData = true
                                currentMinuteLogs.clear()
                            }
                        }

                        if (hasData) {
                            db.sessionLogDao().insert(
                                SessionLog(
                                    patientName = patientName,
                                    timestamp = System.currentTimeMillis(),
                                    maxDeviation = maxDev,
                                    isDeviated = isDeviated
                                )
                            )
                        }

                        AppLogger.log("MONITOR", "Stopped monitoring")
                        onStopMonitoring()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color.DarkGray)
            ) { Text("Завершить мониторинг") }
        }
    }
}

@Composable
private fun ThermalDebugCard(
    config: ThermalConfig,
    current: Triple<Float, Float, Float>?,
    baseline: Triple<Float, Float, Float>?,
    raw: Triple<Float, Float, Float>?,
    offset: Pair<Float, Float>?,
    baselineOffset: Pair<Float, Float>?,
    areaPct: Float?,
    baselineAreaPct: Float?,
    snapshot: ThermalDebugSnapshot?,
    isDeviated: Boolean,
    latched: Boolean,
    calibrationTimeMs: Long,
    graceMs: Long
) {
    val diagnostics = snapshot?.diagnostics
    Card(
        colors = CardDefaults.cardColors(
            containerColor = Color.Black.copy(alpha = 0.82f)
        )
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 280.dp)
                .verticalScroll(rememberScrollState())
                .padding(8.dp)
        ) {
            Text(
                "DEBUG · тепловизор · ${config.analysisMethod}",
                color = Color.Yellow,
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                "mode=${config.metricMode} combine=${config.combineMode} " +
                    "yaw=${config.yawThreshold}/${config.useYaw} " +
                    "pitch=${config.pitchThreshold}/${config.usePitch} " +
                    "roll=${config.rollThreshold}/${config.useRoll}",
                color = Color.LightGray,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp
            )
            Text(
                "fov=%.0f° dx=%.3f dy=%.3f shape=%.1f%% clear=%.0f%%".format(
                    Locale.US, config.horizontalFovDeg, config.dxThreshold, config.dyThreshold,
                    config.shapeThresholdPct, config.clearThresholdPct * 100f
                ),
                color = Color.LightGray,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp
            )
            diagnostics?.let { d ->
                val ago = if (calibrationTimeMs > 0L) {
                    ((System.currentTimeMillis() - calibrationTimeMs).coerceAtLeast(0L) / 1000f)
                } else -1f
                Text(
                    "frame=%d %dx%d ffc=%b skip=%d miss=%d calib=%.1fs grace=%dms".format(
                        Locale.US, d.frameIndex, d.frameWidth, d.frameHeight,
                        d.ffcActive, d.skipFrames, d.missedFrames, ago, graceMs
                    ),
                    color = Color.LightGray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
            }
            if (raw != null && current != null) {
                Text(
                    "raw   %.1f %.1f %.1f".format(Locale.US, raw.first, raw.second, raw.third),
                    color = Color.Cyan,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
                Text(
                    "smooth %.1f %.1f %.1f".format(Locale.US, current.first, current.second, current.third),
                    color = Color.White,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
            }
            if (baseline != null && current != null) {
                val dy = calculateAngleDelta(current.first, baseline.first)
                val dp = calculateAngleDelta(current.second, baseline.second)
                val dr = calculateAngleDelta(current.third, baseline.third)
                Text(
                    "base  %.1f %.1f %.1f".format(Locale.US, baseline.first, baseline.second, baseline.third),
                    color = Color.LightGray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
                Text(
                    "delta %.1f %.1f %.1f  (thr %.1f/%.1f/%.1f)".format(
                        Locale.US, dy, dp, dr,
                        config.yawThreshold, config.pitchThreshold, config.rollThreshold
                    ),
                    color = if (isDeviated) Color.Red else Color.Green,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
            } else {
                Text(
                    "baseline не задан",
                    color = Color.LightGray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
            }
            offset?.let { (dx, dy) ->
                val base = baselineOffset
                val deltaDx = if (base != null) abs(dx - base.first) else null
                val deltaDy = if (base != null) abs(dy - base.second) else null
                Text(
                    "offset %.3f %.3f  Δ %s %s".format(
                        Locale.US, dx, dy,
                        deltaDx?.let { "%.3f".format(Locale.US, it) } ?: "-",
                        deltaDy?.let { "%.3f".format(Locale.US, it) } ?: "-"
                    ),
                    color = Color.Cyan,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
            }
            areaPct?.let { area ->
                val delta = baselineAreaPct?.let { abs(area - it) }
                Text(
                    "area %.1f%%  Δ %s  base %s".format(
                        Locale.US, area,
                        delta?.let { "%.1f%%".format(Locale.US, it) } ?: "-",
                        baselineAreaPct?.let { "%.1f%%".format(Locale.US, it) } ?: "-"
                    ),
                    color = Color.LightGray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
            }
            snapshot?.let { s ->
                val m = s.metrics
                Text(
                    "conf=%.2f thr=%.1f mean=%.1f score=%.0f px=%d".format(
                        Locale.US, m.confidence, m.threshold, m.meanBrightness,
                        s.diagnostics.blobScore, s.diagnostics.blobPixels
                    ),
                    color = Color.LightGray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
                Text(
                    "bbox=[%d,%d]-[%d,%d] asp=%.2f fill=%.2f roll=%.1f°".format(
                        Locale.US, m.bbox.left, m.bbox.top, m.bbox.right, m.bbox.bottom,
                        s.diagnostics.aspectRatio, s.diagnostics.fillRatio, m.rollDeg
                    ),
                    color = Color.LightGray,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp
                )
                s.diagnostics.mlScore?.let { score ->
                    Text(
                        "ml score=%.2f".format(Locale.US, score),
                        color = Color.LightGray,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp
                    )
                }
            }
            Text(
                if (latched || isDeviated) "ALARM" else "OK",
                color = if (latched || isDeviated) Color.Red else Color.Green,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp
            )
        }
    }
}

private fun buildMlChecks(
    config: ThermalConfig,
    deltaYaw: Float,
    deltaPitch: Float,
    deltaAreaPct: Float?
): List<Pair<String, Float>> {
    val checks = mutableListOf<Pair<String, Float>>()
    if (config.useYaw) {
        checks.add("yaw" to deltaYaw / config.yawThreshold.coerceAtLeast(0.01f))
    }
    if (config.usePitch) {
        checks.add("pitch" to deltaPitch / config.pitchThreshold.coerceAtLeast(0.01f))
    }
    if (deltaAreaPct != null) {
        checks.add("area" to deltaAreaPct / config.shapeThresholdPct.coerceAtLeast(0.1f))
    }
    return checks
}

private fun buildThermalChecks(
    config: ThermalConfig,
    deltaYaw: Float,
    deltaPitch: Float,
    deltaRoll: Float,
    deltaDx: Float?,
    deltaDy: Float?,
    deltaAreaPct: Float?
): List<Pair<String, Float>> {
    val checks = mutableListOf<Pair<String, Float>>()
    val checkAngles = config.metricMode == ThermalConfig.MetricMode.ANGLES ||
        config.metricMode == ThermalConfig.MetricMode.COMBINED
    val checkOffset = config.metricMode == ThermalConfig.MetricMode.OFFSET ||
        config.metricMode == ThermalConfig.MetricMode.COMBINED
    val checkShape = config.metricMode == ThermalConfig.MetricMode.SHAPE ||
        config.metricMode == ThermalConfig.MetricMode.COMBINED

    if (checkAngles) {
        if (config.useYaw) checks.add("yaw" to deltaYaw / config.yawThreshold.coerceAtLeast(0.01f))
        if (config.usePitch) checks.add("pitch" to deltaPitch / config.pitchThreshold.coerceAtLeast(0.01f))
        if (config.useRoll) checks.add("roll" to deltaRoll / config.rollThreshold.coerceAtLeast(0.01f))
    }
    if (checkOffset) {
        if (config.useYaw && deltaDx != null) {
            checks.add("dx" to deltaDx / config.dxThreshold.coerceAtLeast(0.0001f))
        }
        if (config.usePitch && deltaDy != null) {
            checks.add("dy" to deltaDy / config.dyThreshold.coerceAtLeast(0.0001f))
        }
    }
    if (checkShape && deltaAreaPct != null) {
        checks.add("area" to deltaAreaPct / config.shapeThresholdPct.coerceAtLeast(0.1f))
    }
    return checks
}

private fun lerpTriple(
    from: Triple<Float, Float, Float>,
    to: Triple<Float, Float, Float>,
    alpha: Float
): Triple<Float, Float, Float> {
    return Triple(
        from.first + (to.first - from.first) * alpha,
        from.second + (to.second - from.second) * alpha,
        lerpAngle(from.third, to.third, alpha, 180f)
    )
}

private fun lerpAngle(from: Float, to: Float, alpha: Float, periodDeg: Float): Float {
    val halfPeriod = periodDeg / 2f
    var delta = to - from
    while (delta > halfPeriod) delta -= periodDeg
    while (delta < -halfPeriod) delta += periodDeg
    var result = from + delta * alpha
    while (result >= halfPeriod) result -= periodDeg
    while (result < -halfPeriod) result += periodDeg
    return result
}

private fun lerpPair(from: Pair<Float, Float>?, to: Pair<Float, Float>?, alpha: Float): Pair<Float, Float>? {
    if (from == null || to == null) return from
    return Pair(
        from.first + (to.first - from.first) * alpha,
        from.second + (to.second - from.second) * alpha
    )
}

private fun lerpFloat(from: Float?, to: Float?, alpha: Float): Float? {
    if (from == null || to == null) return from
    return from + (to - from) * alpha
}

fun calculateAngleDelta(current: Float, baseline: Float): Float {
    var delta = current - baseline
    while (delta > 180f) delta -= 360f
    while (delta < -180f) delta += 360f
    return abs(delta)
}

fun calculateRollDelta(current: Float, baseline: Float): Float {
    var delta = current - baseline
    while (delta > 90f) delta -= 180f
    while (delta < -90f) delta += 180f
    return abs(delta)
}

private fun averageRollDegrees(values: List<Float>): Float {
    if (values.isEmpty()) return 0f
    var sinSum = 0.0
    var cosSum = 0.0
    for (value in values) {
        val angle = Math.toRadians(value.toDouble() * 2.0)
        sinSum += Math.sin(angle)
        cosSum += Math.cos(angle)
    }
    if (abs(sinSum) < 1e-6 && abs(cosSum) < 1e-6) {
        return values.average().toFloat()
    }
    var result = (Math.toDegrees(atan2(sinSum, cosSum)) / 2.0).toFloat()
    while (result >= 90f) result -= 180f
    while (result < -90f) result += 180f
    return result
}

fun matrixToEulerAngles(m: FloatArray): Triple<Float, Float, Float> {
    val m00 = m[0]; val m10 = m[1]; val m20 = m[2]
    val m21 = m[6]; val m22 = m[10]
    val pitch = atan2(-m20, sqrt(m00 * m00 + m10 * m10)) * 180f / Math.PI.toFloat()
    val yaw = atan2(m10, m00) * 180f / Math.PI.toFloat()
    val roll = atan2(m21, m22) * 180f / Math.PI.toFloat()
    return Triple(yaw, pitch, roll)
}

private fun formatThermalCameraState(event: ThermalTrackingEvent.CameraState): String {
    return when (event.state) {
        ThermalCameraController.State.IDLE -> "Ожидание..."
        ThermalCameraController.State.WAITING_FOR_DEVICE -> "Поиск тепловизора..."
        ThermalCameraController.State.REQUESTING_PERMISSION -> "Запрос доступа к USB..."
        ThermalCameraController.State.OPENING -> "Открытие тепловизора..."
        ThermalCameraController.State.STREAMING ->
            "Тепловизор работает${event.message?.let { ": $it" } ?: ""}"
        ThermalCameraController.State.STOPPED -> "Тепловизор остановлен"
        ThermalCameraController.State.ERROR -> "Ошибка: ${event.message ?: "неизвестная"}"
    }
}
