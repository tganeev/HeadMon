package com.headmon.app.thermal

import com.headmon.app.util.AppLogger
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

data class ThermalBoundingBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left + 1).coerceAtLeast(0)
    val height: Int get() = (bottom - top + 1).coerceAtLeast(0)
}

data class ThermalMetrics(
    val yawDeg: Float,
    val pitchDeg: Float,
    val rollDeg: Float,
    val dxNorm: Float,
    val dyNorm: Float,
    val confidence: Float,
    val areaRatio: Float,
    val bbox: ThermalBoundingBox,
    val meanBrightness: Float,
    val threshold: Float
)

data class ThermalDiagnostics(
    val frameIndex: Int,
    val frameWidth: Int,
    val frameHeight: Int,
    val rawYawDeg: Float,
    val rawPitchDeg: Float,
    val rawRollDeg: Float,
    val rawDxNorm: Float,
    val rawDyNorm: Float,
    val blobScore: Float,
    val blobPixels: Int,
    val areaPct: Float,
    val bbox: ThermalBoundingBox,
    val aspectRatio: Float,
    val fillRatio: Float,
    val ffcActive: Boolean,
    val skipFrames: Int,
    val missedFrames: Int,
    val analysisMethod: ThermalConfig.AnalysisMethod,
    val mlScore: Float?
)

sealed interface ThermalAnalysisResult {
    data class Detected(
        val metrics: ThermalMetrics,
        val raw: ThermalMetrics,
        val diagnostics: ThermalDiagnostics
    ) : ThermalAnalysisResult

    data object NoHead : ThermalAnalysisResult
    data object Ffc : ThermalAnalysisResult
    data class Error(val message: String) : ThermalAnalysisResult
}

/**
 * MVP-анализатор тепловизионного кадра.
 *
 * Пайплайн:
 *  1. выделение Y-канала и downscale;
 *  2. детекция FFC (глобального скачка яркости);
 *  3. пороговая сегментация самого яркого устойчивого пятна;
 *  4. центр, bounding box, ориентация и угловые прокси;
 *  5. сглаживание.
 *
 * Все параметры пайплайна задаются через [ThermalConfig].
 */
class ThermalFrameAnalyzer(
    private val targetWidth: Int = 160,
    private val config: ThermalConfig = ThermalConfig()
) : ThermalFrameProcessor {
    private class GrayFrame(
        val width: Int,
        val height: Int,
        val pixels: ByteArray
    )

    private data class FrameStats(
        val mean: Float,
        val std: Float,
        val histogram: IntArray
    )

    private data class Component(
        val count: Int,
        val sumX: Long,
        val sumY: Long,
        val sumValue: Long,
        val sumXX: Long,
        val sumYY: Long,
        val sumXY: Long,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val score: Float
    )

    private data class FfcInfo(
        val meanJump: Float,
        val absDiffMean: Float,
        val absDiffStd: Float,
        val reason: String
    )

    private var emaMean = -1f
    private var emaStd = 0f

    private var previousGray: ByteArray? = null
    private var previousWidth = 0
    private var previousHeight = 0

    private var skipFrames = 0
    private var missedFrames = 0
    private var frameIndex = 0

    private val yawHistory = mutableListOf<Float>()
    private val pitchHistory = mutableListOf<Float>()
    private val rollHistory = mutableListOf<Float>()
    private val dxHistory = mutableListOf<Float>()
    private val dyHistory = mutableListOf<Float>()

    private var lastCheckLogMs = 0L

    private companion object {
        const val MIN_VALID_MEAN = 10f
        const val MAX_VALID_MEAN = 245f
    }

    override fun analyze(frame: ThermalFrame): ThermalAnalysisResult {
        frameIndex++
        val gray = downsampleLuma(frame)
            ?: return ThermalAnalysisResult.Error("Некорректный размер NV21-кадра")

        val stats = computeStats(gray)

        if (skipFrames > 0) {
            skipFrames--
            storePrevious(gray)
            updateEma(stats, hardReset = true)
            return ThermalAnalysisResult.Ffc
        }

        val emaMeanBefore = emaMean
        val ffc = isFfc(gray, stats)
        if (ffc != null) {
            updateEma(stats, hardReset = true)
            storePrevious(gray)
            skipFrames = config.ffcSkipFrames
            if (config.ffcResetSmoothing) resetSmoothing()
            AppLogger.log(
                "THERMAL_FFC",
                String.format(
                    Locale.US,
                    "FFC[%s]: mean=%.1f, emaMeanBefore=%.1f, meanJump=%.1f, absDiffMean=%.1f, absDiffStd=%.1f, skip=%d",
                    ffc.reason, stats.mean, emaMeanBefore, ffc.meanJump, ffc.absDiffMean,
                    ffc.absDiffStd, skipFrames
                )
            )
            return ThermalAnalysisResult.Ffc
        }

        updateEma(stats, hardReset = false)
        storePrevious(gray)

        val blob = findBrightestBlob(gray, stats)
        if (blob == null) {
            missedFrames++
            if (missedFrames >= 3) resetSmoothing()
            return ThermalAnalysisResult.NoHead
        }

        missedFrames = 0
        val raw = buildMetrics(gray, blob, stats)
        if (raw.confidence < config.minConfidence) {
            AppLogger.logVerbose(
                "THERMAL_BAD_FRAME",
                String.format(
                    Locale.US,
                    "frame=%d, conf=%.2f < min=%.2f, area=%.3f",
                    frameIndex, raw.confidence, config.minConfidence, raw.areaRatio
                )
            )
            return ThermalAnalysisResult.NoHead
        }

        val smoothed = smooth(raw)
        val bboxArea = raw.bbox.width * raw.bbox.height
        val diagnostics = ThermalDiagnostics(
            frameIndex = frameIndex,
            frameWidth = gray.width,
            frameHeight = gray.height,
            rawYawDeg = raw.yawDeg,
            rawPitchDeg = raw.pitchDeg,
            rawRollDeg = raw.rollDeg,
            rawDxNorm = raw.dxNorm,
            rawDyNorm = raw.dyNorm,
            blobScore = blob.score,
            blobPixels = blob.count,
            areaPct = raw.areaRatio * 100f,
            bbox = raw.bbox,
            aspectRatio = aspectRatio(raw.bbox),
            fillRatio = if (bboxArea > 0) blob.count.toFloat() / bboxArea else 0f,
            ffcActive = false,
            skipFrames = skipFrames,
            missedFrames = missedFrames,
            analysisMethod = ThermalConfig.AnalysisMethod.CV,
            mlScore = null
        )

        val now = System.currentTimeMillis()
        if (now - lastCheckLogMs > 2_000) {
            lastCheckLogMs = now
            AppLogger.log(
                "THERMAL_CHECK",
                String.format(
                    Locale.US,
                    "frame=%d, method=%s, raw=(%.1f,%.1f,%.1f), smooth=(%.1f,%.1f,%.1f), " +
                        "dxdy=(%.3f,%.3f), area=%.1f%%, bbox=[%d,%d]-[%d,%d], asp=%.2f, fill=%.2f, " +
                        "conf=%.2f, thr=%.1f, mean=%.1f, score=%.0f, blobPx=%d, missed=%d",
                    diagnostics.frameIndex,
                    diagnostics.analysisMethod,
                    diagnostics.rawYawDeg, diagnostics.rawPitchDeg, diagnostics.rawRollDeg,
                    smoothed.yawDeg, smoothed.pitchDeg, smoothed.rollDeg,
                    smoothed.dxNorm, smoothed.dyNorm, diagnostics.areaPct,
                    diagnostics.bbox.left, diagnostics.bbox.top,
                    diagnostics.bbox.right, diagnostics.bbox.bottom,
                    diagnostics.aspectRatio, diagnostics.fillRatio,
                    smoothed.confidence, smoothed.threshold, smoothed.meanBrightness,
                    diagnostics.blobScore, diagnostics.blobPixels, diagnostics.missedFrames
                )
            )
        }

        return ThermalAnalysisResult.Detected(smoothed, raw, diagnostics)
    }

    override fun reset() {
        emaMean = -1f
        emaStd = 0f
        previousGray = null
        previousWidth = 0
        previousHeight = 0
        skipFrames = 0
        missedFrames = 0
        frameIndex = 0
        resetSmoothing()
    }

    private fun downsampleLuma(frame: ThermalFrame): GrayFrame? {
        val yPlaneSize = frame.width * frame.height
        if (frame.width <= 0 || frame.height <= 0 || frame.data.size < yPlaneSize) {
            return null
        }

        val step = max(1, frame.width / targetWidth)
        val width = frame.width / step
        val height = frame.height / step
        if (width <= 0 || height <= 0) return null

        val out = ByteArray(width * height)
        var dst = 0
        var srcY = 0
        while (srcY < frame.height) {
            var srcX = 0
            while (srcX < frame.width) {
                out[dst++] = frame.data[srcY * frame.width + srcX]
                srcX += step
            }
            srcY += step
        }
        return GrayFrame(width, height, out)
    }

    private fun computeStats(gray: GrayFrame): FrameStats {
        val pixels = gray.pixels
        val histogram = IntArray(256)
        var sum = 0.0
        var sumSq = 0.0

        for (value in pixels) {
            val v = value.toInt() and 0xFF
            histogram[v]++
            sum += v
            sumSq += v * v
        }

        val n = pixels.size.toDouble()
        val mean = (sum / n).toFloat()
        val variance = (sumSq / n - mean * mean).coerceAtLeast(0.0)
        return FrameStats(mean, sqrt(variance).toFloat(), histogram)
    }

    private fun isFfc(gray: GrayFrame, stats: FrameStats): FfcInfo? {
        val prev = previousGray
        if (emaMean < MIN_VALID_MEAN || stats.mean < MIN_VALID_MEAN ||
            stats.mean > MAX_VALID_MEAN || prev == null || prev.size != gray.pixels.size ||
            previousWidth != gray.width || previousHeight != gray.height
        ) {
            return null
        }

        val meanJump = abs(stats.mean - emaMean)
        if (meanJump <= config.ffcMeanJump) return null

        var absDiffSum = 0.0
        var absDiffSqSum = 0.0
        val current = gray.pixels
        for (i in current.indices) {
            val diff = abs((current[i].toInt() and 0xFF) - (prev[i].toInt() and 0xFF)).toDouble()
            absDiffSum += diff
            absDiffSqSum += diff * diff
        }

        val n = current.size.toDouble()
        val absDiffMean = (absDiffSum / n).toFloat()
        val absDiffVariance = (absDiffSqSum / n - absDiffMean * absDiffMean).coerceAtLeast(0.0)
        val absDiffStd = sqrt(absDiffVariance).toFloat()

        val uniformShift = absDiffMean > 5f && absDiffStd < max(3f, absDiffMean * 0.35f)
        val largeUniformJump = meanJump > config.ffcMeanJump * 2f &&
            absDiffMean > 8f &&
            absDiffStd < max(6f, absDiffMean * 0.6f)

        return when {
            uniformShift -> FfcInfo(meanJump, absDiffMean, absDiffStd, "uniformShift")
            largeUniformJump -> FfcInfo(meanJump, absDiffMean, absDiffStd, "largeUniformJump")
            else -> null
        }
    }

    private fun updateEma(stats: FrameStats, hardReset: Boolean) {
        if (hardReset || emaMean < 0f) {
            emaMean = stats.mean
            emaStd = stats.std
            return
        }
        emaMean = emaMean * 0.8f + stats.mean * 0.2f
        emaStd = emaStd * 0.8f + stats.std * 0.2f
    }

    private fun storePrevious(gray: GrayFrame) {
        previousGray = gray.pixels
        previousWidth = gray.width
        previousHeight = gray.height
    }

    private fun findBrightestBlob(gray: GrayFrame, stats: FrameStats): Component? {
        val pixels = gray.pixels
        val width = gray.width
        val height = gray.height
        val total = pixels.size

        val threshold = computeThreshold(stats, total)
        val thresholdInt = threshold.toInt()

        val visited = BooleanArray(total)
        val stack = IntArray(total)
        val minArea = max(12, (total * config.minAreaPct / 100f).toInt())
        val maxArea = (total * config.maxAreaPct / 100f).toInt().coerceIn(1, total)

        var best: Component? = null
        val centerX = width / 2f
        val centerY = height / 2f

        for (index in 0 until total) {
            if (visited[index]) continue
            val value = pixels[index].toInt() and 0xFF
            if (value < thresholdInt) continue

            var stackTop = 0
            stack[stackTop++] = index
            visited[index] = true

            var count = 0
            var sumX = 0L
            var sumY = 0L
            var sumValue = 0L
            var sumXX = 0L
            var sumYY = 0L
            var sumXY = 0L
            var minX = width
            var maxX = -1
            var minY = height
            var maxY = -1

            while (stackTop > 0) {
                val current = stack[--stackTop]
                val x = current % width
                val y = current / width
                val v = pixels[current].toInt() and 0xFF

                count++
                sumX += x
                sumY += y
                sumValue += v
                sumXX += (x * x).toLong()
                sumYY += (y * y).toLong()
                sumXY += (x * y).toLong()
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                if (x > 0) {
                    val neighbor = current - 1
                    if (!visited[neighbor] && (pixels[neighbor].toInt() and 0xFF) >= thresholdInt) {
                        visited[neighbor] = true
                        stack[stackTop++] = neighbor
                    }
                }
                if (x < width - 1) {
                    val neighbor = current + 1
                    if (!visited[neighbor] && (pixels[neighbor].toInt() and 0xFF) >= thresholdInt) {
                        visited[neighbor] = true
                        stack[stackTop++] = neighbor
                    }
                }
                if (y > 0) {
                    val neighbor = current - width
                    if (!visited[neighbor] && (pixels[neighbor].toInt() and 0xFF) >= thresholdInt) {
                        visited[neighbor] = true
                        stack[stackTop++] = neighbor
                    }
                }
                if (y < height - 1) {
                    val neighbor = current + width
                    if (!visited[neighbor] && (pixels[neighbor].toInt() and 0xFF) >= thresholdInt) {
                        visited[neighbor] = true
                        stack[stackTop++] = neighbor
                    }
                }
            }

            if (count < minArea || count > maxArea) continue

            val bboxW = maxX - minX + 1
            val bboxH = maxY - minY + 1
            val fillRatio = count.toFloat() / (bboxW * bboxH)
            val aspect = max(bboxW, bboxH).toFloat() / min(bboxW, bboxH)
            if (fillRatio < config.minFillRatio || aspect > config.maxAspectRatio) continue

            val meanValue = sumValue.toFloat() / count
            val contrastScore = meanValue - threshold + 1f
            val score = when (config.blobSelectMode) {
                ThermalConfig.BlobSelectMode.BRIGHTEST -> count * contrastScore
                ThermalConfig.BlobSelectMode.LARGEST -> count.toFloat()
                ThermalConfig.BlobSelectMode.NEAREST_CENTER -> {
                    val cx = sumX.toFloat() / count
                    val cy = sumY.toFloat() / count
                    -sqrt((cx - centerX) * (cx - centerX) + (cy - centerY) * (cy - centerY))
                }
            }
            if (config.blobSelectMode == ThermalConfig.BlobSelectMode.BRIGHTEST && score <= 0f) continue

            val component = Component(
                count = count,
                sumX = sumX,
                sumY = sumY,
                sumValue = sumValue,
                sumXX = sumXX,
                sumYY = sumYY,
                sumXY = sumXY,
                minX = minX,
                maxX = maxX,
                minY = minY,
                maxY = maxY,
                score = score
            )
            if (best == null || component.score > best.score) {
                best = component
            }
        }

        return best
    }

    private fun buildMetrics(
        gray: GrayFrame,
        component: Component,
        stats: FrameStats
    ): ThermalMetrics {
        val width = gray.width
        val height = gray.height
        val total = width * height

        val cx = component.sumX.toFloat() / component.count
        val cy = component.sumY.toFloat() / component.count
        val meanValue = component.sumValue.toFloat() / component.count

        val mu20 = component.sumXX.toFloat() / component.count - cx * cx
        val mu02 = component.sumYY.toFloat() / component.count - cy * cy
        val mu11 = component.sumXY.toFloat() / component.count - cx * cy
        val rollRad = 0.5 * atan2(2.0 * mu11.toDouble(), (mu20 - mu02).toDouble())
        val rollDeg = normalizeRoll(Math.toDegrees(rollRad).toFloat())

        val dxNorm = cx / width - 0.5f
        val dyNorm = cy / height - 0.5f

        val hfovRad = Math.toRadians(config.horizontalFovDeg.toDouble())
        val vfovRad = 2.0 * atan(tan(hfovRad / 2.0) * height / width)
        val yawDeg = Math.toDegrees(
            atan(dxNorm * 2.0 * tan(hfovRad / 2.0))
        ).toFloat()
        val pitchDeg = Math.toDegrees(
            atan(dyNorm * 2.0 * tan(vfovRad / 2.0))
        ).toFloat()

        val areaRatio = component.count.toFloat() / total
        val threshold = computeThreshold(stats, total)
        val contrastScore = ((meanValue - threshold) / 30f).coerceIn(0f, 1f)
        val areaScore = (component.count.toFloat() / (total * config.confidenceRefAreaPct / 100f))
            .coerceIn(0f, 1f)
        val confidence = (0.4f * contrastScore + 0.6f * areaScore).coerceIn(0f, 1f)

        return ThermalMetrics(
            yawDeg = yawDeg,
            pitchDeg = pitchDeg,
            rollDeg = rollDeg,
            dxNorm = dxNorm,
            dyNorm = dyNorm,
            confidence = confidence,
            areaRatio = areaRatio,
            bbox = ThermalBoundingBox(
                left = component.minX,
                top = component.minY,
                right = component.maxX,
                bottom = component.maxY
            ),
            meanBrightness = meanValue,
            threshold = threshold
        )
    }

    private fun smooth(metrics: ThermalMetrics): ThermalMetrics {
        if (config.smoothingMode == ThermalConfig.SmoothingMode.NONE) return metrics

        return metrics.copy(
            yawDeg = smoothValue(metrics.yawDeg, yawHistory),
            pitchDeg = smoothValue(metrics.pitchDeg, pitchHistory),
            rollDeg = smoothRollValue(metrics.rollDeg, rollHistory),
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

    private fun smoothRollValue(value: Float, history: MutableList<Float>): Float {
        val normalized = normalizeRoll(value)
        if (config.smoothingMode == ThermalConfig.SmoothingMode.NONE) return normalized

        val result = when (config.smoothingMode) {
            ThermalConfig.SmoothingMode.NONE -> normalized
            ThermalConfig.SmoothingMode.EMA -> {
                val previous = history.lastOrNull()
                if (previous == null) normalized
                else previous + (unwrapRollNear(normalized, previous) - previous) * config.smoothingAlpha
            }
            ThermalConfig.SmoothingMode.AVERAGE -> {
                history.add(unwrapRollNear(normalized, history.lastOrNull() ?: normalized))
                trimHistory(history)
                history.average().toFloat()
            }
            ThermalConfig.SmoothingMode.MEDIAN -> {
                history.add(unwrapRollNear(normalized, history.lastOrNull() ?: normalized))
                trimHistory(history)
                history.sorted()[history.size / 2]
            }
        }
        val normalizedResult = normalizeRoll(result)
        if (config.smoothingMode == ThermalConfig.SmoothingMode.EMA) {
            history.add(normalizedResult)
            trimHistory(history)
        }
        return normalizedResult
    }

    private fun unwrapRollNear(value: Float, reference: Float): Float {
        var result = value
        while (result - reference > 90f) result -= 180f
        while (result - reference < -90f) result += 180f
        return result
    }

    private fun normalizeRoll(degrees: Float): Float {
        var result = degrees
        while (result >= 90f) result -= 180f
        while (result < -90f) result += 180f
        return result
    }

    private fun aspectRatio(bbox: ThermalBoundingBox): Float {
        if (bbox.width <= 0 || bbox.height <= 0) return 0f
        return max(bbox.width, bbox.height).toFloat() / min(bbox.width, bbox.height)
    }

    private fun trimHistory(history: MutableList<Float>) {
        while (history.size > config.smoothingWindow.coerceAtLeast(1)) {
            history.removeAt(0)
        }
    }

    private fun resetSmoothing() {
        yawHistory.clear()
        pitchHistory.clear()
        rollHistory.clear()
        dxHistory.clear()
        dyHistory.clear()
    }

    private fun computeThreshold(stats: FrameStats, total: Int): Float {
        val percentileValue = percentile(stats.histogram, total, config.thresholdPercentile).toFloat()
        return max(
            max(percentileValue, stats.mean + stats.std * config.thresholdStdMult),
            stats.mean + config.thresholdOffset
        ).coerceIn(1f, 250f)
    }

    private fun percentile(histogram: IntArray, total: Int, fraction: Float): Int {
        val target = (total * fraction.coerceIn(0f, 1f)).toInt().coerceIn(0, total)
        var cumulative = 0
        for (value in histogram.indices) {
            cumulative += histogram[value]
            if (cumulative >= target) {
                return value
            }
        }
        return 255
    }
}
