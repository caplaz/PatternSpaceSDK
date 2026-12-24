package com.patternspace.sdk.server

import com.patternspace.sdk.core.json.JSONValue
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.json.jsonDouble
import com.patternspace.sdk.core.json.jsonObjectOf
import com.patternspace.sdk.core.json.jsonString
import com.patternspace.sdk.core.models.*
import com.patternspace.sdk.server.dispatch.JSONRPCDispatcher
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

val testContext = OutputRequestContext(UUID.randomUUID())

fun request(method: String, params: String? = "{}", id: String = "\"1\""): ByteArray {
    val field = params?.let { ""","params":$it""" }.orEmpty()
    return """{"jsonrpc":"2.0","id":$id,"method":"$method"$field}""".encodeToByteArray()
}

/** Sends one request straight to a dispatcher and returns the whole answer. */
internal fun dispatch(
    host: PatternSpaceServerDelegate,
    method: String,
    params: String? = "{}",
    context: OutputRequestContext = testContext,
): JSONValue = dispatch(host, request(method, params), context)

internal fun dispatch(host: PatternSpaceServerDelegate, message: ByteArray, context: OutputRequestContext = testContext): JSONValue =
    JSONValue.parse(runBlocking { JSONRPCDispatcher(host).dispatch(message, context) })

operator fun JSONValue?.get(member: String): JSONValue? = this?.objectValue?.get(member)
val JSONValue.errorCode: Int? get() = this["error"]["code"]?.intValue
val JSONValue.errorReason: String? get() = this["error"]["data"]["reason"]?.stringValue

fun readyParams(authenticated: Boolean) = ConnectionReadyParams(
    protocolVersion = PatternSpaceProtocolMetadata.protocolVersion, name = "Test PatternSpace",
    resolution = Resolution(1920, 1080), colorFormat = "RGB", bitDepth = 10, hdrMode = "SDR", refreshRate = 60,
    outputRange = "full", sourceActive = true, authenticated = authenticated,
)

/** A host that supports everything and records what it was asked. */
open class MockDelegate : PatternSpaceServerDelegate {
    override var isSourceActive = true
    override var supportsSignalSnapshot = false
    override var supportsSignalProbe = false
    override var supportsRangeScalingControl = false

    private val contexts = CopyOnWriteArrayList<Pair<String, OutputRequestContext>>()

    /** The contexts one method received, in the order of the calls. */
    fun contexts(method: String): List<OutputRequestContext> = contexts.filter { it.first == method }.map { it.second }
    private fun record(method: String, context: OutputRequestContext) { contexts += method to context }

    @Volatile var displayedPatternId: String? = null
    @Volatile var displayedColor: PSColor? = null
    @Volatile var displayedColorScaling: RangeScaling? = null
    @Volatile var displayedPatch: PatchParams? = null

    override suspend fun displayPattern(id: String, context: OutputRequestContext) {
        record("pattern", context)
        displayedPatternId = id
    }

    override suspend fun displayColor(color: PSColor, bitDepth: BitDepth, context: OutputRequestContext) {
        record("color", context)
        displayedColor = color
    }

    override suspend fun displayColor(color: PSColor, bitDepth: BitDepth, rangeScaling: RangeScaling?, context: OutputRequestContext) {
        displayedColorScaling = rangeScaling
        displayColor(color, bitDepth, context)
    }

    override suspend fun displayPatch(params: PatchParams, context: OutputRequestContext) {
        record("patch", context)
        displayedPatch = params
    }

    override suspend fun clearDisplay(context: OutputRequestContext) = record("clear", context)

    var outputStatus = OutputStatus(
        owner = PSOutputOwner.JSON_CLIENT, ownerConnected = true, blankRequester = PSOutputOwner.JSON_CLIENT,
        blanked = PSOutputBlankReason.REMOTE, blankPending = false,
        epoch = "6F9619FF-8B86-D011-B42D-00C04FC964FF", revision = 5u,
    )
    var outputError: PSDispatchError? = null

    override suspend fun blankOutput(context: OutputRequestContext): OutputStatus {
        record("blank", context)
        outputError?.let { throw it }
        return outputStatus
    }

    override suspend fun resumeOutput(context: OutputRequestContext): OutputStatus {
        record("resume", context)
        outputError?.let { throw it }
        return outputStatus
    }

    override suspend fun listPatterns(category: String?, subcategory: String?) =
        listOf(PatternInfo("Color-One-Red", "Red", "Color", "Solid"))

    override suspend fun getPattern(id: String): PatternInfo {
        if (id == "unknown") throw PSDispatchError(PSErrorCode.PATTERN_NOT_FOUND)
        return PatternInfo(id, "Red", "Color", "Solid")
    }

    override suspend fun deviceInfo() = DeviceInfo("Test", Resolution(3840, 2160), "RGB", 10, "SDR", 60, "full")
    override suspend fun deviceStatus() = DeviceStatus(sourceActive = isSourceActive)

    // Signal evidence

    var signalReadContext: OutputRequestContext? = null
    var signalProbeContext: OutputRequestContext? = null
    var signalProbeParams: SignalProbeParams? = null
    var signalError: PSDispatchError? = null
    var signalSnapshotResponse = snapshot("epoch")

    override suspend fun signalSnapshot(context: OutputRequestContext): SignalSnapshotResponse {
        signalReadContext = context
        signalError?.let { throw it }
        return signalSnapshotResponse
    }

    override suspend fun displayProbe(params: SignalProbeParams, context: OutputRequestContext) {
        signalError?.let { throw it }
        signalProbeParams = params
        signalProbeContext = context
    }

    // Calibration LUT

    val beginLUTUploadCalls = CopyOnWriteArrayList<BeginLUTUploadParams>()
    val uploadLUTChunkCalls = CopyOnWriteArrayList<UploadLUTChunkParams>()
    val commitLUTUploadCalls = CopyOnWriteArrayList<CommitLUTUploadParams>()
    var calibrationLUTStatus = CalibrationLUTStatus(state = "active", name = "a.cube", checksum = "ab")
    val lutCachedHashes = mutableSetOf<String>()
    private val lutUpload = ByteArrayOutputStream()

    /** What the host received for the open upload. */
    val lutUploadBytes: ByteArray get() = lutUpload.toByteArray()

    /** In the order they arrived. */
    val lutChunkIndexes = CopyOnWriteArrayList<Int>()

    override suspend fun beginLUTUpload(params: BeginLUTUploadParams, context: OutputRequestContext): BeginLUTUploadResult {
        record("begin", context)
        beginLUTUploadCalls += params
        if (params.sha256 in lutCachedHashes) return BeginLUTUploadResult(cached = true)
        lutUpload.reset()
        lutChunkIndexes.clear()
        return BeginLUTUploadResult(
            cached = false, uploadId = "upload-1",
            chunkCount = CalibrationLUTLimits.chunkCount(params.size), chunkBytes = CalibrationLUTLimits.CHUNK_BYTES,
        )
    }

    override suspend fun uploadLUTChunk(params: UploadLUTChunkParams, context: OutputRequestContext): UploadLUTChunkResult {
        record("chunk", context)
        uploadLUTChunkCalls += params
        lutUpload.write(Base64.getDecoder().decode(params.data))
        lutChunkIndexes += params.index
        return UploadLUTChunkResult(lutUpload.size())
    }

    override suspend fun commitLUTUpload(params: CommitLUTUploadParams, context: OutputRequestContext): CalibrationLUTStatusResult {
        record("commit", context)
        commitLUTUploadCalls += params
        return CalibrationLUTStatusResult(calibrationLUTStatus)
    }

    override suspend fun clearLUT(context: OutputRequestContext): CalibrationLUTStatusResult {
        record("clearLUT", context)
        return CalibrationLUTStatusResult(calibrationLUTStatus)
    }

    // Displays

    val display = DisplayEntry(
        id = "69734272", name = "Studio Display", selected = true, connection = DisplayConnectionKind.WIRED,
        resolution = Resolution(5120, 2880), refreshRate = 60, colorSpaceName = "Display P3",
        cgColorSpaceName = "kCGColorSpaceDisplayP3", maximumPotentialEDR = 4.0, maximumCurrentEDR = 2.0,
        peakWhite = 4.0, effectivePeakWhite = 2.0, peakWhiteRange = PeakWhiteRange(maximum = 4.0),
        supportsPeakWhiteControl = true,
    )
    val setPeakWhiteCalls = CopyOnWriteArrayList<SetPeakWhiteParams>()
    val getOutputColorPresetCalls = CopyOnWriteArrayList<GetOutputColorPresetParams>()
    val setOutputColorPresetCalls = CopyOnWriteArrayList<SetOutputColorPresetParams>()
    val setMeasurementRangeCalls = CopyOnWriteArrayList<SetMeasurementRangeParams>()
    val unknownOutputPresetIds = mutableSetOf<OutputColorPresetId>()
    var outputPresetConfig = presetConfig(supported = true, OutputColorPresetImplementationStatus("native"))
    var capabilitiesResult = CapabilitiesResult(
        protocolVersion = PatternSpaceProtocolMetadata.protocolVersion,
        app = AppMetadata("PatternSpace", "1.1.0", "123"),
        sdkVersion = PatternSpaceProtocolMetadata.sdkVersion,
        platform = PlatformName.MAC_OS,
        authRequired = true,
        namespaces = mapOf("capabilities" to listOf("list")),
        features = features(),
    )

    override suspend fun capabilities() = capabilitiesResult
    override suspend fun listDisplays() = DisplayListResult(PlatformName.MAC_OS, display.id, listOf(display))

    override suspend fun setPeakWhite(params: SetPeakWhiteParams): DisplayEntry {
        setPeakWhiteCalls += params
        if (params.displayId != display.id) throw PSDispatchError(PSErrorCode.DISPLAY_NOT_FOUND)
        val range = display.peakWhiteRange
        if (params.peakWhite !in range.minimum..range.maximum) {
            throw PSDispatchError(
                PSErrorCode.PEAK_WHITE_OUT_OF_RANGE,
                data = jsonObjectOf(
                    "displayId" to params.displayId.jsonString(), "peakWhite" to params.peakWhite.jsonDouble(),
                    "minimum" to range.minimum.jsonDouble(), "maximum" to range.maximum.jsonDouble(),
                ),
            )
        }
        return display.copy(peakWhite = params.peakWhite, effectivePeakWhite = minOf(params.peakWhite, display.maximumCurrentEDR))
    }

    override suspend fun listOutputColorPresets(displayId: String) = OutputColorPresetList(
        displayId, OutputColorPresetId.hdrBT2020PQ, ColorManagementScope.host, "test-catalog",
        listOf(
            OutputColorPresetSummary(
                OutputColorPresetId.hdrBT2020PQ, "BT.2020 PQ", "hdr", outputPresetConfig.family, supported = true,
                requiresPro = true, implementationStatus = outputPresetConfig.implementationStatus,
            ),
        ),
    )

    override suspend fun getOutputColorPreset(params: GetOutputColorPresetParams): GetOutputColorPresetResult {
        getOutputColorPresetCalls += params
        // The interface's default answer is the refusal of an unknown preset.
        if (params.presetId in unknownOutputPresetIds) return super.getOutputColorPreset(params)
        return GetOutputColorPresetResult(params.displayId, "test-catalog", outputPresetConfig)
    }

    override suspend fun setOutputColorPreset(params: SetOutputColorPresetParams): SetOutputColorPresetResult {
        setOutputColorPresetCalls += params
        return SetOutputColorPresetResult(ColorManagementScope.host, params.presetId, display.id, display)
    }

    override suspend fun setMeasurementRange(params: SetMeasurementRangeParams): SetMeasurementRangeResult {
        setMeasurementRangeCalls += params
        return SetMeasurementRangeResult(ColorManagementScope.host, params.measurementRange, display.id, display)
    }
}

/** A host that implements only what the interface requires, and cannot blank. */
class MinimalDelegate : PatternSpaceServerDelegate {
    override val isSourceActive = true
    override suspend fun displayPattern(id: String, context: OutputRequestContext) = Unit
    override suspend fun displayColor(color: PSColor, bitDepth: BitDepth, context: OutputRequestContext) = Unit
    override suspend fun displayPatch(params: PatchParams, context: OutputRequestContext) = Unit
    override suspend fun clearDisplay(context: OutputRequestContext) = Unit
    override suspend fun blankOutput(context: OutputRequestContext) = throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)
    override suspend fun resumeOutput(context: OutputRequestContext) = throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)
    override suspend fun listPatterns(category: String?, subcategory: String?) = emptyList<PatternInfo>()
    override suspend fun getPattern(id: String) = throw PSDispatchError(PSErrorCode.PATTERN_NOT_FOUND)
    override suspend fun deviceInfo() = DeviceInfo("Old", Resolution(1, 1), "RGB", 8, "SDR", 60, "full")
    override suspend fun deviceStatus() = DeviceStatus(sourceActive = true)
    override suspend fun capabilities() = throw PSDispatchError(PSErrorCode.INTERNAL_ERROR)
    override suspend fun listDisplays() = DisplayListResult(PlatformName.MAC_OS, null, emptyList())
    override suspend fun setPeakWhite(params: SetPeakWhiteParams) = throw PSDispatchError(PSErrorCode.DISPLAY_NOT_FOUND)
}

fun features() = CapabilityFeatures(
    events = true, displayInventory = true, peakWhiteControl = true, outputColorPresets = true, measurementRange = false,
    catalogPatterns = true, customICCBuilder = false, httpBridge = false,
)

fun snapshot(epoch: String) = SignalSnapshotResponse(
    SignalSnapshotEvidence(
        identity = SignalSnapshotIdentity(diagnosticsEpoch = epoch, revision = 1u),
        capture = SignalCaptureInterval(1.0, 2.0), freshness = SignalToken.current,
    ),
)

fun presetConfig(supported: Boolean, status: OutputColorPresetImplementationStatus, unsupportedReason: String? = null) =
    OutputColorPresetConfig(
        id = OutputColorPresetId.hdrBT2020PQ, label = "BT.2020 PQ", group = "hdr",
        family = OutputColorPresetFamily("hdrReference"), gamut = OutputColorPresetGamut("bt2020"),
        whitePoint = OutputColorPresetWhitePoint("d65"), transfer = OutputColorPresetTransfer("pqSt2084"),
        dynamicRange = OutputColorPresetDynamicRange("hdr"), toneMapping = OutputColorPresetToneMapping("none"),
        inputEncoding = OutputColorPresetInputEncoding("pqSt2084"), implementationStatus = status,
        supported = supported, requiresPro = true, unsupportedReason = unsupportedReason,
    )
