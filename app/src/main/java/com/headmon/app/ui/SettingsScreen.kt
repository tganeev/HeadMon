package com.headmon.app.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.headmon.app.ThermalPreviewActivity
import com.headmon.app.thermal.ThermalConfig
import com.headmon.app.util.ThermalDeviceChecker
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("headmon_prefs", Context.MODE_PRIVATE) }

    var soundEnabled by remember { mutableStateOf(prefs.getBoolean("sound_enabled", true)) }
    var showPoseCard by remember { mutableStateOf(prefs.getBoolean("show_pose_card", false)) }
    var debugOverlay by remember {
        mutableStateOf(prefs.getBoolean(ThermalConfig.KEY_DEBUG_OVERLAY, false))
    }
    var detectionMode by remember { mutableStateOf(prefs.getString("detection_mode", "BOTH") ?: "BOTH") }
    var inputSource by remember { mutableStateOf(prefs.getString("input_source", "CAMERA") ?: "CAMERA") }
    var deviationThreshold by remember { mutableStateOf(prefs.getFloat("deviation_threshold", 20f)) }

    val saveFloat: (String, Float) -> Unit = { key, value -> prefs.edit().putFloat(key, value).apply() }
    val saveInt: (String, Int) -> Unit = { key, value -> prefs.edit().putInt(key, value).apply() }
    val saveLong: (String, Long) -> Unit = { key, value -> prefs.edit().putLong(key, value).apply() }
    val saveBoolean: (String, Boolean) -> Unit = { key, value -> prefs.edit().putBoolean(key, value).apply() }
    val saveString: (String, String) -> Unit = { key, value -> prefs.edit().putString(key, value).apply() }

    // --- Тепловизор: тонкая настройка ---
    var thermalHfov by remember { mutableStateOf(prefs.getFloat(ThermalConfig.KEY_HFOV, 50f)) }
    var thermalPercentile by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_THRESHOLD_PERCENTILE, 0.80f))
    }
    var thermalStdMult by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_THRESHOLD_STD_MULT, 0.8f))
    }
    var thermalThresholdOffset by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_THRESHOLD_OFFSET, 6f))
    }
    var thermalMinAreaPct by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_MIN_AREA_PCT, 2f))
    }
    var thermalMaxAreaPct by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_MAX_AREA_PCT, 70f))
    }
    var thermalMinFillRatio by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_MIN_FILL_RATIO, 0.15f))
    }
    var thermalMaxAspectRatio by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_MAX_ASPECT_RATIO, 3.5f))
    }
    var thermalBlobMode by remember {
        mutableStateOf(
            prefs.getString(ThermalConfig.KEY_BLOB_SELECT_MODE, ThermalConfig.BlobSelectMode.BRIGHTEST.name)
                ?: ThermalConfig.BlobSelectMode.BRIGHTEST.name
        )
    }
    var thermalSmoothingMode by remember {
        mutableStateOf(
            prefs.getString(ThermalConfig.KEY_SMOOTHING_MODE, ThermalConfig.SmoothingMode.EMA.name)
                ?: ThermalConfig.SmoothingMode.EMA.name
        )
    }
    var thermalSmoothingAlpha by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_SMOOTHING_ALPHA, 0.35f))
    }
    var thermalSmoothingWindow by remember { mutableStateOf(prefs.getInt(ThermalConfig.KEY_SMOOTHING_WINDOW, 10)) }
    var thermalFfcMeanJump by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_FFC_MEAN_JUMP, 10f))
    }
    var thermalFfcSkipFrames by remember { mutableStateOf(prefs.getInt(ThermalConfig.KEY_FFC_SKIP_FRAMES, 5)) }
    var thermalFfcResetSmoothing by remember {
        mutableStateOf(prefs.getBoolean(ThermalConfig.KEY_FFC_RESET_SMOOTHING, true))
    }
    var thermalConfidenceRefArea by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_CONFIDENCE_REF_AREA_PCT, 5f))
    }
    var thermalMinConfidence by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_MIN_CONFIDENCE, 0.6f))
    }

    var thermalYawThreshold by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_YAW_THRESHOLD, deviationThreshold))
    }
    var thermalPitchThreshold by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_PITCH_THRESHOLD, deviationThreshold))
    }
    var thermalRollThreshold by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_ROLL_THRESHOLD, deviationThreshold))
    }
    var thermalUseYaw by remember { mutableStateOf(prefs.getBoolean(ThermalConfig.KEY_USE_YAW, true)) }
    var thermalUsePitch by remember { mutableStateOf(prefs.getBoolean(ThermalConfig.KEY_USE_PITCH, true)) }
    var thermalUseRoll by remember { mutableStateOf(prefs.getBoolean(ThermalConfig.KEY_USE_ROLL, false)) }
    var thermalDxThreshold by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_DX_THRESHOLD, 0.02f))
    }
    var thermalDyThreshold by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_DY_THRESHOLD, 0.02f))
    }
    var thermalShapeThreshold by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_SHAPE_THRESHOLD_PCT, 6f))
    }
    var thermalMetricMode by remember {
        mutableStateOf(
            prefs.getString(ThermalConfig.KEY_METRIC_MODE, ThermalConfig.MetricMode.ANGLES.name)
                ?: ThermalConfig.MetricMode.ANGLES.name
        )
    }
    var thermalCombineMode by remember {
        mutableStateOf(
            prefs.getString(ThermalConfig.KEY_COMBINE_MODE, ThermalConfig.CombineMode.ANY.name)
                ?: ThermalConfig.CombineMode.ANY.name
        )
    }
    var thermalDeviationDelay by remember {
        mutableStateOf(prefs.getLong(ThermalConfig.KEY_DEVIATION_DELAY_MS, 1500L))
    }
    var thermalReturnDelay by remember {
        mutableStateOf(prefs.getLong(ThermalConfig.KEY_RETURN_DELAY_MS, 500L))
    }
    var thermalClearThreshold by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_CLEAR_THRESHOLD_PCT, 0.7f))
    }
    var thermalCalibrationGrace by remember {
        mutableStateOf(prefs.getLong(ThermalConfig.KEY_CALIBRATION_GRACE_MS, 1000L))
    }
    var thermalCalibrationFrames by remember {
        mutableStateOf(prefs.getInt(ThermalConfig.KEY_CALIBRATION_FRAMES, 1))
    }
    var thermalBaselineDrift by remember {
        mutableStateOf(prefs.getFloat(ThermalConfig.KEY_BASELINE_DRIFT_RATE, 0f))
    }
    var thermalAnalysisMethod by remember {
        mutableStateOf(
            prefs.getString(
                ThermalConfig.KEY_ANALYSIS_METHOD,
                ThermalConfig.AnalysisMethod.CV.name
            ) ?: ThermalConfig.AnalysisMethod.CV.name
        )
    }
    var cvThresholdsExpanded by remember { mutableStateOf(false) }

    var usbStatus by remember { mutableStateOf("Нажмите для проверки") }
    var isUsbChecked by remember { mutableStateOf(false) }
    var expandedDetection by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Настройки") },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text("Назад") }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // --- Звук ---
            SwitchSetting(
                label = "Звуковое оповещение",
                checked = soundEnabled,
                onChange = {
                    soundEnabled = it
                    saveBoolean("sound_enabled", it)
                }
            )

            Divider(modifier = Modifier.padding(vertical = 16.dp))

            // --- Отображение табло/отладки ---
            SwitchSetting(
                label = "Отображать координаты",
                checked = showPoseCard,
                onChange = {
                    showPoseCard = it
                    saveBoolean("show_pose_card", it)
                }
            )
            SwitchSetting(
                label = "Debug overlay (диагностика)",
                checked = debugOverlay,
                onChange = {
                    debugOverlay = it
                    saveBoolean(ThermalConfig.KEY_DEBUG_OVERLAY, it)
                }
            )

            Divider(modifier = Modifier.padding(vertical = 16.dp))

            // --- Источник детекции ---
            Text("Источник детекции", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = inputSource == "CAMERA",
                    onClick = {
                        inputSource = "CAMERA"
                        saveString("input_source", "CAMERA")
                    },
                    label = { Text("Камера") }
                )
                FilterChip(
                    selected = inputSource == "THERMAL",
                    onClick = {
                        inputSource = "THERMAL"
                        saveString("input_source", "THERMAL")
                    },
                    label = { Text("Тепловизор") }
                )
            }

            Text(
                text = if (inputSource == "THERMAL") {
                    "Мониторинг будет использовать USB-тепловизор. Подключите его по OTG и разрешите доступ."
                } else {
                    "Мониторинг будет использовать встроенную камеру устройства."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )

            Divider(modifier = Modifier.padding(vertical = 16.dp))

            if (inputSource == "CAMERA") {
                // --- Модели ---
                Text("Модель детекции", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))

                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { expandedDetection = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val text = when (detectionMode) {
                            "FACE" -> "Только лицо (Face Landmarker)"
                            "POSE" -> "Только тело (Pose Landmarker)"
                            else -> "Гибридный режим (Face + Pose)"
                        }
                        Text(text)
                    }
                    DropdownMenu(
                        expanded = expandedDetection,
                        onDismissRequest = { expandedDetection = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Гибридный режим (Face + Pose)") },
                            onClick = {
                                detectionMode = "BOTH"
                                saveString("detection_mode", "BOTH")
                                expandedDetection = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Только лицо (Face Landmarker)") },
                            onClick = {
                                detectionMode = "FACE"
                                saveString("detection_mode", "FACE")
                                expandedDetection = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Только тело (Pose Landmarker)") },
                            onClick = {
                                detectionMode = "POSE"
                                saveString("detection_mode", "POSE")
                                expandedDetection = false
                            }
                        )
                    }
                }

                Text(
                    text = "Гибридный режим использует лицо для точных углов, а тело — для случаев, когда лицо не видно.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )

                Divider(modifier = Modifier.padding(vertical = 16.dp))

                // --- Порог отклонения камеры ---
                Text("Допустимое отклонение: ${deviationThreshold.roundToInt()}°", style = MaterialTheme.typography.titleMedium)
                Slider(
                    value = deviationThreshold,
                    onValueChange = {
                        deviationThreshold = it
                        saveFloat("deviation_threshold", it)
                    },
                    valueRange = 5f..45f,
                    steps = 39
                )
                Text(
                    text = "Если голова отклоняется больше чем на ${deviationThreshold.roundToInt()}°, сработает сигнал.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text("Метод анализа", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                DropdownSetting(
                    label = "Анализ теплового кадра",
                    selected = thermalAnalysisMethod,
                    options = listOf(
                        ThermalConfig.AnalysisMethod.CV.name to "CV — яркостное пятно",
                        ThermalConfig.AnalysisMethod.ML.name to "ML — тепловой детектор лица"
                    ),
                    onSelect = { method ->
                        thermalAnalysisMethod = method
                        saveString(ThermalConfig.KEY_ANALYSIS_METHOD, method)
                        cvThresholdsExpanded = false
                        if (method == ThermalConfig.AnalysisMethod.ML.name) {
                            thermalUseYaw = true
                            thermalUsePitch = true
                            saveBoolean(ThermalConfig.KEY_USE_YAW, true)
                            saveBoolean(ThermalConfig.KEY_USE_PITCH, true)
                        }
                    }
                )

                if (thermalAnalysisMethod == ThermalConfig.AnalysisMethod.ML.name) {
                    Text(
                        text = "ML находит тепловое лицо TFLite-моделью и сравнивает его положение и размер с калибровкой. " +
                            "Это устойчивее к посторонним горячим объектам, но не измеряет наклон головы (roll).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    val mlThreshold = maxOf(thermalYawThreshold, thermalPitchThreshold)
                    SliderSetting(
                        "Порог отклонения (yaw/pitch)",
                        mlThreshold,
                        0.5f..30f,
                        steps = 58,
                        display = "%.1f°".format(Locale.US, mlThreshold),
                        onChange = {
                            thermalYawThreshold = it
                            thermalPitchThreshold = it
                            saveFloat(ThermalConfig.KEY_YAW_THRESHOLD, it)
                            saveFloat(ThermalConfig.KEY_PITCH_THRESHOLD, it)
                        }
                    )
                    SliderSetting(
                        "Порог изменения размера лица",
                        thermalShapeThreshold,
                        0.5f..30f,
                        steps = 58,
                        display = "%.1f%%".format(Locale.US, thermalShapeThreshold),
                        onChange = {
                            thermalShapeThreshold = it
                            saveFloat(ThermalConfig.KEY_SHAPE_THRESHOLD_PCT, it)
                        }
                    )
                    SliderSetting(
                        "Минимальная уверенность ML",
                        thermalMinConfidence,
                        0f..1f,
                        steps = 19,
                        display = "%.2f".format(Locale.US, thermalMinConfidence),
                        onChange = {
                            thermalMinConfidence = it
                            saveFloat(ThermalConfig.KEY_MIN_CONFIDENCE, it)
                        }
                    )
                    SliderSetting(
                        "Задержка срабатывания",
                        thermalDeviationDelay.toFloat(),
                        0f..5000f,
                        steps = 49,
                        display = "%.0f мс".format(Locale.US, thermalDeviationDelay.toFloat()),
                        onChange = {
                            val value = it.roundToLong()
                            thermalDeviationDelay = value
                            saveLong(ThermalConfig.KEY_DEVIATION_DELAY_MS, value)
                        }
                    )
                    SliderSetting(
                        "Задержка возврата",
                        thermalReturnDelay.toFloat(),
                        0f..3000f,
                        steps = 29,
                        display = "%.0f мс".format(Locale.US, thermalReturnDelay.toFloat()),
                        onChange = {
                            val value = it.roundToLong()
                            thermalReturnDelay = value
                            saveLong(ThermalConfig.KEY_RETURN_DELAY_MS, value)
                        }
                    )
                } else {
                    Text(
                        text = "CV выделяет самое яркое тепловое пятно. Тонкие параметры сегментации, сглаживания и метрик скрыты.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { cvThresholdsExpanded = !cvThresholdsExpanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (cvThresholdsExpanded) "Скрыть настройки порогов"
                            else "Настройка порогов"
                        )
                    }
                    if (cvThresholdsExpanded) {
                        ThermalAdvancedSettings(
                            saveFloat = saveFloat,
                            saveInt = saveInt,
                            saveLong = saveLong,
                            saveBoolean = saveBoolean,
                            saveString = saveString,
                            hfov = thermalHfov, onHfov = { thermalHfov = it },
                            percentile = thermalPercentile, onPercentile = { thermalPercentile = it },
                            stdMult = thermalStdMult, onStdMult = { thermalStdMult = it },
                            thresholdOffset = thermalThresholdOffset, onThresholdOffset = { thermalThresholdOffset = it },
                            minAreaPct = thermalMinAreaPct, onMinAreaPct = { thermalMinAreaPct = it },
                            maxAreaPct = thermalMaxAreaPct, onMaxAreaPct = { thermalMaxAreaPct = it },
                            minFillRatio = thermalMinFillRatio, onMinFillRatio = { thermalMinFillRatio = it },
                            maxAspectRatio = thermalMaxAspectRatio, onMaxAspectRatio = { thermalMaxAspectRatio = it },
                            blobMode = thermalBlobMode, onBlobMode = { thermalBlobMode = it },
                            smoothingMode = thermalSmoothingMode, onSmoothingMode = { thermalSmoothingMode = it },
                            smoothingAlpha = thermalSmoothingAlpha, onSmoothingAlpha = { thermalSmoothingAlpha = it },
                            smoothingWindow = thermalSmoothingWindow, onSmoothingWindow = { thermalSmoothingWindow = it },
                            ffcMeanJump = thermalFfcMeanJump, onFfcMeanJump = { thermalFfcMeanJump = it },
                            ffcSkipFrames = thermalFfcSkipFrames, onFfcSkipFrames = { thermalFfcSkipFrames = it },
                            ffcResetSmoothing = thermalFfcResetSmoothing, onFfcResetSmoothing = { thermalFfcResetSmoothing = it },
                            confidenceRefArea = thermalConfidenceRefArea, onConfidenceRefArea = { thermalConfidenceRefArea = it },
                            minConfidence = thermalMinConfidence, onMinConfidence = { thermalMinConfidence = it },
                            yawThreshold = thermalYawThreshold, onYawThreshold = { thermalYawThreshold = it },
                            pitchThreshold = thermalPitchThreshold, onPitchThreshold = { thermalPitchThreshold = it },
                            rollThreshold = thermalRollThreshold, onRollThreshold = { thermalRollThreshold = it },
                            useYaw = thermalUseYaw, onUseYaw = { thermalUseYaw = it },
                            usePitch = thermalUsePitch, onUsePitch = { thermalUsePitch = it },
                            useRoll = thermalUseRoll, onUseRoll = { thermalUseRoll = it },
                            dxThreshold = thermalDxThreshold, onDxThreshold = { thermalDxThreshold = it },
                            dyThreshold = thermalDyThreshold, onDyThreshold = { thermalDyThreshold = it },
                            shapeThreshold = thermalShapeThreshold, onShapeThreshold = { thermalShapeThreshold = it },
                            metricMode = thermalMetricMode, onMetricMode = { thermalMetricMode = it },
                            combineMode = thermalCombineMode, onCombineMode = { thermalCombineMode = it },
                            deviationDelay = thermalDeviationDelay, onDeviationDelay = { thermalDeviationDelay = it },
                            returnDelay = thermalReturnDelay, onReturnDelay = { thermalReturnDelay = it },
                            clearThreshold = thermalClearThreshold, onClearThreshold = { thermalClearThreshold = it },
                            calibrationGrace = thermalCalibrationGrace, onCalibrationGrace = { thermalCalibrationGrace = it },
                            calibrationFrames = thermalCalibrationFrames, onCalibrationFrames = { thermalCalibrationFrames = it },
                            baselineDrift = thermalBaselineDrift, onBaselineDrift = { thermalBaselineDrift = it }
                        )
                    }
                }
            }

            Divider(modifier = Modifier.padding(vertical = 16.dp))

            // --- Тепловизор (USB) ---
            Text("Тепловизор (USB)", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    val intent = android.content.Intent(context, ThermalPreviewActivity::class.java)
                    context.startActivity(intent)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Открыть превью и анализ тепловизора")
            }
            Text(
                text = "Два метода анализа: CV (яркостное пятно) и ML (тепловой детектор лица).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )

            Button(
                onClick = {
                    val devices = ThermalDeviceChecker.getConnectedUsbDevices(context)
                    if (devices.isEmpty()) {
                        usbStatus = "USB-устройства не найдены.\nПроверьте OTG и кабель."
                        isUsbChecked = false
                    } else {
                        usbStatus = "Найдено устройств: ${devices.size}\n" + devices.joinToString("\n")
                        isUsbChecked = true
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Проверить подключение")
            }

            Text(
                text = usbStatus,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
                color = if (isUsbChecked) Color(0xFF388E3C) else MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(32.dp))

            Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text("Вернуться в меню")
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ThermalAdvancedSettings(
    saveFloat: (String, Float) -> Unit,
    saveInt: (String, Int) -> Unit,
    saveLong: (String, Long) -> Unit,
    saveBoolean: (String, Boolean) -> Unit,
    saveString: (String, String) -> Unit,
    hfov: Float, onHfov: (Float) -> Unit,
    percentile: Float, onPercentile: (Float) -> Unit,
    stdMult: Float, onStdMult: (Float) -> Unit,
    thresholdOffset: Float, onThresholdOffset: (Float) -> Unit,
    minAreaPct: Float, onMinAreaPct: (Float) -> Unit,
    maxAreaPct: Float, onMaxAreaPct: (Float) -> Unit,
    minFillRatio: Float, onMinFillRatio: (Float) -> Unit,
    maxAspectRatio: Float, onMaxAspectRatio: (Float) -> Unit,
    blobMode: String, onBlobMode: (String) -> Unit,
    smoothingMode: String, onSmoothingMode: (String) -> Unit,
    smoothingAlpha: Float, onSmoothingAlpha: (Float) -> Unit,
    smoothingWindow: Int, onSmoothingWindow: (Int) -> Unit,
    ffcMeanJump: Float, onFfcMeanJump: (Float) -> Unit,
    ffcSkipFrames: Int, onFfcSkipFrames: (Int) -> Unit,
    ffcResetSmoothing: Boolean, onFfcResetSmoothing: (Boolean) -> Unit,
    confidenceRefArea: Float, onConfidenceRefArea: (Float) -> Unit,
    minConfidence: Float, onMinConfidence: (Float) -> Unit,
    yawThreshold: Float, onYawThreshold: (Float) -> Unit,
    pitchThreshold: Float, onPitchThreshold: (Float) -> Unit,
    rollThreshold: Float, onRollThreshold: (Float) -> Unit,
    useYaw: Boolean, onUseYaw: (Boolean) -> Unit,
    usePitch: Boolean, onUsePitch: (Boolean) -> Unit,
    useRoll: Boolean, onUseRoll: (Boolean) -> Unit,
    dxThreshold: Float, onDxThreshold: (Float) -> Unit,
    dyThreshold: Float, onDyThreshold: (Float) -> Unit,
    shapeThreshold: Float, onShapeThreshold: (Float) -> Unit,
    metricMode: String, onMetricMode: (String) -> Unit,
    combineMode: String, onCombineMode: (String) -> Unit,
    deviationDelay: Long, onDeviationDelay: (Long) -> Unit,
    returnDelay: Long, onReturnDelay: (Long) -> Unit,
    clearThreshold: Float, onClearThreshold: (Float) -> Unit,
    calibrationGrace: Long, onCalibrationGrace: (Long) -> Unit,
    calibrationFrames: Int, onCalibrationFrames: (Int) -> Unit,
    baselineDrift: Float, onBaselineDrift: (Float) -> Unit
) {
    Text("Тепловизор: тонкая настройка", style = MaterialTheme.typography.titleMedium)
    Text(
        text = "Эти параметры влияют только на режим тепловизора.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    // Метрика и объединение
    Text("Метрика сравнения", style = MaterialTheme.typography.titleSmall)
    DropdownSetting(
        label = "Сравнивать",
        selected = metricMode,
        options = listOf(
            ThermalConfig.MetricMode.ANGLES.name to "Углы (yaw/pitch/roll)",
            ThermalConfig.MetricMode.OFFSET.name to "Смещение центра (dx/dy)",
            ThermalConfig.MetricMode.SHAPE.name to "Форма пятна (area)",
            ThermalConfig.MetricMode.COMBINED.name to "Комбинированно"
        ),
        onSelect = {
            onMetricMode(it)
            saveString(ThermalConfig.KEY_METRIC_MODE, it)
        }
    )
    DropdownSetting(
        label = "Логика срабатывания",
        selected = combineMode,
        options = listOf(
            ThermalConfig.CombineMode.ANY.name to "Любая ось",
            ThermalConfig.CombineMode.ALL.name to "Все оси",
            ThermalConfig.CombineMode.MAX.name to "Максимальное отношение"
        ),
        onSelect = {
            onCombineMode(it)
            saveString(ThermalConfig.KEY_COMBINE_MODE, it)
        }
    )

    Divider(modifier = Modifier.padding(vertical = 12.dp))

    // Пороги по осям
    Text("Пороги по осям", style = MaterialTheme.typography.titleSmall)
    SwitchSetting(
        label = "Учитывать yaw (влево/вправо)",
        checked = useYaw,
        onChange = {
            onUseYaw(it)
            saveBoolean(ThermalConfig.KEY_USE_YAW, it)
        }
    )
    SliderSetting("Yaw порог", yawThreshold, 0.5f..30f, steps = 58,
        display = "%.1f°".format(Locale.US, yawThreshold),
        onChange = { onYawThreshold(it); saveFloat(ThermalConfig.KEY_YAW_THRESHOLD, it) })
    SwitchSetting(
        label = "Учитывать pitch (вверх/вниз)",
        checked = usePitch,
        onChange = {
            onUsePitch(it)
            saveBoolean(ThermalConfig.KEY_USE_PITCH, it)
        }
    )
    SliderSetting("Pitch порог", pitchThreshold, 0.5f..30f, steps = 58,
        display = "%.1f°".format(Locale.US, pitchThreshold),
        onChange = { onPitchThreshold(it); saveFloat(ThermalConfig.KEY_PITCH_THRESHOLD, it) })
    SwitchSetting(
        label = "Учитывать roll (наклон)",
        checked = useRoll,
        onChange = {
            onUseRoll(it)
            saveBoolean(ThermalConfig.KEY_USE_ROLL, it)
        }
    )
    SliderSetting("Roll порог", rollThreshold, 0.5f..30f, steps = 58,
        display = "%.1f°".format(Locale.US, rollThreshold),
        onChange = { onRollThreshold(it); saveFloat(ThermalConfig.KEY_ROLL_THRESHOLD, it) })

    SliderSetting("Порог dx (смещение центра)", dxThreshold, 0.005f..0.1f, steps = 18,
        display = "%.3f".format(Locale.US, dxThreshold),
        onChange = { onDxThreshold(it); saveFloat(ThermalConfig.KEY_DX_THRESHOLD, it) })
    SliderSetting("Порог dy (смещение центра)", dyThreshold, 0.005f..0.1f, steps = 18,
        display = "%.3f".format(Locale.US, dyThreshold),
        onChange = { onDyThreshold(it); saveFloat(ThermalConfig.KEY_DY_THRESHOLD, it) })
    SliderSetting("Порог изменения площади", shapeThreshold, 0.5f..30f, steps = 58,
        display = "%.1f%%".format(Locale.US, shapeThreshold),
        onChange = { onShapeThreshold(it); saveFloat(ThermalConfig.KEY_SHAPE_THRESHOLD_PCT, it) })

    Divider(modifier = Modifier.padding(vertical = 12.dp))

    // Оптика и сегментация
    Text("Оптика и сегментация", style = MaterialTheme.typography.titleSmall)
    SliderSetting("Горизонтальный FOV", hfov, 30f..90f, steps = 59,
        display = "%.0f°".format(Locale.US, hfov),
        onChange = { onHfov(it); saveFloat(ThermalConfig.KEY_HFOV, it) })
    SliderSetting("Перцентиль порога", percentile, 0.5f..0.99f, steps = 48,
        display = "%.2f".format(Locale.US, percentile),
        onChange = { onPercentile(it); saveFloat(ThermalConfig.KEY_THRESHOLD_PERCENTILE, it) })
    SliderSetting("Множитель std", stdMult, 0f..3f, steps = 29,
        display = "%.2f".format(Locale.US, stdMult),
        onChange = { onStdMult(it); saveFloat(ThermalConfig.KEY_THRESHOLD_STD_MULT, it) })
    SliderSetting("Смещение порога", thresholdOffset, 0f..30f, steps = 29,
        display = "%.1f".format(Locale.US, thresholdOffset),
        onChange = { onThresholdOffset(it); saveFloat(ThermalConfig.KEY_THRESHOLD_OFFSET, it) })
    SliderSetting("Мин. площадь пятна", minAreaPct, 0.01f..5f, steps = 49,
        display = "%.2f%%".format(Locale.US, minAreaPct),
        onChange = { onMinAreaPct(it); saveFloat(ThermalConfig.KEY_MIN_AREA_PCT, it) })
    SliderSetting("Макс. площадь пятна", maxAreaPct, 1f..100f, steps = 98,
        display = "%.0f%%".format(Locale.US, maxAreaPct),
        onChange = { onMaxAreaPct(it); saveFloat(ThermalConfig.KEY_MAX_AREA_PCT, it) })
    SliderSetting("Мин. заполнение bbox", minFillRatio, 0.05f..0.9f, steps = 16,
        display = "%.0f%%".format(Locale.US, minFillRatio * 100f),
        onChange = { onMinFillRatio(it); saveFloat(ThermalConfig.KEY_MIN_FILL_RATIO, it) })
    SliderSetting("Макс. соотношение сторон", maxAspectRatio, 1f..6f, steps = 49,
        display = "%.1f".format(Locale.US, maxAspectRatio),
        onChange = { onMaxAspectRatio(it); saveFloat(ThermalConfig.KEY_MAX_ASPECT_RATIO, it) })
    DropdownSetting(
        label = "Выбор пятна",
        selected = blobMode,
        options = listOf(
            ThermalConfig.BlobSelectMode.BRIGHTEST.name to "Самое яркое",
            ThermalConfig.BlobSelectMode.LARGEST.name to "Самое крупное",
            ThermalConfig.BlobSelectMode.NEAREST_CENTER.name to "Ближе к центру"
        ),
        onSelect = {
            onBlobMode(it)
            saveString(ThermalConfig.KEY_BLOB_SELECT_MODE, it)
        }
    )

    Divider(modifier = Modifier.padding(vertical = 12.dp))

    // Сглаживание
    Text("Сглаживание", style = MaterialTheme.typography.titleSmall)
    DropdownSetting(
        label = "Фильтр",
        selected = smoothingMode,
        options = listOf(
            ThermalConfig.SmoothingMode.NONE.name to "Без сглаживания",
            ThermalConfig.SmoothingMode.EMA.name to "EMA",
            ThermalConfig.SmoothingMode.AVERAGE.name to "Скользящее среднее",
            ThermalConfig.SmoothingMode.MEDIAN.name to "Медиана"
        ),
        onSelect = {
            onSmoothingMode(it)
            saveString(ThermalConfig.KEY_SMOOTHING_MODE, it)
        }
    )
    SliderSetting("Alpha сглаживания", smoothingAlpha, 0.05f..1f, steps = 18,
        display = "%.2f".format(Locale.US, smoothingAlpha),
        onChange = { onSmoothingAlpha(it); saveFloat(ThermalConfig.KEY_SMOOTHING_ALPHA, it) })
    SliderSetting("Окно сглаживания", smoothingWindow.toFloat(), 1f..30f, steps = 28,
        display = smoothingWindow.toString(),
        onChange = { onSmoothingWindow(it.roundToInt()); saveInt(ThermalConfig.KEY_SMOOTHING_WINDOW, it.roundToInt()) })

    Divider(modifier = Modifier.padding(vertical = 12.dp))

    // FFC
    Text("FFC / стабилизация", style = MaterialTheme.typography.titleSmall)
    SliderSetting("Скачок средней яркости (FFC)", ffcMeanJump, 5f..30f, steps = 24,
        display = "%.1f".format(Locale.US, ffcMeanJump),
        onChange = { onFfcMeanJump(it); saveFloat(ThermalConfig.KEY_FFC_MEAN_JUMP, it) })
    SliderSetting("Пропуск кадров после FFC", ffcSkipFrames.toFloat(), 0f..20f, steps = 19,
        display = ffcSkipFrames.toString(),
        onChange = { onFfcSkipFrames(it.roundToInt()); saveInt(ThermalConfig.KEY_FFC_SKIP_FRAMES, it.roundToInt()) })
    SwitchSetting(
        label = "Сбрасывать сглаживание при FFC",
        checked = ffcResetSmoothing,
        onChange = {
            onFfcResetSmoothing(it)
            saveBoolean(ThermalConfig.KEY_FFC_RESET_SMOOTHING, it)
        }
    )

    Divider(modifier = Modifier.padding(vertical = 12.dp))

    // Confidence
    Text("Confidence / валидность кадра", style = MaterialTheme.typography.titleSmall)
    SliderSetting("Эталонная площадь для conf", confidenceRefArea, 0.5f..20f, steps = 38,
        display = "%.1f%%".format(Locale.US, confidenceRefArea),
        onChange = { onConfidenceRefArea(it); saveFloat(ThermalConfig.KEY_CONFIDENCE_REF_AREA_PCT, it) })
    SliderSetting("Минимальный confidence", minConfidence, 0f..1f, steps = 19,
        display = "%.2f".format(Locale.US, minConfidence),
        onChange = { onMinConfidence(it); saveFloat(ThermalConfig.KEY_MIN_CONFIDENCE, it) })

    Divider(modifier = Modifier.padding(vertical = 12.dp))

    // Тайминги
    Text("Тайминги и гистерезис", style = MaterialTheme.typography.titleSmall)
    SliderSetting("Задержка срабатывания", deviationDelay.toFloat(), 0f..5000f, steps = 49,
        display = "%.0f мс".format(Locale.US, deviationDelay.toFloat()),
        onChange = { onDeviationDelay(it.roundToLong()); saveLong(ThermalConfig.KEY_DEVIATION_DELAY_MS, it.roundToLong()) })
    SliderSetting("Задержка возврата", returnDelay.toFloat(), 0f..3000f, steps = 29,
        display = "%.0f мс".format(Locale.US, returnDelay.toFloat()),
        onChange = { onReturnDelay(it.roundToLong()); saveLong(ThermalConfig.KEY_RETURN_DELAY_MS, it.roundToLong()) })
    SliderSetting("Порог возврата (доля от порога)", clearThreshold, 0f..1f, steps = 19,
        display = "%.0f%%".format(Locale.US, clearThreshold * 100f),
        onChange = { onClearThreshold(it); saveFloat(ThermalConfig.KEY_CLEAR_THRESHOLD_PCT, it) })
    SliderSetting("Пауза после калибровки", calibrationGrace.toFloat(), 0f..5000f, steps = 49,
        display = "%.0f мс".format(Locale.US, calibrationGrace.toFloat()),
        onChange = { onCalibrationGrace(it.roundToLong()); saveLong(ThermalConfig.KEY_CALIBRATION_GRACE_MS, it.roundToLong()) })

    Divider(modifier = Modifier.padding(vertical = 12.dp))

    // Калибровка
    Text("Калибровка и дрейф", style = MaterialTheme.typography.titleSmall)
    SliderSetting("Кадров для калибровки", calibrationFrames.toFloat(), 1f..30f, steps = 28,
        display = calibrationFrames.toString(),
        onChange = { onCalibrationFrames(it.roundToInt()); saveInt(ThermalConfig.KEY_CALIBRATION_FRAMES, it.roundToInt()) })
    SliderSetting("Скорость подстройки базы", baselineDrift, 0f..0.5f, steps = 49,
        display = "%.2f".format(Locale.US, baselineDrift),
        onChange = { onBaselineDrift(it); saveFloat(ThermalConfig.KEY_BASELINE_DRIFT_RATE, it) })
}

@Composable
private fun SwitchSetting(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderSetting(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    display: String,
    onChange: (Float) -> Unit
) {
    Text("$label: $display", style = MaterialTheme.typography.bodyMedium)
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        steps = steps
    )
}

@Composable
private fun <T> DropdownSetting(
    label: String,
    selected: T,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Text(label, style = MaterialTheme.typography.bodyMedium)
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(options.firstOrNull { it.first == selected }?.second ?: selected.toString())
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    }
                )
            }
        }
    }
}
