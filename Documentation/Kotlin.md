# Kotlin guide

For Android and the JVM. The [Swift guide](Swift.md) has the same sections. See the [README](../README.md#installation) for installation.

The modules contain Java 17 bytecode and use no Android classes. An Android app needs the `INTERNET` permission.

## Find hosts

Java has no DNS-SD service, so your app provides the browser. On Android, implement `ServiceBrowser` with `NsdManager`: browse for `_patternspace._tcp`, resolve each service and emit the full set each time it changes. For a live device picker, collect the hosts while the picker is visible.

```kotlin
import com.patternspace.sdk.client.discovery.PatternSpaceDiscovery
import com.patternspace.sdk.client.discovery.ServiceBrowser

suspend fun printHosts(browser: ServiceBrowser) {
    PatternSpaceDiscovery(browser).verifiedServices().collect { devices ->
        for (device in devices) {
            println("${device.name} ${device.hostname} ${device.ipAddress} ${device.port} " +
                "${device.health.platform} ${device.health.authRequired}")
        }
    }
}
```

Give the selected device's `service` to `PatternSpaceClient`. Ask for a code if `health.authRequired` is true.

The flow leaves out servers in the current process, asks each host again 15 seconds after each pass, and fails with the `PatternSpaceDiscoveryError` that your browser throws, such as `LocalNetworkDenied`. An answer confirms that the host speaks the protocol. It does not make the device trustworthy.

Hosts older than SDK 1.6 do not appear here. Find them with `discover(timeoutMillis)`, or connect to an address:

```kotlin
import com.patternspace.sdk.client.PatternSpaceService

val studio = PatternSpaceService("Studio", host = "192.0.2.10", port = 7878)
```

## Client

```kotlin
import com.patternspace.sdk.client.PatternSpaceClient
import com.patternspace.sdk.client.PatternSpaceService
import com.patternspace.sdk.core.events.PatternSpaceEvent
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.OutputColorPresetId
import com.patternspace.sdk.core.models.OutputColorPresetMeasurementRange
import com.patternspace.sdk.core.models.PSColor
import com.patternspace.sdk.core.models.PatchRectangle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

suspend fun control(service: PatternSpaceService) = coroutineScope {
    val client = PatternSpaceClient(service, token = "your-token")
    client.connect()

    launch {
        client.events.collect { event ->
            when (event) {
                is PatternSpaceEvent.ConnectionFailed -> println("Connecting again: ${event.error.message}")
                else -> println("PatternSpace event: $event")
            }
        }
    }

    client.pattern.displayColor(PSColor(1.0, 0.0, 0.0), BitDepth.TEN, size = 10.0)
    val capabilities = client.capabilities.list()
    println(capabilities.namespaces)

    client.pattern.displayPatch(
        background = PSColor(0.0, 0.0, 0.0),
        rectangles = listOf(PatchRectangle(PSColor(1.0, 1.0, 1.0), x = 0.25, y = 0.25, width = 0.5, height = 0.5)),
        bitDepth = BitDepth.TEN,
    )
    client.display.list().displays.firstOrNull { it.selected }?.let { selected ->
        client.display.setPeakWhite(selected.id, peakWhite = 3.0)
        val presets = client.display.listOutputColorPresets(selected.id).presets
        if (presets.any { it.id == OutputColorPresetId.hdrBT2020PQ }) {
            val config = client.display.getOutputColorPreset(selected.id, OutputColorPresetId.hdrBT2020PQ)
            if (config.preset.supported) client.display.setOutputColorPreset(selected.id, OutputColorPresetId.hdrBT2020PQ)
        }
        client.display.setMeasurementRange(selected.id, OutputColorPresetMeasurementRange.legal)
    }
    if (capabilities.outputBlank == true) {
        val blanked = client.output.blank()
        println("Blanked: ${blanked.blanked} revision ${blanked.revision}")
        client.output.resume()
    }
    client.pattern.clear()
    client.disconnect() // Also ends the events.
}
```

### When a call fails

| Error | Meaning |
| --- | --- |
| `PSDispatchError` | The host refused. `code`, `message` and `reason` say why |
| `PatternSpaceClientError.Disconnected` | There is no connection, or it ended for any reason while the call waited |
| `PatternSpaceClientError.ConnectionRefused` | The host refused the connection. `httpStatus` 401 means a wrong or missing token |
| `PatternSpaceClientError.TimedOut` | No answer within 30 seconds. The client then opens a new connection |
| `PatternSpaceClientError.FeatureUnavailable` | The host does not support the call; nothing was shown |
| `PatternSpaceClientError.InvalidArgument` | The argument does not fit the protocol; nothing was sent |
| `PatternSpaceClientError.InvalidResponse` | The host's answer does not fit the protocol |

The client connects again by itself, after 1 second and up to 30 seconds between attempts. It never repeats a call. `client.events` reports each failure as `ConnectionFailed`, with the system's reason in `error`.

## Server

[Main.kt](../Tools/kotlin-consumer/src/main/kotlin/Main.kt) contains this host as a complete program, with a client that connects to it.

```kotlin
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

/** A host that prints what it is asked to show. */
object Host : PatternSpaceServerDelegate {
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

fun startServer(): PatternSpaceServer {
    val server = PatternSpaceServer(
        token = "your-token",
        platform = PlatformName.ANDROID,
        delegate = Host,
        connectionReady = { authenticated ->
            ConnectionReadyParams(
                protocolVersion = PatternSpaceProtocolMetadata.protocolVersion, name = "Example",
                resolution = Resolution(1920, 1080), colorFormat = "RGB", bitDepth = 8, hdrMode = "SDR",
                refreshRate = 60, outputRange = "full", sourceActive = true, authenticated = authenticated,
            )
        },
    )
    server.onListenerEvent = { event ->
        when (event) {
            is PatternSpaceServerListenerEvent.Ready -> println("listening on ${event.port}")
            is PatternSpaceServerListenerEvent.Failed -> println("not listening: ${event.error.message}")
        }
    }
    server.start()
    return server
}
```

### Clients

The server serves one client. When a new one is accepted, the current one is dropped before `connectionReady` is sent to the new one.

Every authenticated client causes exactly one `onClientConnected` and one `onClientDisconnected`. When it is replaced, the old client's `EVICTED` comes before the new client's `onClientConnected`. `stop()` reports `SERVER_STOPPED`.

The callbacks run one at a time, possibly on the thread that calls `stop()`. Keep them short, and never wait in one for the thread that may call `stop()`, such as the main thread.

### Start and stop

`start()` returns before the port is bound: `onListenerEvent` reports `Ready`, or `Failed` when the port cannot be bound. A port that a server has just released is tried again for about two seconds, so you can stop and start at once. No listener event comes after `stop()` has begun.

`start()` does not advertise the server. On Android, register it once it is `Ready`:

```kotlin
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.patternspace.sdk.server.PatternSpaceServer

fun advertise(server: PatternSpaceServer, nsd: NsdManager, listener: NsdManager.RegistrationListener) {
    val service = NsdServiceInfo().apply {
        serviceName = "Example"
        serviceType = PatternSpaceServer.SERVICE_TYPE
        port = server.boundPort
        server.serviceAttributes.forEach { (key, value) -> setAttribute(key, value) }
    }
    nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, listener)
}
```
