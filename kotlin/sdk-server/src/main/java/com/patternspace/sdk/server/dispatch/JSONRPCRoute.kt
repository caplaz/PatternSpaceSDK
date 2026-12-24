package com.patternspace.sdk.server.dispatch

/** Every method the server routes. */
internal enum class JSONRPCRoute(val method: String) {
    CAPABILITIES_LIST("capabilities.list"),
    DEVICE_INFO("device.info"),
    DEVICE_STATUS("device.status"),
    DEVICE_SIGNAL_SNAPSHOT("device.signalSnapshot"),
    PATTERN_LIST("pattern.list"),
    PATTERN_GET("pattern.get"),
    PATTERN_DISPLAY("pattern.display"),
    PATTERN_DISPLAY_COLOR("pattern.displayColor"),
    PATTERN_DISPLAY_PATCH("pattern.displayPatch"),
    PATTERN_DISPLAY_PROBE("pattern.displayProbe"),
    PATTERN_CLEAR("pattern.clear"),
    DISPLAY_LIST("display.list"),
    DISPLAY_SET_PEAK_WHITE("display.setPeakWhite"),
    DISPLAY_LIST_OUTPUT_COLOR_PRESETS("display.listOutputColorPresets"),
    DISPLAY_GET_OUTPUT_COLOR_PRESET("display.getOutputColorPreset"),
    DISPLAY_SET_OUTPUT_COLOR_PRESET("display.setOutputColorPreset"),
    DISPLAY_SET_MEASUREMENT_RANGE("display.setMeasurementRange"),
    OUTPUT_BLANK("output.blank"),
    OUTPUT_RESUME("output.resume"),
    CALIBRATION_BEGIN_LUT_UPLOAD("calibration.beginLUTUpload"),
    CALIBRATION_UPLOAD_LUT_CHUNK("calibration.uploadLUTChunk"),
    CALIBRATION_COMMIT_LUT_UPLOAD("calibration.commitLUTUpload"),
    CALIBRATION_CLEAR_LUT("calibration.clearLUT"),
    ;

    /** Requests that take content off the output, which must work while the host is slow. */
    val isStop: Boolean get() = this == OUTPUT_BLANK || this == OUTPUT_RESUME || this == PATTERN_CLEAR

    companion object {
        private val byMethod = entries.associateBy { it.method }
        fun fromMethod(method: String): JSONRPCRoute? = byMethod[method]

        /** Method names by namespace. */
        val manifest: Map<String, List<String>> =
            entries.groupBy({ it.method.substringBefore('.') }, { it.method.substringAfter('.') })
    }
}
