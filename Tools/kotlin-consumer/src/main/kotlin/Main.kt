import com.patternspace.sdk.client.PatternSpaceClient
import com.patternspace.sdk.client.PatternSpaceService
import com.patternspace.sdk.core.json.PSDispatchError
import com.patternspace.sdk.core.json.PSErrorCode
import com.patternspace.sdk.core.models.AppMetadata
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.CapabilitiesResult
import com.patternspace.sdk.core.models.CapabilityFeatures
import com.patternspace.sdk.core.models.ConnectionReadyParams
import com.patternspace.sdk.core.models.DeviceInfo
import com.patternspace.sdk.core.models.DeviceStatus
import com.patternspace.sdk.core.models.DisplayEntry
import com.patternspace.sdk.core.models.DisplayListResult
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchParams
import com.patternspace.sdk.core.models.PatternInfo
import com.patternspace.sdk.core.models.PatternSpaceProtocolMetadata
import com.patternspace.sdk.core.models.PlatformName
import com.patternspace.sdk.core.models.Resolution
import com.patternspace.sdk.core.models.SetPeakWhiteParams
import com.patternspace.sdk.server.OutputRequestContext
import com.patternspace.sdk.server.PatternSpaceServer
import com.patternspace.sdk.server.PatternSpaceServerDelegate
import com.patternspace.sdk.server.PatternSpaceServerListenerEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A host that prints what it is asked to show. */
private object Host : PatternSpaceServerDelegate {
    override val isSourceActive = true

    // The context identifies the connection that sent the request.
    override suspend fun displayPattern(id: String, context: OutputRequestContext) = println("pattern $id")
    override suspend fun displayColor(color: PSColor, bitDepth: BitDepth, context: OutputRequestContext) = println("color $color")
    override suspend fun displayPatch(params: PatchParams, context: OutputRequestContext) = println("patch $params")
    override suspend fun clearDisplay(context: OutputRequestContext) = println("clear")

    // A host that cannot blank says so, and leaves CapabilitiesResult.outputBlank out.
    override suspend fun blankOutput(context: OutputRequestContext) = throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)
    override suspend fun resumeOutput(context: OutputRequestContext) = throw PSDispatchError(PSErrorCode.METHOD_NOT_FOUND)

    override suspend fun listPatterns(category: String?, subcategory: String?) = emptyList<PatternInfo>()
    override suspend fun getPattern(id: String) = throw PSDispatchError(PSErrorCode.PATTERN_NOT_FOUND)
    override suspend fun deviceInfo() = DeviceInfo("Example", Resolution(1920, 1080), "RGB", 8, "SDR", 60, "full")
    override suspend fun deviceStatus() = DeviceStatus(sourceActive = true)
    override suspend fun capabilities() = CapabilitiesResult(
        protocolVersion = PatternSpaceProtocolMetadata.protocolVersion,
        app = AppMetadata("Example", "1.0", "1"),
        sdkVersion = PatternSpaceProtocolMetadata.sdkVersion,
        platform = PlatformName.ANDROID,
        authRequired = true,
        namespaces = PatternSpaceServer.routeManifest,
        features = CapabilityFeatures(
            events = true, displayInventory = true, peakWhiteControl = false, outputColorPresets = false,
            measurementRange = false, catalogPatterns = false, customICCBuilder = false, httpBridge = false,
        ),
    )

    override suspend fun listDisplays() = DisplayListResult(PlatformName.ANDROID, null, emptyList())
    override suspend fun setPeakWhite(params: SetPeakWhiteParams): DisplayEntry =
        throw PSDispatchError(PSErrorCode.DISPLAY_NOT_FOUND)
}

fun main() = runBlocking {
    val server = PatternSpaceServer(
        token = "example-token",
        platform = PlatformName.ANDROID,
        delegate = Host,
        connectionReady = { authenticated ->
            ConnectionReadyParams(
                protocolVersion = PatternSpaceProtocolMetadata.protocolVersion, name = "Example",
                resolution = Resolution(1920, 1080), colorFormat = "RGB", bitDepth = 8, hdrMode = "SDR",
                refreshRate = 60, outputRange = "full", sourceActive = true, authenticated = authenticated,
            )
        },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )
    val port = CompletableDeferred<Int>()
    server.onListenerEvent = { event ->
        when (event) {
            is PatternSpaceServerListenerEvent.Ready -> port.complete(event.port)
            is PatternSpaceServerListenerEvent.Failed -> port.completeExceptionally(event.error)
        }
    }
    server.start(port = 0) // Any free port. A real host uses the default.

    val client = PatternSpaceClient(PatternSpaceService("Example", "127.0.0.1", port.await()), token = "example-token")
    client.connect()
    withTimeout(10_000) {
        client.pattern.displayColor(PSColor(1.0, 0.0, 0.0), BitDepth.TEN)
        println("connected to ${client.capabilities.list().app.name}")
        client.pattern.clear()
    }
    client.disconnect()
    server.stop()
}
