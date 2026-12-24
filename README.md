# PatternSpaceSDK

Swift and Kotlin SDKs for [PatternSpace Link](Documentation/Protocol.md), the native JSON-RPC protocol of PatternSpace over WebSocket.

Use it to control PatternSpace from a calibration tool or an automation script, or to build a host that such tools can control. Both languages offer the same calls and speak the same protocol version, and are released together under one version number.

| Guide | Contents |
| --- | --- |
| [Swift](Documentation/Swift.md) | Discovery, client, server and errors in Swift |
| [Kotlin](Documentation/Kotlin.md) | Discovery, client, server and errors in Kotlin |
| [Protocol](Documentation/Protocol.md) | The wire format, for any language |
| [Calibration LUT upload](Documentation/LUTUpload.md) | Message order, chunks, hashes and failure reasons |
| [Signal transparency](Documentation/SignalTransparency.md) | Evidence about the output signal |

## Features

- Client with typed calls for patterns, device, displays, output, capabilities and calibration LUTs
- Server for embedding the protocol in your own app
- Live events, and reconnection after a failure
- Verified discovery of hosts on the local network
- Optional bearer-token authentication
- Validation and size limits for everything that comes from the network

## Swift and Kotlin

| | Swift | Kotlin |
| --- | --- | --- |
| Runs on | macOS 13+, iOS 16+, tvOS 16+ | Java 17+, Android |
| Language | Swift 5.9+ | Kotlin 2.0+ |
| Installed from | Swift Package Manager | GitHub Packages (Maven) |
| Dependencies | None | kotlinx-coroutines, kotlinx-serialization |
| Calls and events | `async` functions, `AsyncStream` | `suspend` functions, `Flow` |
| Models and JSON-RPC | `PatternSpaceSDKCore` | `com.caplaz.patternspace:sdk-core` |
| Client | `PatternSpaceSDKClient` | `com.caplaz.patternspace:sdk-client` |
| Server | `PatternSpaceSDKServer` | `com.caplaz.patternspace:sdk-server` |

Two things work differently, because the platforms do:

- **Discovery.** Swift browses and advertises with Bonjour by itself. Java has no such service, so a Kotlin app connects its own, on Android `NsdManager`. The SDK then checks the hosts it finds.
- **Failed calls.** Kotlin gives up on a call after 30 seconds and reports every lost connection as the same error. Swift has no time limit of its own and passes on the system's error.

## Installation

### Swift

Add the package in Xcode:

```text
https://github.com/caplaz/PatternSpaceSDK.git
```

Or add it to a Swift package:

```swift
// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "MyTool",
    platforms: [.macOS(.v13), .iOS(.v16), .tvOS(.v16)],
    dependencies: [
        .package(url: "https://github.com/caplaz/PatternSpaceSDK.git", from: "1.6.0")
    ],
    targets: [
        .executableTarget(
            name: "MyTool",
            dependencies: [
                .product(name: "PatternSpaceSDKClient", package: "PatternSpaceSDK")
            ]
        )
    ]
)
```

### Kotlin

The first stable Kotlin release will be `2.0.0`. The pre-release `2.0.0-alpha.1` is older than this page: it has no client and speaks protocol `1.1`.

GitHub asks for a token even to download a public package. Create a [classic personal access token](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-gradle-registry) with the `read:packages` scope and keep it in `~/.gradle/gradle.properties`, never in your project.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven {
            url = uri("https://maven.pkg.github.com/caplaz/PatternSpaceSDK")
            credentials {
                username = providers.gradleProperty("gpr.user").get()
                password = providers.gradleProperty("gpr.key").get()
            }
            content { includeGroup("com.caplaz.patternspace") }
        }
    }
}

// build.gradle.kts
dependencies {
    implementation("com.caplaz.patternspace:sdk-client:<version>")
    implementation("com.caplaz.patternspace:sdk-server:<version>")
}
```

`sdk-core` arrives with either of them. You can also build from source with `includeBuild("<checkout>/kotlin")`.

## Control a host

### Swift

```swift
import PatternSpaceSDKClient
import PatternSpaceSDKCore

let services = await PatternSpaceDiscovery().discover(timeout: 3)
guard let service = services.first else { fatalError("No PatternSpace host found") }

let client = PatternSpaceClient(service: service, token: "your-token")
client.connect()
try await client.pattern.displayColor(PSColor(r: 1, g: 0, b: 0), bitDepth: .ten, size: 10)
try await client.pattern.clear()
client.disconnect()
```

### Kotlin

```kotlin
import com.patternspace.sdk.client.PatternSpaceClient
import com.patternspace.sdk.client.PatternSpaceService
import com.patternspace.sdk.core.models.BitDepth
import com.patternspace.sdk.core.models.PSColor

suspend fun showRed() {
    val service = PatternSpaceService("Studio", host = "192.0.2.10", port = 7878)
    val client = PatternSpaceClient(service, token = "your-token")
    client.connect()
    client.pattern.displayColor(PSColor(1.0, 0.0, 0.0), BitDepth.TEN, size = 10.0)
    client.pattern.clear()
    client.disconnect()
}
```

Continue with the client section of the [Swift](Documentation/Swift.md#client) or [Kotlin](Documentation/Kotlin.md#client) guide.

## Be a host

Implement `PatternSpaceServerDelegate`, which receives requests that were already validated, and give it to a `PatternSpaceServer`. The server section of the [Swift](Documentation/Swift.md#server) and [Kotlin](Documentation/Kotlin.md#server) guides has a complete host.

The server serves one client at a time. A new authenticated client replaces the current one.

## Authentication

When a server is configured with a token, clients must send:

```http
Authorization: Bearer <token>
```

The server answers an unauthorized upgrade with HTTP `401 Unauthorized` and a malformed one with `400 Bad Request`, before it accepts the WebSocket. The comparison takes constant time. Use a random token for each device and keep it in the platform's credential store: Keychain on Apple platforms, or storage encrypted with an Android Keystore key.

A server without a token (`nil` or `null`) accepts every client. Use that only on a trusted network or in tests.

## Protocol

The SDK uses JSON-RPC 2.0 envelopes over WebSocket at:

```text
ws://<host>:7878/patternspace
```

`/patternspace` is the canonical path. The server also accepts upgrades on any
path (for example `/`), because some clients cannot attach one, such as Apple's
`NWProtocolWebSocket` with a Bonjour endpoint. Authentication is
enforced by the bearer token, not the path.

Supported method namespaces:

Patch color methods:

- `pattern.displayColor`
- `pattern.displayPatch`
- `pattern.clear`

Existing pattern list methods:

- `pattern.list`
- `pattern.display`
- `pattern.get`

Capabilities methods:

- `capabilities.list`

Device methods:

- `device.info`
- `device.status`

Display methods:

- `display.list`
- `display.setPeakWhite`
- `display.listOutputColorPresets`
- `display.getOutputColorPreset`
- `display.setOutputColorPreset`
- `display.setMeasurementRange`

Output methods (check `capabilities.list` → `outputBlank` first):

- `output.blank`
- `output.resume`

Calibration LUT methods (check `capabilities.list` → `features.calibrationLUTUpload` first):

- `calibration.beginLUTUpload`
- `calibration.uploadLUTChunk`
- `calibration.commitLUTUpload`
- `calibration.clearLUT`

Notifications:

- `connectionReady`
- `pattern.changed`
- `device.statusChanged`
- `display.changed`

See the [protocol reference](Documentation/Protocol.md) for the wire-format overview.

The `sourceActive` field is a race-condition guard. In normal PatternSpace operation, changing away from the JSON source stops the server and closes the socket rather than keeping a client connected with `sourceActive: false`.

## Unscaled output codes

By default a host scales patch values to the range of its output. To have `value × (2^bitDepth − 1)` used as the output code instead, ask per patch.

Swift:

```swift
try await client.pattern.displayColor(white, bitDepth: .ten, rangeScaling: .unscaled)
```

Kotlin:

```kotlin
client.pattern.displayColor(white, BitDepth.TEN, rangeScaling = RangeScaling.UNSCALED)
```

On the wire this is `"rangeScaling": "none"`. The client sends it only to a host that advertises `features.rangeScalingControl`, and checks that the reply confirms it. The protocol reference has the [exact rules](Documentation/Protocol.md#values-bit-depth-and-range-scaling).

## Calibration LUT upload

A host that advertises `features.calibrationLUTUpload` accepts a cube of 17, 33 or 65 samples per edge. The client validates, encodes, hashes, splits and paces the upload.

Swift:

```swift
let status = try await client.calibration.uploadLUT(
    size: 17,
    rgb: samples,          // 3 · size³ values in .cube order
    name: "calibration.cube",
    apply: true
)
```

Kotlin:

```kotlin
val status = client.calibration.uploadLUT(
    size = 17,
    rgb = samples,         // 3 · size³ values in .cube order
    name = "calibration.cube",
    apply = true,
)
```

See [Calibration LUT upload](Documentation/LUTUpload.md) if you implement the protocol yourself, or if your WebSocket library splits large messages.

## Signal transparency

A host can report evidence about its output signal, and show a patch only while its state still matches that evidence. Check `features.signalSnapshot` and `features.signalProbe`, then use `client.device.signalSnapshot()` and `client.pattern.displayProbe(…)`. Share only the `evidence` part. See [Signal transparency](Documentation/SignalTransparency.md).

## Platform names

`capabilities.list` and `display.list` report the host's platform: `macOS`, `iOS`, `tvOS` or `Android`. From SDK 2.0.0, `PlatformName` accepts names it does not know. Before that, a Swift client on SDK 1.2.0 or earlier cannot read the answer of a tvOS host, and one on any 1.x cannot read that of an Android host.

## Development

```bash
swift test                       # Swift, in swift/
(cd kotlin && ./gradlew build)   # Kotlin, in kotlin/; needs JDK 21
Tools/interop.sh                 # each client against the other language's server
```

Every Swift test has a Kotlin test of the same name, except the [listed exceptions](Tools/test-parity-exceptions.txt). See [CONTRIBUTING.md](CONTRIBUTING.md).

## Versioning

PatternSpaceSDK follows semantic versioning, with one version for both languages. Source-breaking changes to the public API are reserved for major releases. See [CHANGELOG.md](CHANGELOG.md) for migration notes.

## License

PatternSpaceSDK is available under the Apache License 2.0. See [LICENSE](LICENSE).
