# Swift guide

For macOS, iOS and tvOS. The [Kotlin guide](Kotlin.md) has the same sections. See the [README](../README.md#installation) for installation.

## Find hosts

For a live device picker, consume snapshots while the picker is visible. Cancel the task when it closes.

```swift
import PatternSpaceSDKClient
import PatternSpaceSDKCore

for try await devices in PatternSpaceDiscovery().verifiedServices() {
    for device in devices {
        print(device.name, device.hostname, device.ipAddress, device.port,
              device.health.platform, device.health.authRequired)
    }
}
```

Give the selected device's `service` to `PatternSpaceClient`. Ask for a code if `health.authRequired` is true.

The stream leaves out servers in the current process, asks each host again 15 seconds after each pass, and throws `PatternSpaceDiscoveryError.localNetworkDenied` when access is denied. An answer confirms that the host speaks the protocol. It does not make the device trustworthy.

Hosts older than SDK 1.6 do not appear here. Find them with `discover(timeout:)`, or connect to an address:

```swift
import Network
import PatternSpaceSDKClient

let studio = PatternSpaceService(name: "Studio", endpoint: .hostPort(host: "192.0.2.10", port: 7878), port: 7878)
```

## Client

```swift
import PatternSpaceSDKClient
import PatternSpaceSDKCore

let services = await PatternSpaceDiscovery().discover(timeout: 3)
guard let service = services.first else {
    fatalError("No PatternSpace device found")
}

let client = PatternSpaceClient(service: service, token: "your-token")
client.connect()

Task {
    for await event in client.events {
        print("PatternSpace event:", event)
    }
}

try await client.pattern.displayColor(PSColor(r: 1, g: 0, b: 0), bitDepth: .ten, size: 10)
let capabilities = try await client.capabilities.list()
print(capabilities.namespaces)

try await client.pattern.displayPatch(
    background: PSColor(r: 0, g: 0, b: 0),
    rectangles: [
        PatchRectangle(color: PSColor(r: 1, g: 1, b: 1), x: 0.25, y: 0.25, width: 0.5, height: 0.5)
    ],
    bitDepth: .ten
)
let displays = try await client.display.list()
if let selected = displays.displays.first(where: \.selected) {
    _ = try await client.display.setPeakWhite(displayId: selected.id, peakWhite: 3.0)
    let presets = try await client.display.listOutputColorPresets(displayId: selected.id)
    if let hdr = presets.presets.first(where: { $0.id == .hdrBT2020PQ }) {
        let config = try await client.display.getOutputColorPreset(displayId: selected.id, presetId: hdr.id)
        if config.preset.supported {
            _ = try await client.display.setOutputColorPreset(displayId: selected.id, presetId: hdr.id)
        }
    }
    _ = try await client.display.setMeasurementRange(
        displayId: selected.id,
        measurementRange: .legal
    )
}
if capabilities.outputBlank == true {
    let blanked = try await client.output.blank()
    print("Blanked:", blanked.blanked as Any, "revision", blanked.revision)
    _ = try await client.output.resume()
}
try await client.pattern.clear()
client.disconnect()
```

### When a call fails

| Error | Meaning |
| --- | --- |
| `PSDispatchError` | The host refused. `code`, `message` and `reason` say why |
| `PatternSpaceClientError.disconnected` | There is no connection, or it closed while the call waited |
| `PatternSpaceClientError.connectionRefused(httpStatus:)` | The host refused the connection; `401` means a missing or wrong code. The client tries again until `disconnect()` |
| `PatternSpaceClientError.timedOut` | No answer within 30 seconds, so nobody knows whether the host did it. The client then opens a new connection |
| `PatternSpaceClientError.featureUnavailable` | The host does not support the call; nothing was shown |
| `PatternSpaceClientError.invalidArgument` | The argument does not fit the protocol; nothing was sent |
| `PatternSpaceClientError.invalidResponse` | The host's answer does not fit the protocol |
| Another error | The system's reason for a lost connection |

The client connects again by itself, after 1 second and up to 30 seconds between attempts. It never repeats a call. `client.events` reports each failure as `.connectionFailed`.

## Server

```swift
import PatternSpaceSDKCore
import PatternSpaceSDKServer

final class Delegate: PatternSpaceServerDelegate {
    // Output writes carry the server-minted identity of the sending client.
    // Compare `context.clientID` with the client reported by
    // `onClientConnected` before mutating output.
    func displayPattern(id: String, context: OutputRequestContext) async throws {
        print("Display pattern", id, "from", context.clientID)
    }

    func displayColor(_ color: PSColor, bitDepth: BitDepth,
                      context: OutputRequestContext) async throws {
        print("Display color", color, bitDepth)
    }

    func displayPatch(_ params: PatchParams, context: OutputRequestContext) async throws {
        print("Display patch", params)
    }

    func clearDisplay(context: OutputRequestContext) async throws {
        print("Clear pattern")
    }

    // Hosts without blank support must throw methodNotFound here and leave
    // `CapabilitiesResult.outputBlank` nil.
    func blankOutput(context: OutputRequestContext) async throws -> OutputStatus {
        throw PSDispatchError(.methodNotFound)
    }

    func resumeOutput(context: OutputRequestContext) async throws -> OutputStatus {
        throw PSDispatchError(.methodNotFound)
    }

    func listPatterns(category: String?, subcategory: String?) async throws -> [PatternInfo] {
        []
    }

    func getPattern(id: String) async throws -> PatternInfo {
        throw PSDispatchError(.patternNotFound)
    }

    func deviceInfo() async throws -> DeviceInfo {
        DeviceInfo(
            name: "PatternSpace",
            resolution: Resolution(width: 3840, height: 2160),
            colorFormat: "RGB",
            bitDepth: 10,
            hdrMode: "SDR",
            refreshRate: 60,
            outputRange: "full"
        )
    }

    func deviceStatus() async throws -> DeviceStatus {
        DeviceStatus(
            currentPatternId: nil,
            sourceActive: true,
            selectedSource: "json",
            selectedDisplayId: "main",
            displayProfileResolved: true,
            authRequired: true,
            connectedClientCount: 1,
            appVersion: "1.3.0",
            buildNumber: "1",
            sdkVersion: PatternSpaceProtocolMetadata.sdkVersion,
            protocolVersion: PatternSpaceProtocolMetadata.protocolVersion
        )
    }

    func capabilities() async throws -> CapabilitiesResult {
        CapabilitiesResult(
            protocolVersion: PatternSpaceProtocolMetadata.protocolVersion,
            app: AppMetadata(name: "PatternSpace", version: "1.3.0", build: "1"),
            sdkVersion: PatternSpaceProtocolMetadata.sdkVersion,
            platform: .macOS,
            authRequired: true,
            namespaces: JSONRPCDispatcher.routeManifest,
            features: CapabilityFeatures(
                events: true,
                displayInventory: true,
                peakWhiteControl: true,
                outputColorPresets: true,
                measurementRange: true,
                catalogPatterns: true,
                customICCBuilder: false,
                httpBridge: false
            )
        )
    }

    func listDisplays() async throws -> DisplayListResult {
        DisplayListResult(
            platform: .macOS,
            selectedDisplayId: "main",
            displays: [
                DisplayEntry(
                    id: "main",
                    name: "Main Display",
                    selected: true,
                    connection: .builtIn,
                    resolution: Resolution(width: 3840, height: 2160),
                    refreshRate: 60,
                    colorSpaceName: "Display P3",
                    cgColorSpaceName: "kCGColorSpaceDisplayP3",
                    maximumPotentialEDR: 4.0,
                    maximumCurrentEDR: 2.0,
                    peakWhite: 2.0,
                    effectivePeakWhite: 2.0,
                    peakWhiteRange: PeakWhiteRange(maximum: 4.0),
                    supportsPeakWhiteControl: false,
                    displayProfileResolved: true,
                outputColorPresetId: .deviceNative,
                selectedMeasurementRange: .full,
                supportedOutputColorPresetIds: [.deviceNative, .sdrReferenceSRGB, .hdrP3D65PQ, .extLinearSRGBHDR],
                    outputColorPresetImplementationStatus: "native"
                )
            ]
        )
    }

    func setPeakWhite(_ params: SetPeakWhiteParams) async throws -> DisplayEntry {
        guard params.displayId == "main" else {
            throw PSDispatchError(.displayNotFound, data: .object(["displayId": .string(params.displayId)]))
        }
        guard params.peakWhite >= PeakWhiteRange.absoluteMinimum, params.peakWhite <= 4.0 else {
            throw PSDispatchError(
                .peakWhiteOutOfRange,
                data: .object([
                    "displayId": .string(params.displayId),
                    "peakWhite": .double(params.peakWhite),
                    "minimum": .double(PeakWhiteRange.absoluteMinimum),
                    "maximum": .double(4.0)
                ])
            )
        }
        return DisplayEntry(
            id: "main",
            name: "Main Display",
            selected: true,
            connection: .builtIn,
            resolution: Resolution(width: 3840, height: 2160),
            refreshRate: 60,
            colorSpaceName: "Display P3",
            cgColorSpaceName: "kCGColorSpaceDisplayP3",
            maximumPotentialEDR: 4.0,
            maximumCurrentEDR: 2.0,
            peakWhite: params.peakWhite,
            effectivePeakWhite: min(params.peakWhite, 2.0),
            peakWhiteRange: PeakWhiteRange(maximum: 4.0),
            supportsPeakWhiteControl: false,
            displayProfileResolved: true,
            outputColorPresetId: .deviceNative,
            supportedOutputColorPresetIds: [.deviceNative, .sdrReferenceSRGB, .hdrP3D65PQ, .extLinearSRGBHDR],
            outputColorPresetImplementationStatus: "native"
        )
    }

    func listOutputColorPresets(displayId: String) async throws -> OutputColorPresetList {
        guard displayId == "main" else {
            throw PSDispatchError(.displayNotFound, data: .object(["displayId": .string(displayId)]))
        }
        return OutputColorPresetList(
            displayId: displayId,
            selectedPresetId: .deviceNative,
            scope: .host,
            catalogRevision: "2026-06-17.1",
            presets: [
                OutputColorPresetSummary(
                    id: .deviceNative,
                    label: "Device Native",
                    group: "device",
                    family: .device,
                    supported: true,
                    requiresPro: false,
                    implementationStatus: .native
                ),
                OutputColorPresetSummary(
                    id: .extLinearSRGBHDR,
                    label: "Extended Linear sRGB HDR",
                    group: "linearHDR",
                    family: .linearHDR,
                    supported: true,
                    requiresPro: true,
                    implementationStatus: .native
                )
            ]
        )
    }

    func getOutputColorPreset(_ params: GetOutputColorPresetParams) async throws -> GetOutputColorPresetResult {
        guard params.displayId == "main" else {
            throw PSDispatchError(.displayNotFound, data: .object(["displayId": .string(params.displayId)]))
        }
        return GetOutputColorPresetResult(
            displayId: params.displayId,
            catalogRevision: "2026-06-17.1",
            preset: OutputColorPresetConfig(
                id: params.presetId,
                label: "Device Native",
                group: "device",
                family: .device,
                gamut: .displayNative,
                whitePoint: .displayNative,
                transfer: .displayNative,
                dynamicRange: .sdr,
                toneMapping: .none,
                inputEncoding: .displayCode,
                implementationStatus: .native,
                supported: true,
                requiresPro: false
            )
        )
    }

    var isSourceActive: Bool { true }
}

let delegate = Delegate()
let server = PatternSpaceServer(
    token: "your-token",
    delegate: delegate,
    connectionReady: { authenticated in
        ConnectionReadyParams(
            protocolVersion: PatternSpaceProtocolMetadata.protocolVersion,
            name: "PatternSpace",
            resolution: Resolution(width: 3840, height: 2160),
            colorFormat: "RGB",
            bitDepth: 10,
            hdrMode: "SDR",
            refreshRate: 60,
            outputRange: "full",
            currentPatternId: nil,
            sourceActive: true,
            authenticated: authenticated,
        )
    }
)

server.onClientConnected = { clientID in
    Task { @MainActor in print("Client connected", clientID) }
}
server.onClientDisconnected = { clientID, reason in
    Task { @MainActor in print("Client disconnected", clientID, reason) }
}
server.onListenerEvent = { event in
    Task { @MainActor in print("Listener", event) }
}

try server.start(port: 7878, deviceName: "PatternSpace")
```

### Clients

The server serves one client. When a new one is accepted, the current one is dropped before `connectionReady` is sent to the new one.

Every authenticated client causes exactly one `onClientConnected` and one `onClientDisconnected`. When it is replaced, the old client's `.evicted` comes before the new client's `onClientConnected`. `stop()` reports `.serverStopped`.

The callbacks run one at a time on an internal queue, possibly on the thread that calls `stop()`. Keep them short, hop to your own actor or queue, and never call `DispatchQueue.main.sync` from one.

### Start and stop

`start()` throws only for invalid parameters. The port is bound afterwards: `onListenerEvent` reports `.ready`, or `.failed(NWError)` when the port cannot be bound. A port that a server has just released is tried again for about two seconds, so you can stop and start at once. No listener event comes after `stop()` has begun.

`start()` also advertises the server with Bonjour under `deviceName`.
