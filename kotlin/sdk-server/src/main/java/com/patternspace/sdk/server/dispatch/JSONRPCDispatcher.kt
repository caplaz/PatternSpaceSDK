package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.JSONRPCErrorPayload
import com.patternspace.sdk.core.json.JSONRPCErrorResponse
import com.patternspace.sdk.core.json.JSONRPCId
import com.patternspace.sdk.core.json.JSONRPCSuccessResponse
import com.patternspace.sdk.core.json.JSONParseException
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.BeginLUTUploadParams
import com.patternspace.sdk.core.models.CapabilitiesResult
import com.patternspace.sdk.core.models.CommitLUTUploadParams
import com.patternspace.sdk.core.models.GetOutputColorPresetParams
import com.patternspace.sdk.core.models.OutputColorPresetId
import com.patternspace.sdk.core.models.OutputColorPresetMeasurementRange
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatchRectangle
import com.patternspace.sdk.core.models.RangeScaling
import com.patternspace.sdk.core.models.RangeScalingResult
import com.patternspace.sdk.core.models.SetMeasurementRangeParams
import com.patternspace.sdk.core.models.SetOutputColorPresetParams
import com.patternspace.sdk.core.models.SetPeakWhiteParams
import com.patternspace.sdk.core.models.SignalProbeParams
import com.patternspace.sdk.core.models.SignalSnapshotResponse
import com.patternspace.sdk.core.models.UploadLUTChunkParams
import com.patternspace.sdk.server.OutputRequestContext
import com.patternspace.sdk.server.PatternSpaceServerDelegate
import com.patternspace.sdk.server.rangeScalingUnsupported
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Checks a request, calls the delegate and builds the answer. */
internal class JSONRPCDispatcher(private val delegate: PatternSpaceServerDelegate) {
    suspend fun dispatch(data: ByteArray, context: OutputRequestContext): ByteArray = dispatch(parse(data), context)

    /** @param request what [parse] returned */
    suspend fun dispatch(request: JSONValue?, context: OutputRequestContext): ByteArray {
        if (request == null) return errorResponse(null, PSErrorCode.PARSE_ERROR)
        val members = request.objectValue
            ?: return errorResponse(null, PSErrorCode.INVALID_REQUEST, "Batch requests are not supported")
        val id = JSONRPCId.from(members["id"])
        if (members["jsonrpc"]?.stringValue != "2.0") {
            return errorResponse(id, PSErrorCode.INVALID_REQUEST, "jsonrpc must be '2.0'")
        }
        val method = members["method"]?.stringValue
        if (method.isNullOrEmpty()) return errorResponse(id, PSErrorCode.INVALID_REQUEST, "method is required")
        if (id == null) return errorResponse(null, PSErrorCode.INVALID_REQUEST, "id is required and must not be null")

        return try {
            val route = JSONRPCRoute.fromMethod(method) ?: throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)
            val response = encode(JSONRPCSuccessResponse(id, call(route, RequestParams(members["params"]), context)).toJsonValue())
            if (route == JSONRPCRoute.DEVICE_SIGNAL_SNAPSHOT && response.size > SignalSnapshotResponse.MAXIMUM_PAYLOAD_BYTES) {
                return errorResponse(id, PSErrorCode.INTERNAL_ERROR, "Signal snapshot exceeds payload limit")
            }
            response
        } catch (error: PSDispatchError) {
            errorResponse(id, error.code, error.message, error.data)
        } catch (_: CancellationException) {
            // Either this request was cancelled, or only something the host waited for.
            currentCoroutineContext().ensureActive()
            errorResponse(id, PSErrorCode.INTERNAL_ERROR)
        } catch (_: Exception) {
            errorResponse(id, PSErrorCode.INTERNAL_ERROR)
        }
    }

    private suspend fun call(route: JSONRPCRoute, params: RequestParams, context: OutputRequestContext): JSONValue = when (route) {
        JSONRPCRoute.CAPABILITIES_LIST -> JSONValue.encode(withoutUnsupported(delegate.capabilities()))
        JSONRPCRoute.DEVICE_INFO -> JSONValue.encode(delegate.deviceInfo())
        JSONRPCRoute.DEVICE_STATUS -> JSONValue.encode(delegate.deviceStatus())
        JSONRPCRoute.DEVICE_SIGNAL_SNAPSHOT -> signalSnapshot(params, context)
        JSONRPCRoute.PATTERN_LIST -> {
            val patterns = delegate.listPatterns(params["category"]?.stringValue, params["subcategory"]?.stringValue)
            jsonObjectOf("patterns" to JSONValue.encode(patterns))
        }
        JSONRPCRoute.PATTERN_GET -> JSONValue.encode(delegate.getPattern(patternId(params)))
        JSONRPCRoute.PATTERN_DISPLAY -> {
            val id = patternId(params)
            requireSourceActive()
            delegate.displayPattern(id, context)
            jsonObjectOf("patternId" to id.jsonString())
        }
        JSONRPCRoute.PATTERN_DISPLAY_COLOR -> displayColor(params, context)
        JSONRPCRoute.PATTERN_DISPLAY_PATCH -> {
            val patch = params.patch()
            requireRangeScalingSupport(patch.rangeScaling)
            requireSourceActive()
            delegate.displayPatch(patch, context)
            patternResult(patch.rangeScaling)
        }
        JSONRPCRoute.PATTERN_DISPLAY_PROBE -> displayProbe(params, context)
        JSONRPCRoute.PATTERN_CLEAR -> {
            requireSourceActive()
            delegate.clearDisplay(context)
            jsonObjectOf()
        }
        JSONRPCRoute.DISPLAY_LIST -> JSONValue.encode(delegate.listDisplays())
        JSONRPCRoute.DISPLAY_SET_PEAK_WHITE -> {
            val request = SetPeakWhiteParams(params.nonEmptyString("displayId"), params.number("peakWhite"))
            InputValidator.validatePeakWhite(request.peakWhite)
            JSONValue.encode(delegate.setPeakWhite(request))
        }
        JSONRPCRoute.DISPLAY_LIST_OUTPUT_COLOR_PRESETS ->
            JSONValue.encode(delegate.listOutputColorPresets(params.nonEmptyString("displayId")))
        JSONRPCRoute.DISPLAY_GET_OUTPUT_COLOR_PRESET -> JSONValue.encode(
            delegate.getOutputColorPreset(GetOutputColorPresetParams(params.nonEmptyString("displayId"), presetId(params))),
        )
        JSONRPCRoute.DISPLAY_SET_OUTPUT_COLOR_PRESET -> JSONValue.encode(
            delegate.setOutputColorPreset(SetOutputColorPresetParams(params.nonEmptyString("displayId"), presetId(params))),
        )
        JSONRPCRoute.DISPLAY_SET_MEASUREMENT_RANGE -> {
            val displayId = params.nonEmptyString("displayId")
            val range = OutputColorPresetMeasurementRange(params.nonEmptyString("measurementRange"))
            JSONValue.encode(delegate.setMeasurementRange(SetMeasurementRangeParams(displayId, range)))
        }
        JSONRPCRoute.OUTPUT_BLANK -> {
            params.requireNone()
            requireSourceActive()
            JSONValue.encode(delegate.blankOutput(context))
        }
        JSONRPCRoute.OUTPUT_RESUME -> {
            params.requireNone()
            requireSourceActive()
            JSONValue.encode(delegate.resumeOutput(context))
        }
        // LUT calls configure a connection and do not write to the output, so they need no active source.
        JSONRPCRoute.CALIBRATION_BEGIN_LUT_UPLOAD -> {
            val size = params.int("size")
            val hash = params.string("sha256")
            val request = BeginLUTUploadParams(InputValidator.lutSize(size), InputValidator.lowercaseSHA256(hash))
            JSONValue.encode(delegate.beginLUTUpload(request, context))
        }
        JSONRPCRoute.CALIBRATION_UPLOAD_LUT_CHUNK -> {
            val request = UploadLUTChunkParams(params.string("uploadId"), params.int("index"), params.string("data"))
            if (request.index < 0) {
                throw PSDispatchError(
                    PSErrorCode.INVALID_PARAMS, "index must not be negative", jsonObjectOf("reason" to "outOfOrder".jsonString()),
                )
            }
            InputValidator.lutChunk(request.data)
            JSONValue.encode(delegate.uploadLUTChunk(request, context))
        }
        JSONRPCRoute.CALIBRATION_COMMIT_LUT_UPLOAD -> {
            val hash = InputValidator.lowercaseSHA256(params.string("sha256"))
            val request = CommitLUTUploadParams(
                params.optionalString("uploadId"), hash, params.optionalString("name"), params.optionalBoolean("apply"),
            )
            JSONValue.encode(delegate.commitLUTUpload(request, context))
        }
        JSONRPCRoute.CALIBRATION_CLEAR_LUT -> {
            params.requireNone()
            JSONValue.encode(delegate.clearLUT(context))
        }
    }

    private suspend fun displayColor(params: RequestParams, context: OutputRequestContext): JSONValue {
        val color = PSColor(params.number("r"), params.number("g"), params.number("b"))
        val depth = params.int("bitDepth")
        InputValidator.validateColor(color.r, color.g, color.b)
        val bitDepth = RequestParams.bitDepth(depth)
        val rangeScaling = params.rangeScaling()
        requireRangeScalingSupport(rangeScaling)
        requireSourceActive()
        val size = params["size"]?.numberValue
        if (size == null) {
            delegate.displayColor(color, bitDepth, rangeScaling, context)
        } else {
            val rectangle = PatchRectangle(color, InputValidator.rectangleForCenteredPatch(size))
            delegate.displayPatch(PatchParams(PSColor(0.0, 0.0, 0.0), listOf(rectangle), bitDepth, rangeScaling), context)
        }
        return patternResult(rangeScaling)
    }

    private suspend fun signalSnapshot(params: RequestParams, context: OutputRequestContext): JSONValue {
        if (!delegate.supportsSignalSnapshot) throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)
        params.requireNone()
        return JSONValue.parse(delegate.signalSnapshot(context).validatedData())
    }

    private suspend fun displayProbe(params: RequestParams, context: OutputRequestContext): JSONValue {
        if (!delegate.supportsSignalProbe) throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)
        val guard = params["expectedContextGuard"]?.stringValue
        if (guard == null || !SignalProbeParams.isValidGuard(guard)) {
            throw RequestParams.invalid("expectedContextGuard must be a bounded nonempty printable token")
        }
        val patch = params.patch()
        requireRangeScalingSupport(patch.rangeScaling)
        requireSourceActive()
        delegate.displayProbe(SignalProbeParams(patch, guard), context)
        return patternResult(patch.rangeScaling)
    }

    private fun patternId(params: RequestParams) = params.string("patternId").also(InputValidator::validatePatternId)
    private fun presetId(params: RequestParams) = OutputColorPresetId(params.nonEmptyString("presetId"))

    private fun requireSourceActive() {
        if (!delegate.isSourceActive) throw PSDispatchError(PSErrorCode.SOURCE_NOT_ACTIVE)
    }

    /** Refuses an unscaled request on a host that would scale it anyway. */
    private fun requireRangeScalingSupport(rangeScaling: RangeScaling?) {
        if (rangeScaling == RangeScaling.UNSCALED && !delegate.supportsRangeScalingControl) throw rangeScalingUnsupported()
    }

    /** Confirms the range scaling when the request asked for one. */
    private fun patternResult(rangeScaling: RangeScaling?): JSONValue =
        rangeScaling?.let { JSONValue.encode(RangeScalingResult(it)) } ?: jsonObjectOf()

    /** Removes what the delegate does not support, and leaves the rest as the host wrote it. */
    private fun withoutUnsupported(capabilities: CapabilitiesResult): CapabilitiesResult {
        val hidden = buildSet {
            if (!delegate.supportsSignalSnapshot) add("device" to "signalSnapshot")
            if (!delegate.supportsSignalProbe) add("pattern" to "displayProbe")
        }
        val features = capabilities.features
        return capabilities.copy(
            namespaces = capabilities.namespaces.mapValues { (namespace, methods) -> methods.filter { namespace to it !in hidden } },
            features = features.copy(
                signalSnapshot = features.signalSnapshot.takeIf { delegate.supportsSignalSnapshot },
                signalProbe = features.signalProbe.takeIf { delegate.supportsSignalProbe },
                rangeScalingControl = features.rangeScalingControl.takeIf { delegate.supportsRangeScalingControl },
            ),
        )
    }

    companion object {
        /** Null when the bytes are not JSON. */
        fun parse(data: ByteArray): JSONValue? = try {
            JSONValue.parse(data)
        } catch (_: JSONParseException) {
            null
        }

        fun rateLimitResponse(request: JSONValue?): ByteArray =
            errorResponse(JSONRPCId.from(request?.objectValue?.get("id")), PSErrorCode.RATE_LIMIT_EXCEEDED)

        /** Uses a null ID when the request had none that can be repeated. */
        private fun errorResponse(id: JSONRPCId?, code: PSErrorCode, message: String? = null, data: JSONValue? = null): ByteArray {
            val error = JSONRPCErrorPayload(code.rawValue, message ?: code.defaultMessage, data)
            val response = id?.let { JSONRPCErrorResponse(it, error).toJsonValue() } ?: jsonObjectOf(
                "jsonrpc" to "2.0".jsonString(),
                "id" to JSONValue.Null,
                "error" to error.toJsonValue(),
            )
            return encode(response)
        }

        private fun encode(value: JSONValue): ByteArray = JSONValue.stringify(value).encodeToByteArray()
    }
}
