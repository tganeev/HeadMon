package com.headmon.app.thermal

import android.content.Context
import com.headmon.app.util.AppLogger
import java.util.Locale
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

class ThermalMlFrameAnalyzer(
    context: Context,
    private val config: ThermalConfig
) : ThermalFrameProcessor {

    private val detector = ThermalMlFaceDetector(context)
    private val yawHistory = mutableListOf<Float>()
    private val pitchHistory = mutableListOf<Float>()
    private val dxHistory = mutableListOf<Float>()
    private val dyHistory = mutableListOf<Float>()

    private var frameIndex = 0
    private var missedFrames = 0
    private var lastLogMs = 0L

    override fun analyze(frame: ThermalFrame): ThermalAnalysisResult {
        frameIndex++
        val detection = detector.detect(frame, config.minConfidence)
        if (detection == null) {
            missedFrames++
            if (missedFrames >= 3) resetSmoothing()
            return ThermalAnalysisResult.NoHead
        }

        val bbox = detection.bbox
        if (bbox.width <= 0 || bbox.height <= 0) {
            missedFrames++
            return ThermalAnalysisResult.NoHead
        }

        val total = frame.width * frame.height
        if (total <= 0) return ThermalAnalysisResult.Error("Некорректный размер кадра")

        val areaRatio = bbox.width.toFloat() * bbox.height / total
        val areaPct = areaRatio * 100f
        if (areaPct < config.minAreaPct || areaPct > config.maxAreaPct) {
            missedFrames++
            return ThermalAnalysisResult.NoHead
        }

        missedFrames = 0
        val raw = buildMetrics(frame, bbox, detection.score)
        val smoothed = smooth(raw)
        val diagnostics = ThermalDiagnostics(
            frameIndex = frameIndex,
            frameWidth = frame.width,
            frameHeight = frame.height,
            rawYawDeg = raw.yawDeg,
            rawPitchDeg = raw.pitchDeg,
            rawRollDeg = raw.rollDeg,
            rawDxNorm = raw.dxNorm,
            rawDyNorm = raw.dyNorm,
            blobScore = detection.score,
            blobPixels = 0,
            areaPct = areaPct,
            bbox = bbox,
            aspectRatio = max(bbox.width, bbox.height).toFloat() / min(bbox.width, bbox.height),
            fillRatio = 1f,
            ffcActive = false,
            skipFrames = 0,
            missedFrames = missedFrames,
            analysisMethod = ThermalConfig.AnalysisMethod.ML,
            mlScore = detection.score
        )

        val now = System.currentTimeMillis()
        if (now - lastLogMs > 2_000) {
            lastLogMs = now
            AppLogger.log(
                "THERMAL_ML",
                String.format(
                    Locale.US,
                    "frame=%d, method=ML, score=%.2f, bbox=[%d,%d]-[%d,%d], area=%.1f%%, " +
                        "raw=(%.1f,%.1f), smooth=(%.1f,%.1f), dxdy=(%.3f,%.3f), mean=%.1f, missed=%d",
                    diagnostics.frameIndex, detection.score,
                    bbox.left, bbox.top, bbox.right, bbox.bottom,
                    areaPct, raw.yawDeg, raw.pitchDeg,
                    smoothed.yawDeg, smoothed.pitchDeg,
                    smoothed.dxNorm, smoothed.dyNorm, smoothed.meanBrightness,
                    missedFrames
                )
            )
        }

        return ThermalAnalysisResult.Detected(smoothed, raw, diagnostics)
    }

    private fun buildMetrics(
        frame: ThermalFrame,
        bbox: ThermalBoundingBox,
        score: Float
    ): ThermalMetrics {
        val cx = (bbox.left + bbox.right) / 2f
        val cy = (bbox.top + bbox.bottom) / 2f
        val dxNorm = cx / frame.width - 0.5f
        val dyNorm = cy / frame.height - 0.5f

        val hfovRad = Math.toRadians(config.horizontalFovDeg.toDouble())
        val vfovRad = 2.0 * atan(tan(hfovRad / 2.0) * frame.height / frame.width)
        val yawDeg = Math.toDegrees(
            atan(dxNorm * 2.0 * tan(hfovRad / 2.0))
        ).toFloat()
        val pitchDeg = Math.toDegrees(
            atan(dyNorm * 2.0 * tan(vfovRad / 2.0))
        ).toFloat()

        return ThermalMetrics(
            yawDeg = yawDeg,
            pitchDeg = pitchDeg,
            rollDeg = 0f,
            dxNorm = dxNorm,
            dyNorm = dyNorm,
            confidence = score.coerceIn(0f, 1f),
            areaRatio = bbox.width.toFloat() * bbox.height / (frame.width * frame.height),
            bbox = bbox,
            meanBrightness = meanLuma(frame, bbox),
            threshold = 0f
        )
    }

    private fun meanLuma(frame: ThermalFrame, bbox: ThermalBoundingBox): Float {
        var sum = 0L
        var count = 0
        for (y in bbox.top..bbox.bottom) {
            if (y !in 0 until frame.height) continue
            for (x in bbox.left..bbox.right) {
                if (x !in 0 until frame.width) continue
                sum += frame.data[y * frame.width + x].toInt() and 0xFF
                count++
            }
        }
        return if (count > 0) sum.toFloat() / count else 0f
    }

    private fun smooth(metrics: ThermalMetrics): ThermalMetrics {
        if (config.smoothingMode == ThermalConfig.SmoothingMode.NONE) return metrics
        return metrics.copy(
            yawDeg = smoothValue(metrics.yawDeg, yawHistory),
            pitchDeg = smoothValue(metrics.pitchDeg, pitchHistory),
            dxNorm = smoothValue(metrics.dxNorm, dxHistory),
            dyNorm = smoothValue(metrics.dyNorm, dyHistory)
        )
    }

    private fun smoothValue(value: Float, history: MutableList<Float>): Float {
        val result = when (config.smoothingMode) {
            ThermalConfig.SmoothingMode.NONE -> value
            ThermalConfig.SmoothingMode.EMA -> {
                if (history.isEmpty()) value
                else history.last() + (value - history.last()) * config.smoothingAlpha
            }
            ThermalConfig.SmoothingMode.AVERAGE -> {
                history.add(value)
                trimHistory(history)
                history.average().toFloat()
            }
            ThermalConfig.SmoothingMode.MEDIAN -> {
                history.add(value)
                trimHistory(history)
                history.sorted()[history.size / 2]
            }
        }
        if (config.smoothingMode == ThermalConfig.SmoothingMode.EMA) {
            history.add(result)
            trimHistory(history)
        }
        return result
    }

    private fun trimHistory(history: MutableList<Float>) {
        while (history.size > config.smoothingWindow.coerceAtLeast(1)) {
            history.removeAt(0)
        }
    }

    private fun resetSmoothing() {
        yawHistory.clear()
        pitchHistory.clear()
        dxHistory.clear()
        dyHistory.clear()
    }

    override fun reset() {
        frameIndex = 0
        missedFrames = 0
        lastLogMs = 0L
        resetSmoothing()
    }

    override fun close() {
        detector.close()
    }
}
