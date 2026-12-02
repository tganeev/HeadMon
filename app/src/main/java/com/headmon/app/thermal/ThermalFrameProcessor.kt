package com.headmon.app.thermal

interface ThermalFrameProcessor {
    fun analyze(frame: ThermalFrame): ThermalAnalysisResult

    fun reset()

    fun close() = Unit
}
