package com.patternspace.sdk.server.dispatch

import com.patternspace.sdk.core.json.JSONRPCErrorPayload
import com.patternspace.sdk.core.json.JSONRPCErrorResponse
import com.patternspace.sdk.core.json.JSONRPCId
import com.patternspace.sdk.core.json.JSONRPCSuccessResponse
import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.ColorManagementMode
import com.patternspace.sdk.core.models.DisplayListResult
import com.patternspace.sdk.core.models.OutputColorPresetId
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatchRectangle
import com.patternspace.sdk.core.models.PatternInfo
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.core.models.SetColorManagementModeParams
import com.patternspace.sdk.core.models.SetOutputColorPresetParams
import com.patternspace.sdk.core.models.SetPeakWhiteParams
import com.patternspace.sdk.server.PatternSpaceServerDelegate
import kotlinx.serialization.encodeToString

internal class JSONRPCDispatcher(private val delegate: PatternSpaceServerDelegate) {
    suspend fun dispatch(data: ByteArray): ByteArray {
        val raw = try {
            JSONValue.parse(data)
        } catch (_: Exception) {
            return errorResponseNullId(PSErrorCode.PARSE_ERROR)
        }
        val obj = raw.objectValue ?: return errorResponseNullId(
            PSErrorCode.INVALID_REQUEST,
            "Batch requests are not supported",
        )

        val recoveredId = JSONRPCId.from(obj["id"])
        if (obj["jsonrpc"]?.stringValue != "2.0") {
            return errorResponseOptional(recoveredId, PSErrorCode.INVALID_REQUEST, "jsonrpc must be '2.0'")
        }
        val method = obj["method"]?.stringValue
        if (method.isNullOrEmpty()) {
            return errorResponseOptional(recoveredId, PSErrorCode.INVALID_REQUEST, "method is required")
        }
        val id = recoveredId ?: return errorResponseNullId(
            PSErrorCode.INVALID_REQUEST,
            "id is required and must not be null",
        )
        if (method.startsWith("rpc.")) return errorResponse(id, PSErrorCode.METHOD_NOT_FOUND)

        return try {
            val result = route(method, obj["params"])
            encode(JSONRPCSuccessResponse(id, result).toJsonValue())
        } catch (error: PSDispatchError) {
            errorResponse(id, error.code, error.message, error.data)
        } catch (_: Exception) {
            errorResponse(id, PSErrorCode.INTERNAL_ERROR)
        }
    }

    private suspend fun route(method: String, params: JSONValue?): JSONValue = when (method) {
        "pattern.display" -> handleDisplay(params)
        "pattern.displayColor" -> handleDisplayColor(params)
        "pattern.displayPatch" -> handleDisplayPatch(params)
        "pattern.clear" -> handleClear()
        "pattern.list" -> handleList(params)
        "pattern.get" -> handleGet(params)
        "capabilities.list" -> encodeToJSONValue(delegate.capabilities())
        "device.info" -> encodeToJSONValue(delegate.deviceInfo())
        "device.status" -> encodeToJSONValue(delegate.deviceStatus())
        "display.list" -> encodeToJSONValue(
            try {
                delegate.listDisplays()
            } catch (_: Exception) {
                DisplayListResult(PlatformName.MAC_OS, selectedDisplayId = null, displays = emptyList())
            },
        )
        "display.setPeakWhite" -> handleSetPeakWhite(params)
        "display.listColorManagementModes" -> handleListColorManagementModes(params)
        "display.setColorManagementMode" -> handleSetColorManagementMode(params)
        "display.listOutputColorPresets" -> handleListOutputColorPresets(params)
        "display.setOutputColorPreset" -> handleSetOutputColorPreset(params)
        else -> throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)
    }

    private fun requireSourceActive() {
        if (!delegate.isSourceActive) throw PSDispatchError(PSErrorCode.SOURCE_NOT_ACTIVE)
    }

    private suspend fun handleDisplay(params: JSONValue?): JSONValue {
        val id = params?.objectValue?.get("patternId")?.stringValue
            ?: throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "patternId (string) is required")
        InputValidator.validatePatternId(id)
        requireSourceActive()
        delegate.displayPattern(id)
        return jsonObjectOf("patternId" to id.jsonString())
    }

    private suspend fun handleDisplayColor(params: JSONValue?): JSONValue {
        val obj = params?.objectValue.orEmpty()
        val r = obj["r"]?.numberValue
        val g = obj["g"]?.numberValue
        val b = obj["b"]?.numberValue
        val bdInt = obj["bitDepth"]?.intValue
        if (r == null || g == null || b == null || bdInt == null) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "r, g, b (numbers) and bitDepth (int) are required")
        }
        InputValidator.validateColor(r, g, b)
        InputValidator.validateBitDepth(bdInt)
        val bitDepth = BitDepth.fromRawValue(bdInt) ?: throw PSDispatchError(PSErrorCode.INVALID_BIT_DEPTH)
        requireSourceActive()
        val size = obj["size"]?.numberValue
        if (size != null) {
            val rect = InputValidator.rectangleForCenteredPatch(size)
            delegate.displayPatch(
                PatchParams(
                    background = PSColor(0.0, 0.0, 0.0),
                    rectangles = listOf(PatchRectangle(PSColor(r, g, b), rect)),
                    bitDepth = bitDepth,
                ),
            )
        } else {
            delegate.displayColor(PSColor(r, g, b), bitDepth)
        }
        return jsonObjectOf()
    }

    private suspend fun handleDisplayPatch(params: JSONValue?): JSONValue {
        val obj = params?.objectValue.orEmpty()
        val bg = obj["background"]?.objectValue
        val rectValues = obj["rectangles"]?.arrayValue
        val bdInt = obj["bitDepth"]?.intValue
        val br = bg?.get("r")?.numberValue
        val bgG = bg?.get("g")?.numberValue
        val bb = bg?.get("b")?.numberValue
        if (br == null || bgG == null || bb == null || rectValues == null || bdInt == null) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "background, rectangles, and bitDepth are required")
        }
        InputValidator.validateColor(br, bgG, bb)
        InputValidator.validateBitDepth(bdInt)
        InputValidator.validateRectangleCount(rectValues.size)
        val bitDepth = BitDepth.fromRawValue(bdInt) ?: throw PSDispatchError(PSErrorCode.INVALID_BIT_DEPTH)
        val rectangles = rectValues.map { value ->
            val rect = value.objectValue
                ?: throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "each rectangle requires color, x, y, width, and height")
            val color = rect["color"]?.objectValue
            val r = color?.get("r")?.numberValue
            val g = color?.get("g")?.numberValue
            val b = color?.get("b")?.numberValue
            val x = rect["x"]?.numberValue
            val y = rect["y"]?.numberValue
            val width = rect["width"]?.numberValue
            val height = rect["height"]?.numberValue
            if (r == null || g == null || b == null || x == null || y == null || width == null || height == null) {
                throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "each rectangle requires color, x, y, width, and height")
            }
            InputValidator.validateColor(r, g, b)
            InputValidator.validateRectangle(x, y, width, height)
            PatchRectangle(PSColor(r, g, b), x, y, width, height)
        }
        requireSourceActive()
        delegate.displayPatch(PatchParams(PSColor(br, bgG, bb), rectangles, bitDepth))
        return jsonObjectOf()
    }

    private suspend fun handleClear(): JSONValue {
        requireSourceActive()
        delegate.clearDisplay()
        return jsonObjectOf()
    }

    private suspend fun handleList(params: JSONValue?): JSONValue {
        val obj = params?.objectValue.orEmpty()
        val patterns = delegate.listPatterns(
            category = obj["category"]?.stringValue,
            subcategory = obj["subcategory"]?.stringValue,
        )
        return jsonObjectOf("patterns" to JSONValue.ArrayValue(patterns.map { it.toJsonValue() }))
    }

    private suspend fun handleGet(params: JSONValue?): JSONValue {
        val id = params?.objectValue?.get("patternId")?.stringValue
            ?: throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "patternId (string) is required")
        InputValidator.validatePatternId(id)
        return delegate.getPattern(id).toJsonValue()
    }

    private suspend fun handleSetPeakWhite(params: JSONValue?): JSONValue {
        val obj = params?.objectValue.orEmpty()
        val displayId = obj["displayId"]?.stringValue
        if (displayId.isNullOrEmpty()) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "displayId (string) is required")
        }
        val peakWhite = obj["peakWhite"]?.numberValue
            ?: throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "peakWhite (number) is required")
        InputValidator.validatePeakWhite(peakWhite)
        return encodeToJSONValue(delegate.setPeakWhite(SetPeakWhiteParams(displayId, peakWhite)))
    }

    private suspend fun handleListColorManagementModes(params: JSONValue?): JSONValue {
        val displayId = params?.objectValue?.get("displayId")?.stringValue
        if (displayId.isNullOrEmpty()) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "displayId (string) is required")
        }
        return encodeToJSONValue(delegate.listColorManagementModes(displayId))
    }

    private suspend fun handleSetColorManagementMode(params: JSONValue?): JSONValue {
        val obj = params?.objectValue.orEmpty()
        val displayId = obj["displayId"]?.stringValue
        if (displayId.isNullOrEmpty()) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "displayId (string) is required")
        }
        val modeName = obj["mode"]?.stringValue
            ?: throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "mode (string) is required")
        val mode = ColorManagementMode.entries.firstOrNull { it.name == modeName }
            ?: throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "unknown color management mode: $modeName")
        return encodeToJSONValue(delegate.setColorManagementMode(SetColorManagementModeParams(displayId, mode)))
    }

    private suspend fun handleListOutputColorPresets(params: JSONValue?): JSONValue {
        val displayId = params?.objectValue?.get("displayId")?.stringValue
        if (displayId.isNullOrEmpty()) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "displayId (string) is required")
        }
        return encodeToJSONValue(delegate.listOutputColorPresets(displayId))
    }

    private suspend fun handleSetOutputColorPreset(params: JSONValue?): JSONValue {
        val obj = params?.objectValue.orEmpty()
        val displayId = obj["displayId"]?.stringValue
        if (displayId.isNullOrEmpty()) {
            throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "displayId (string) is required")
        }
        val presetId = obj["presetId"]?.stringValue
            ?: throw PSDispatchError(PSErrorCode.INVALID_PARAMS, "presetId (string) is required")
        return encodeToJSONValue(
            delegate.setOutputColorPreset(
                SetOutputColorPresetParams(displayId, OutputColorPresetId(presetId)),
            ),
        )
    }

    private fun PatternInfo.toJsonValue(): JSONValue = jsonObjectOf(
        "id" to id.jsonString(),
        "name" to name.jsonString(),
        "category" to category.jsonString(),
        "subcategory" to subcategory.jsonString(),
    )

    private inline fun <reified T> encodeToJSONValue(value: T): JSONValue =
        JSONValue.parse(JSONValue.json.encodeToString(value))

    private fun errorResponse(id: JSONRPCId, code: PSErrorCode, message: String? = null, data: JSONValue? = null): ByteArray =
        encode(JSONRPCErrorResponse(id, JSONRPCErrorPayload(code.rawValue, message ?: code.defaultMessage, data)).toJsonValue())

    private fun errorResponseOptional(id: JSONRPCId?, code: PSErrorCode, message: String? = null): ByteArray =
        id?.let { errorResponse(it, code, message) } ?: errorResponseNullId(code, message)

    private fun errorResponseNullId(code: PSErrorCode, message: String? = null): ByteArray =
        encode(
            jsonObjectOf(
                "jsonrpc" to "2.0".jsonString(),
                "id" to JSONValue.Null,
                "error" to JSONRPCErrorPayload(code.rawValue, message ?: code.defaultMessage).toJsonValue(),
            ),
        )

    private fun encode(value: JSONValue): ByteArray = JSONValue.stringify(value).encodeToByteArray()
}
