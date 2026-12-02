package com.headmon.app.thermal

import android.content.SharedPreferences

data class ThermalConfig(
    val horizontalFovDeg: Float = 50f,
    val thresholdPercentile: Float = 0.80f,
    val thresholdStdMult: Float = 0.8f,
    val thresholdOffset: Float = 6f,
    val minAreaPct: Float = 2f,
    val maxAreaPct: Float = 70f,
    val minFillRatio: Float = 0.15f,
    val maxAspectRatio: Float = 3.5f,
    val analysisMethod: AnalysisMethod = AnalysisMethod.CV,
    val blobSelectMode: BlobSelectMode = BlobSelectMode.BRIGHTEST,
    val smoothingMode: SmoothingMode = SmoothingMode.EMA,
    val smoothingAlpha: Float = 0.35f,
    val smoothingWindow: Int = 10,
    val ffcMeanJump: Float = 10f,
    val ffcSkipFrames: Int = 5,
    val ffcResetSmoothing: Boolean = true,
    val confidenceRefAreaPct: Float = 5f,
    val minConfidence: Float = 0.6f,
    val yawThreshold: Float = 3f,
    val pitchThreshold: Float = 5f,
    val rollThreshold: Float = 8f,
    val useYaw: Boolean = true,
    val usePitch: Boolean = true,
    val useRoll: Boolean = false,
    val dxThreshold: Float = 0.02f,
    val dyThreshold: Float = 0.02f,
    val shapeThresholdPct: Float = 6f,
    val metricMode: MetricMode = MetricMode.ANGLES,
    val combineMode: CombineMode = CombineMode.ANY,
    val deviationDelayMs: Long = 1500L,
    val returnDelayMs: Long = 500L,
    val clearThresholdPct: Float = 0.7f,
    val calibrationGraceMs: Long = 1000L,
    val calibrationFrames: Int = 1,
    val baselineDriftRate: Float = 0f
) {
    enum class AnalysisMethod { CV, ML }

    enum class BlobSelectMode { BRIGHTEST, LARGEST, NEAREST_CENTER }

    enum class SmoothingMode { NONE, EMA, AVERAGE, MEDIAN }

    enum class MetricMode { ANGLES, OFFSET, SHAPE, COMBINED }

    enum class CombineMode { ANY, ALL, MAX }

    companion object {
        const val KEY_HFOV = "thermal_hfov_deg"
        const val KEY_THRESHOLD_PERCENTILE = "thermal_threshold_percentile"
        const val KEY_THRESHOLD_STD_MULT = "thermal_threshold_std_mult"
        const val KEY_THRESHOLD_OFFSET = "thermal_threshold_offset"
        const val KEY_MIN_AREA_PCT = "thermal_min_area_pct"
        const val KEY_MAX_AREA_PCT = "thermal_max_area_pct"
        const val KEY_MIN_FILL_RATIO = "thermal_min_fill_ratio"
        const val KEY_MAX_ASPECT_RATIO = "thermal_max_aspect_ratio"
        const val KEY_ANALYSIS_METHOD = "thermal_analysis_method"
        const val KEY_BLOB_SELECT_MODE = "thermal_blob_select_mode"
        const val KEY_SMOOTHING_MODE = "thermal_smoothing_mode"
        const val KEY_SMOOTHING_ALPHA = "thermal_smoothing_alpha"
        const val KEY_SMOOTHING_WINDOW = "thermal_smoothing_window"
        const val KEY_FFC_MEAN_JUMP = "thermal_ffc_mean_jump"
        const val KEY_FFC_SKIP_FRAMES = "thermal_ffc_skip_frames"
        const val KEY_FFC_RESET_SMOOTHING = "thermal_ffc_reset_smoothing"
        const val KEY_CONFIDENCE_REF_AREA_PCT = "thermal_confidence_ref_area_pct"
        const val KEY_MIN_CONFIDENCE = "thermal_min_confidence"
        const val KEY_YAW_THRESHOLD = "thermal_yaw_threshold"
        const val KEY_PITCH_THRESHOLD = "thermal_pitch_threshold"
        const val KEY_ROLL_THRESHOLD = "thermal_roll_threshold"
        const val KEY_USE_YAW = "thermal_use_yaw"
        const val KEY_USE_PITCH = "thermal_use_pitch"
        const val KEY_USE_ROLL = "thermal_use_roll"
        const val KEY_DX_THRESHOLD = "thermal_dx_threshold"
        const val KEY_DY_THRESHOLD = "thermal_dy_threshold"
        const val KEY_SHAPE_THRESHOLD_PCT = "thermal_shape_threshold_pct"
        const val KEY_METRIC_MODE = "thermal_metric_mode"
        const val KEY_COMBINE_MODE = "thermal_combine_mode"
        const val KEY_DEVIATION_DELAY_MS = "thermal_deviation_delay_ms"
        const val KEY_RETURN_DELAY_MS = "thermal_return_delay_ms"
        const val KEY_CLEAR_THRESHOLD_PCT = "thermal_clear_threshold_pct"
        const val KEY_CALIBRATION_GRACE_MS = "thermal_calibration_grace_ms"
        const val KEY_CALIBRATION_FRAMES = "thermal_calibration_frames"
        const val KEY_BASELINE_DRIFT_RATE = "thermal_baseline_drift_rate"
        const val KEY_DEBUG_OVERLAY = "thermal_debug_overlay"

        fun from(prefs: SharedPreferences): ThermalConfig {
            val legacyThreshold = prefs.getFloat("deviation_threshold", 20f)
            return ThermalConfig(
                horizontalFovDeg = prefs.getFloat(KEY_HFOV, 50f),
                thresholdPercentile = prefs.getFloat(KEY_THRESHOLD_PERCENTILE, 0.80f),
                thresholdStdMult = prefs.getFloat(KEY_THRESHOLD_STD_MULT, 0.8f),
                thresholdOffset = prefs.getFloat(KEY_THRESHOLD_OFFSET, 6f),
                minAreaPct = prefs.getFloat(KEY_MIN_AREA_PCT, 2f).coerceIn(0f, 100f),
                maxAreaPct = prefs.getFloat(KEY_MAX_AREA_PCT, 70f).coerceIn(0f, 100f),
                minFillRatio = prefs.getFloat(KEY_MIN_FILL_RATIO, 0.15f).coerceIn(0f, 1f),
                maxAspectRatio = prefs.getFloat(KEY_MAX_ASPECT_RATIO, 3.5f).coerceIn(1f, 20f),
                analysisMethod = enumPref(prefs, KEY_ANALYSIS_METHOD, AnalysisMethod.CV),
                blobSelectMode = enumPref(prefs, KEY_BLOB_SELECT_MODE, BlobSelectMode.BRIGHTEST),
                smoothingMode = enumPref(prefs, KEY_SMOOTHING_MODE, SmoothingMode.EMA),
                smoothingAlpha = prefs.getFloat(KEY_SMOOTHING_ALPHA, 0.35f),
                smoothingWindow = prefs.getInt(KEY_SMOOTHING_WINDOW, 10).coerceIn(1, 60),
                ffcMeanJump = prefs.getFloat(KEY_FFC_MEAN_JUMP, 10f),
                ffcSkipFrames = prefs.getInt(KEY_FFC_SKIP_FRAMES, 5).coerceIn(0, 30),
                ffcResetSmoothing = prefs.getBoolean(KEY_FFC_RESET_SMOOTHING, true),
                confidenceRefAreaPct = prefs.getFloat(KEY_CONFIDENCE_REF_AREA_PCT, 5f),
                minConfidence = prefs.getFloat(KEY_MIN_CONFIDENCE, 0.6f),
                yawThreshold = prefs.getFloat(KEY_YAW_THRESHOLD, legacyThreshold.coerceIn(0.5f, 30f)),
                pitchThreshold = prefs.getFloat(KEY_PITCH_THRESHOLD, legacyThreshold.coerceIn(0.5f, 30f)),
                rollThreshold = prefs.getFloat(KEY_ROLL_THRESHOLD, legacyThreshold.coerceIn(0.5f, 30f)),
                useYaw = prefs.getBoolean(KEY_USE_YAW, true),
                usePitch = prefs.getBoolean(KEY_USE_PITCH, true),
                useRoll = prefs.getBoolean(KEY_USE_ROLL, false),
                dxThreshold = prefs.getFloat(KEY_DX_THRESHOLD, 0.02f),
                dyThreshold = prefs.getFloat(KEY_DY_THRESHOLD, 0.02f),
                shapeThresholdPct = prefs.getFloat(KEY_SHAPE_THRESHOLD_PCT, 6f),
                metricMode = enumPref(prefs, KEY_METRIC_MODE, MetricMode.ANGLES),
                combineMode = enumPref(prefs, KEY_COMBINE_MODE, CombineMode.ANY),
                deviationDelayMs = prefs.getLong(KEY_DEVIATION_DELAY_MS, 1500L),
                returnDelayMs = prefs.getLong(KEY_RETURN_DELAY_MS, 500L),
                clearThresholdPct = prefs.getFloat(KEY_CLEAR_THRESHOLD_PCT, 0.7f),
                calibrationGraceMs = prefs.getLong(KEY_CALIBRATION_GRACE_MS, 1000L),
                calibrationFrames = prefs.getInt(KEY_CALIBRATION_FRAMES, 1).coerceIn(1, 30),
                baselineDriftRate = prefs.getFloat(KEY_BASELINE_DRIFT_RATE, 0f)
            )
        }

        private inline fun <reified T : Enum<T>> enumPref(
            prefs: SharedPreferences,
            key: String,
            default: T
        ): T = try {
            prefs.getString(key, null)?.let { enumValueOf<T>(it) } ?: default
        } catch (_: IllegalArgumentException) {
            default
        }
    }
}
