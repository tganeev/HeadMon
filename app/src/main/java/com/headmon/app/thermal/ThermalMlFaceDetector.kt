package com.headmon.app.thermal

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

data class ThermalMlDetection(
    val bbox: ThermalBoundingBox,
    val score: Float
)

class ThermalMlFaceDetector(context: Context) : AutoCloseable {

    private val interpreter: Interpreter
    private val inputBuffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3)
        .order(ByteOrder.nativeOrder())
    private val outputBoxes = Array(1) { Array(OUTPUT_COUNT) { FloatArray(4) } }
    private val outputScores = Array(1) { FloatArray(OUTPUT_COUNT) }
    private val outputClasses = Array(1) { FloatArray(OUTPUT_COUNT) }
    private val outputCount = FloatArray(1)
    private val outputBuffers = mapOf<Int, Any>(
        BOXES_INDEX to outputBoxes,
        SCORES_INDEX to outputScores,
        CLASSES_INDEX to outputClasses,
        COUNT_INDEX to outputCount
    )

    init {
        val model = context.assets.open(MODEL_ASSET).use { it.readBytes() }
        val modelBuffer = ByteBuffer.allocateDirect(model.size)
            .order(ByteOrder.nativeOrder())
            .put(model)
            .apply { rewind() }
        interpreter = Interpreter(
            modelBuffer,
            Interpreter.Options().apply { setNumThreads(2) }
        )
        validateOutputs()
    }

    fun detect(frame: ThermalFrame, minScore: Float): ThermalMlDetection? {
        if (frame.width <= 0 || frame.height <= 0) return null
        if (frame.data.size < frame.width * frame.height) return null

        val scale = min(
            INPUT_SIZE.toFloat() / frame.width,
            INPUT_SIZE.toFloat() / frame.height
        )
        val scaledWidth = (frame.width * scale).roundToInt().coerceIn(1, INPUT_SIZE)
        val scaledHeight = (frame.height * scale).roundToInt().coerceIn(1, INPUT_SIZE)
        val offsetX = (INPUT_SIZE - scaledWidth) / 2
        val offsetY = (INPUT_SIZE - scaledHeight) / 2

        fillInput(frame, scale, scaledWidth, scaledHeight, offsetX, offsetY)
        interpreter.runForMultipleInputsOutputs(arrayOf(inputBuffer), outputBuffers)

        val count = outputCount[0].toInt().coerceIn(0, OUTPUT_COUNT)
        var best: ThermalMlDetection? = null
        for (i in 0 until count) {
            val score = outputScores[0][i]
            if (score < minScore) continue

            val box = outputBoxes[0][i]
            val left = ((box[1] * INPUT_SIZE - offsetX) / scale).coerceIn(0f, frame.width - 1f)
            val top = ((box[0] * INPUT_SIZE - offsetY) / scale).coerceIn(0f, frame.height - 1f)
            val right = ((box[3] * INPUT_SIZE - offsetX) / scale).coerceIn(0f, frame.width - 1f)
            val bottom = ((box[2] * INPUT_SIZE - offsetY) / scale).coerceIn(0f, frame.height - 1f)
            if (right <= left || bottom <= top) continue

            val detection = ThermalMlDetection(
                bbox = ThermalBoundingBox(
                    left = left.toInt(),
                    top = top.toInt(),
                    right = right.toInt(),
                    bottom = bottom.toInt()
                ),
                score = score
            )
            if (best == null || detection.score > best.score) {
                best = detection
            }
        }
        return best
    }

    private fun fillInput(
        frame: ThermalFrame,
        scale: Float,
        scaledWidth: Int,
        scaledHeight: Int,
        offsetX: Int,
        offsetY: Int
    ) {
        inputBuffer.clear()
        val data = frame.data
        val width = frame.width
        val height = frame.height

        for (y in 0 until INPUT_SIZE) {
            for (x in 0 until INPUT_SIZE) {
                val value = if (
                    x >= offsetX && x < offsetX + scaledWidth &&
                    y >= offsetY && y < offsetY + scaledHeight
                ) {
                    val sx = ((x - offsetX) / scale).coerceIn(0f, width - 1f)
                    val sy = ((y - offsetY) / scale).coerceIn(0f, height - 1f)
                    sampleBilinear(data, width, height, sx, sy)
                } else {
                    0
                }
                inputBuffer.put(value.toByte())
                inputBuffer.put(value.toByte())
                inputBuffer.put(value.toByte())
            }
        }
        inputBuffer.rewind()
    }

    private fun sampleBilinear(data: ByteArray, width: Int, height: Int, x: Float, y: Float): Int {
        val x0 = x.toInt().coerceIn(0, width - 1)
        val y0 = y.toInt().coerceIn(0, height - 1)
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val fx = x - x0
        val fy = y - y0

        val v00 = data[y0 * width + x0].toInt() and 0xFF
        val v10 = data[y0 * width + x1].toInt() and 0xFF
        val v01 = data[y1 * width + x0].toInt() and 0xFF
        val v11 = data[y1 * width + x1].toInt() and 0xFF
        val top = v00 + (v10 - v00) * fx
        val bottom = v01 + (v11 - v01) * fx
        return (top + (bottom - top) * fy).roundToInt().coerceIn(0, 255)
    }

    private fun validateOutputs() {
        require(interpreter.outputTensorCount == 4) {
            "Unexpected thermal model output count: ${interpreter.outputTensorCount}"
        }
        require(interpreter.getOutputTensor(BOXES_INDEX).shape().contentEquals(intArrayOf(1, OUTPUT_COUNT, 4))) {
            "Unexpected boxes shape: ${interpreter.getOutputTensor(BOXES_INDEX).shape().contentToString()}"
        }
        require(interpreter.getOutputTensor(SCORES_INDEX).shape().contentEquals(intArrayOf(1, OUTPUT_COUNT))) {
            "Unexpected scores shape: ${interpreter.getOutputTensor(SCORES_INDEX).shape().contentToString()}"
        }
        require(interpreter.getOutputTensor(CLASSES_INDEX).shape().contentEquals(intArrayOf(1, OUTPUT_COUNT))) {
            "Unexpected classes shape: ${interpreter.getOutputTensor(CLASSES_INDEX).shape().contentToString()}"
        }
        require(interpreter.getOutputTensor(COUNT_INDEX).shape().contentEquals(intArrayOf(1))) {
            "Unexpected count shape: ${interpreter.getOutputTensor(COUNT_INDEX).shape().contentToString()}"
        }
    }

    override fun close() {
        interpreter.close()
    }

    companion object {
        private const val MODEL_ASSET = "thermal_face.tflite"
        private const val INPUT_SIZE = 192
        private const val OUTPUT_COUNT = 500
        private const val BOXES_INDEX = 0
        private const val CLASSES_INDEX = 1
        private const val SCORES_INDEX = 2
        private const val COUNT_INDEX = 3
    }
}
