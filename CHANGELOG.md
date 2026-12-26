# Changelog

All notable changes to PatternSpaceSDK will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project follows semantic versioning.

## [Unreleased]

## [2.1.0] - 2026-12-26

The protocol stays at `1.4`.

### Added
- `PatternSpaceClientError.connectionRefused(httpStatus:)` in Swift, as in Kotlin. Status `401` means a missing or wrong pairing code. Before, the Swift client only reported a bad response from the server.
- `PatternSpaceClientError.timedOut(_:)` in Swift, as in Kotlin, with the method that got no answer.

An exhaustive `switch` over `PatternSpaceClientError` needs the two new cases.

### Fixed
- The Swift client gives up on a call after 30 seconds without an answer and opens a new connection, as the Kotlin client does. Before, the call waited for as long as the connection stayed open.
- The Swift client reports an answer with neither a result nor a valid error as `invalidResponse`. Before, the call never ended.
- The Swift server hands requests to its delegate in the order the client sent them. Before, patches sent quickly could be shown in another order, and the wrong one could stay on the screen. The Kotlin server already did this.

## [2.0.0] - 2026-12-24

The first version for Swift and Kotlin together. The protocol stays at `1.4`.

### Breaking (Swift)
- `PlatformName` is a struct instead of an enum, so that a host on a new platform no longer breaks decoding. `.macOS`, `.iOS` and `.tvOS` still work, and the JSON is unchanged. A `switch` over it now needs a `default`, and `PlatformName(rawValue:)` no longer returns an optional.

### Added
- `PlatformName.android`.
- Kotlin SDK in `kotlin/`, for JVM and Android: `sdk-core`, `sdk-server` and `sdk-client`, published to GitHub Packages as `com.caplaz.patternspace`. It covers protocol `1.4` like the Swift SDK. See the [Kotlin guide](Documentation/Kotlin.md).
- Tests that hold the languages together: shared message fixtures, a check that every Swift test exists in Kotlin, and `Tools/interop.sh`, which runs each client against the other language's server.

### Changed
- The README covers both languages. The longer Swift examples moved to the [Swift guide](Documentation/Swift.md), which has a Kotlin counterpart.
- The Swift code moved to `swift/`. `Package.swift` stays at the root, and products and modules keep their names.

### Fixed
- The Swift server no longer stops listening when another device on the network has the same Bonjour name. It listens again as "Name (2)" and reports `.ready` again.
- The Swift client always closes its connection. Before, a client that disconnected in the moment the host accepted it could stay connected until the app quit. `disconnect()` now takes half a second to reach a host that has not sent anything yet.

### Kotlin changes since `2.0.0-alpha.1`
- The alpha had no client, spoke protocol `1.1` and did not reassemble fragmented messages. All three are fixed.
- The server API changed to match Swift: `platform` is a required argument, output calls receive an `OutputRequestContext`, and `start` returns before the port is open. Use `onListenerEvent` to learn the result.

## [1.6.0] - 2026-12-16

### Added
- Live verified Bonjour discovery with hostname, connected IP address, resolved port, platform and pairing requirement. Process identity excludes local listeners and deduplicates interfaces.
- Read-only HTTP health endpoint on the existing listener. Probes leave active controllers connected. The WebSocket protocol remains at 1.4.

## [1.5.1] - 2026-12-15

### Fixed
- The server reassembles fragmented WebSocket text messages before JSON-RPC dispatch. This supports clients such as ColourSpace that split a LUT request at 32 KiB. Ping and pong can interleave with fragments. Each complete request counts once toward the rate limit.
- The HTTP upgrade header limit now excludes WebSocket data received in the same read.

### Changed
- The server enforces the 65,536-byte limit across the entire message and closes the connection on invalid framing, unsupported binary input or invalid UTF-8. See [protocol limits](Documentation/Protocol.md#limits) for close codes.
- `PatternSpaceProtocolMetadata.sdkVersion` is now `1.5.1`. The fix requires a host update. Protocol 1.4 and the [45,000-byte LUT chunk size](Documentation/LUTUpload.md) are unchanged.

## [1.5.0] - 2026-12-12

### Added
- Optional `rangeScaling` on `pattern.displayColor`, `pattern.displayPatch` and `pattern.displayProbe`: `output` (default) scales values to the output's range, `none` hands `value × (2^bitDepth − 1)` to the output as the code. It applies to that request only, and the result confirms it. The Swift client exposes it as `RangeScaling` (`.output`, `.unscaled`) and `PatchParams.rangeScaling`.
- The `calibration` namespace uploads a calibration LUT: `calibration.beginLUTUpload`, `calibration.uploadLUTChunk`, `calibration.commitLUTUpload` and `calibration.clearLUT`. A LUT is a cube of 17, 33 or 65 samples per edge, transferred as little-endian Float32 RGB in `.cube` order (`12 · size³` bytes), hashed with SHA-256 and sent in 45,000-byte base64 chunks. The host addresses payloads by hash and answers `cached: true` when it already holds one.
- `CalibrationNamespace.uploadLUT(size:rgb:name:apply:requestInterval:progress:)` in the Swift client validates the samples, encodes and hashes the payload, paces the chunks, honours the host's cache and stops at the first error.
- `CalibrationNamespace.isUploadSupported()` reports whether the host accepts LUT uploads. Feature checks read `capabilities.list` once per connection: concurrent checks share one request, and a reconnect reads the capabilities again because the next host may be a different version.
- Optional `CapabilityFeatures.rangeScalingControl` and `CapabilityFeatures.calibrationLUTUpload` flags. Both are absent from hosts that speak protocol `1.3` or earlier, so a client reads "absent" as "unsupported".
- `PSDispatchError.reason` exposes the `data.reason` a host sent (`badSize`, `badHash`, `badChunk`, `outOfOrder`, `badRangeScaling`, `rangeScalingUnsupported`), and `PSDispatchError.data` keeps the host's structured error details.
- Optional `panelChange` object on `device.status` and `DeviceSnapshot` reports the panel transition that paused live output (`from`, `to`). Both fields are open strings: hosts report their own panel vocabulary and clients must accept values they do not know.

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `1.5.0`; the JSON protocol is now `1.4`.
- The package now targets macOS 13+, iOS 16+ and tvOS 16+. The upload helper paces its requests with `Duration` and `Task.sleep(for:)`, which need macOS 13. Clients on macOS 12, iOS 15 or tvOS 15 cannot adopt 1.5.0.
- `PatternSpaceServerDelegate` gains four optional LUT methods — `beginLUTUpload`, `uploadLUTChunk`, `commitLUTUpload` and `clearLUT` — whose defaults throw `methodNotFound`, plus `supportsRangeScalingControl` (default `false`) and `displayColor(_:bitDepth:rangeScaling:context:)`. An existing delegate compiles unchanged. While `supportsRangeScalingControl` is `false` the dispatcher rejects `rangeScaling: "none"` and withholds the capability flag. A host that returns `true` must apply `PatchParams.rangeScaling` in `displayPatch` and `displayProbe` and implement the new `displayColor`. It also sets `rangeScalingControl: true` in the features its `capabilities()` returns, or clients will not send `none`.
- `PatternSpaceClientError` gains `featureUnavailable(String)`, `invalidArgument(String)` and `invalidResponse(String)`. The client refuses a chunk it knows the host cannot accept — an empty chunk, one that does not hold whole RGB samples, one larger than 45,000 bytes, or a negative index — before sending it, and reports a host answer the protocol does not allow as an invalid response.
- The client checks the samples it is given before it sends anything: a wrong sample count, a NaN and a value outside `0...1` are refused before the first request.
- The Swift client sends `/` unescaped. Escaped as `\/`, a LUT chunk whose base64 is mostly slashes exceeds the server's frame limit; raw-protocol clients should send it unescaped too.
- `InputValidator.lutChunk` rejects a sample that is NaN, infinite or outside `0...1` with `badChunk`, so no such value reaches a host.
- The host rejects a commit field that is present but malformed (a string where a number belongs, a string where a boolean belongs) with `invalidParams`. A field that is absent or explicitly null is still read as absent.

### Documentation
- `Documentation/LUTUpload.md` is the integrator's guide: message order, chunking, hashing, pacing, failure reasons, what the client refuses to send, and a worked 17³ example with real bytes.
- `Documentation/Protocol.md` documents range scaling and exact code values, the four `calibration.*` methods, the two feature flags, `panelChange` and the `data.reason` vocabulary.
- `Documentation/Protocol.md` describes PatternSpace 2.6.0 host behaviour: measurement range per platform, DeckLink SDI output, and the `-32009` reasons. No code or protocol version change.
- The README lists macOS 13+ under Requirements, shows `from: "1.5.0"` in the installation example, and describes the new namespaces.

## [1.4.0] - 2026-12-07

### Added
- `CalibrationLUTStatus` reports the host's calibration LUT in `device.status` and in the `device.statusChanged` payload: `state` (`off`, `active`, `blocked`), the LUT's `name`, its SHA-256 `checksum`, a `blockedReason` when the LUT cannot be applied, and the SDI `sdiOutput` confirmation (`pending`, `confirmed`, `notConfirmed`, `blanked`). Every string is an open vocabulary: clients must accept unknown values. The object is optional — a host that does not report a LUT omits it, and a status without the key still decodes with `calibrationLUT == nil`.

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `1.4.0`; JSON protocol remains `1.3`.

### Documentation
- `Documentation/Protocol.md` documents the `calibrationLUT` status object and its fields, and the README shows `from: "1.4.0"` in the installation example.

## [1.3.0] - 2026-11-29

### Added
- tvOS platform support: the package now builds for tvOS 15 and later, and `PatternSpaceSDKCore` can run on an Apple TV.

### Changed
- `PlatformName.tvOS` was added. `PlatformName` is a strict `Codable` enum, so a PatternSpace Remote build on SDK 1.2.0 or earlier cannot decode a `"tvOS"` host from `displays.list`. Upgrade clients to 1.3.0 before releasing the tvOS app.
- `PatternSpaceProtocolMetadata.sdkVersion` is now `1.3.0`; JSON protocol remains `1.3`.

### Documentation
- The README lists tvOS 15+ under Requirements, shows `from: "1.3.0"` and `.tvOS(.v15)` in the installation example, and describes the tvOS receiver's role and the `"tvOS"` platform value.
- `Documentation/Protocol.md` documents `platform` as `macOS`, `iOS`, or `tvOS`, states that older clients fail to decode a tvOS host's response, and shows `sdkVersion` `1.3.0` in the `capabilities.list` example.

## [1.2.0] - 2026-11-26

### Added
- `PatternSpaceServer.onListenerEvent` reports `.ready` once the listener is bound and `.failed(NWError)` when it cannot bind or stops unexpectedly. `start()` returning only means the bind was scheduled.

### Fixed
- Stopping a server and immediately starting another on the same port no longer fails silently. `NWListener.cancel()` releases the port asynchronously, so the new bind used to fail with `EADDRINUSE` and leave nothing listening. The server now retries an `EADDRINUSE` bind for about two seconds before reporting `.failed`.
- `stop()` during a pending bind retry cancels it; no listener event is delivered once `stop()` has begun.
- A rejected WebSocket upgrade now reaches the client: a missing or wrong token gets `401 Unauthorized` and a malformed request gets `400 Bad Request`. The server used to cancel the socket straight after queueing the response, so clients saw the connection close with no HTTP status. Close frames (1000, 1002, 1009) are now also written before the socket closes.

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `1.2.0`; JSON protocol remains `1.3`.

### Documentation
- `Documentation/Protocol.md` and the README describe the `400 Bad Request` response for malformed upgrades and the guarantee that rejection responses are written before the connection closes. The `capabilities.list` example shows `sdkVersion` `1.2.0`.

## [1.1.0] - 2026-10-09

### Added
- Optional `device.signalSnapshot` read route and `DeviceNamespace.signalSnapshot()` returning schema-1 immutable evidence separately from connection-bound probe authorization. The delegate receives the authenticated `OutputRequestContext`; reads remain available while the JSON source is inactive.
- Optional `pattern.displayProbe` route and `PatternNamespace.displayProbe(_:)` carrying the existing patch shape plus a bounded opaque `expectedContextGuard`. The SDK reuses ordinary patch validation and forwards guard/context to the host for atomic authorization and admission. It never falls back to `displayPatch`.
- Typed source samples, scalar stage observations, separate accepted/published identities, draw/mapping/presentation identities, capture intervals, explicit unknown/omission reasons, and forward-compatible open tokens. Evidence excludes guard and packed frame buffers. Encoded responses are bounded to 256 KiB; each stage retains at most 64 samples with explicit omitted counts. Oversized optional details are marked omitted; oversized identity fails safely.
- Default unsupported delegate hooks and `supportsSignalSnapshot` / `supportsSignalProbe` opt-ins preserve 1.0.0 conformers. Optional `CapabilityFeatures.signalSnapshot` / `signalProbe` have trailing initializer defaults and decode absent from older hosts.

### Changed
- `capabilities.list` filters only unsupported new routes/flags, preserving all existing namespace entries. Unsupported new methods return method-not-found.
- `PatternSpaceProtocolMetadata.sdkVersion` is now `1.1.0`; JSON protocol remains `1.3`. Existing routes, device bit-depth meaning, ACK behavior and global session timeout behavior remain unchanged.

### Fixed
- Both client transports now accept the full 256 KiB SDK response bound, so valid signal snapshots larger than 64 KiB work on native Network.framework endpoints as well as URLSession endpoints. Server incoming request limits remain unchanged.
- Invalid mandatory capture timestamps fail validation rather than being replaced with zero. Unsupported evidence schema versions fail typed validation before evidence or probe authorization is decoded.

### Host integration
- Guards belong to the authenticated connection and stable expected target/configuration/ownership context, independent of snapshot revisions and new patches. Historical responses must have no authorization; stable Refresh must not rotate a current guard. Stale context uses `displayError`, a different connection uses `notAuthorized`, inactive source uses `sourceNotActive`, malformed guard uses `invalidParams`.
- Share only evidence and apply host export redaction to identifiers/optional descriptions. The SDK does not inspect OS profiles, calculate SDI packing, attest physical transport, or supply a per-request timeout.

## [1.0.0] - 2026-10-03

### Added
- `output.blank` and `output.resume` server routes under a new `output` namespace (listed in `JSONRPCDispatcher.routeManifest` and therefore in `capabilities.list`), with required delegate hooks `blankOutput(context:)` and `resumeOutput(context:)`. Both return the resulting `OutputStatus`; both require an authenticated connection and an active JSON source (`sourceNotActive` otherwise), exactly like the `pattern.*` write methods.
- `OutputStatus` schema with `owner`, `ownerConnected`, `blankRequester`, `blanked`, `blankPending`, `failure`, `idleBlankSeconds`, `epoch`, and `revision`, plus the enums `PSOutputOwner`, `PSOutputBlankReason`, and `PSOutputFailure`. Absent optional fields are encoded as explicit JSON `null`; decoders accept either a missing key or `null`.
- Optional `output: OutputStatus?` on `DeviceStatus` (`device.status`), `DeviceSnapshot` (`device.statusChanged`), and `ConnectionReadyParams` (`connectionReady`). It decodes as `nil` from hosts that do not report it.
- `CapabilitiesResult.outputBlank: Bool?` so clients can detect blank support before calling `output.*`; `nil` from older hosts.
- `PSErrorCode.outputNotConfirmed` (`-32013`) for a blank that failed or an output whose state is unknown.
- `OutputRequestContext` carrying the server-minted `clientID` of the authenticated connection that sent an output-write request. It is captured at dispatch and never read from JSON params.
- `PatternSpaceServer.onClientConnected: (UUID) -> Void`, delivered once per authenticated client when it becomes the active client, with the same identity carried by its `OutputRequestContext`.
- `ClientDisconnectReason` (`closed`, `evicted`, `serverStopped`).
- Client `client.output.blank()` and `client.output.resume()` via the new `OutputNamespace`.

### Changed
- **BREAKING:** The six output-write delegate methods are now required context-bearing methods with no default implementations and no context-free overloads: `displayPattern(id:context:)`, `displayColor(_:bitDepth:context:)`, `displayPatch(_:context:)`, `clearDisplay(context:)`, `blankOutput(context:)`, and `resumeOutput(context:)`. Hosts must compare the context with their current connection before mutating output so requests from an evicted or closed client cannot change output. Hosts without blank support must throw `PSDispatchError(.methodNotFound)` from `blankOutput`/`resumeOutput` and omit `CapabilitiesResult.outputBlank`.
- **BREAKING:** `JSONRPCDispatcher.dispatch(_:)` is now `dispatch(_:context:)`; output writes forward the context to the delegate and read handlers ignore it.
- **BREAKING:** `PatternSpaceServer.onClientDisconnected` is now `(UUID, ClientDisconnectReason) -> Void` and is delivered exactly once for every client previously reported to `onClientConnected`, regardless of how many clients remain. On replacement the evicted client's `.evicted` callback is delivered before the replacement's `onClientConnected`; `stop()` reports `.serverStopped` for every client not yet reported. Rejected (unauthenticated) sockets never produce either callback, and connections accepted after `stop()` are fenced out.
- Lifecycle callbacks are serialized on an internal queue in lifecycle order. Callbacks triggered by `stop()` run synchronously on the thread calling `stop()` after any in-progress callback finishes. Keep callbacks short and non-blocking (hop to your own actor or queue) and never call `DispatchQueue.main.sync` from one, or a `stop()` on the main thread will deadlock.
- `output.blank` and `output.resume` accept absent params, `{}`, or `[]`; non-empty params, `null`, and scalar params return `invalidParams`.
- The client transport now fences message delivery by connection: connection replacement, identity validation, disconnect reporting, and message delivery share one serialization boundary, so no event from an old socket can be yielded after the new connection's `connectionReady`. This applies to both the URLSession and Network.framework transports.
- `PatternSpaceProtocolMetadata.sdkVersion` is now `1.0.0`; PatternSpace JSON protocol remains `1.3` (the `output` namespace is additive and discoverable through `capabilities.list` and `outputBlank`).

### Fixed
- Pending JSON-RPC calls now fail asynchronously when the connection drops, including when the `PatternSpaceClient` has already been released, instead of leaving awaiting callers suspended.
- Native WebSocket close frames and send errors now end the socket and trigger auto-reconnect, rather than leaving the client attached to a dead connection.

### Migration
- Add a `context: OutputRequestContext` parameter to `displayPattern`, `displayColor`, `displayPatch`, and `clearDisplay`, and implement `blankOutput(context:)` and `resumeOutput(context:)` (throw `methodNotFound` if unsupported).
- Replace `onClientDisconnected = { ... }` closures with the `(UUID, ClientDisconnectReason)` signature and track the active client with `onClientConnected`.
- Pass a context to direct `JSONRPCDispatcher.dispatch` callers (for example in tests): `dispatch(data, context: OutputRequestContext(clientID: UUID()))`.

## [0.7.6] - 2026-09-10

### Fixed
- Made the WebSocket client integration test compatible with the Swift Testing version used by GitHub Actions. `TaskGroup.next()` is mutating and cannot be passed through that runner's `#require` macro; the test now unwraps its result with ordinary `guard` handling.

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.7.6`; PatternSpace JSON protocol remains `1.3`.

## [0.7.5] - 2026-09-10

### Fixed
- Explicit host/IP connections now use `URLSessionWebSocketTask` rather than `NWProtocolWebSocket`. On macOS 26, the latter could abort during the WebSocket upgrade against the PatternSpace server even while the server was listening and standards-compliant WebSocket clients connected successfully. Bonjour-discovered services retain the native Network.framework transport, which continues to resolve and connect correctly.
- Explicit `PatternSpaceClient.disconnect()` now fails pending JSON-RPC requests, rather than leaving an awaiting caller suspended after the transport has been closed.

### Changed
- Added a client/server integration test that exercises an authenticated `device.status` request over a real loopback WebSocket connection.
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.7.5`; PatternSpace JSON protocol remains `1.3`.

## [0.7.4] - 2026-06-23

### Fixed
- `WebSocketFrameCodec.decode` now decodes the second and later frames on a connection. It indexed with absolute `Data` offsets while comparing against `Data.count`, and returned `consumed` as an absolute index rather than a byte count. Because `Data` keeps a non-zero `startIndex` after `removeFirst(_:)`, every frame after the first decoded as perpetually `.incomplete`, so a client sending more than one request on a single connection would hang waiting for a response that was never dispatched. Decoding is now fully relative to `startIndex` and `consumed` is a true byte count. Single-request connections were unaffected (their buffers always started at index 0), which is why this only surfaced with multi-request sessions.

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.7.4`; PatternSpace JSON protocol remains `1.3`.

## [0.7.3] - 2026-06-23

### Fixed
- `PatternSpaceClient` now emits `.connectionFailed` for clean server-side closes (WebSocket close frame, nil error), not only for transport errors. Previously a clean close was silent — the event stream yielded nothing, leaving UI consumers (e.g. the iOS Remote tab) stuck showing "Connected" while the client was silently retrying. With this fix any unintentional disconnect, clean or error, surfaces as `.connectionFailed` so consumers can transition to a failure state immediately. Auto-reconnect still fires; if the server comes back the next `connectionReady` notification returns the consumer to connected.
- `PatternSpaceClientError` now conforms to `LocalizedError`, providing a readable `errorDescription` ("The server closed the connection") instead of the default Swift error description.

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.7.3`; PatternSpace JSON protocol remains `1.3`.

## [0.7.2] - 2026-06-23

### Fixed
- `PatternSpaceServer` now fires `onClientDisconnected` when the last active (upgraded) client disconnects. Previously the server silently removed the client from its tracking dict with no notification to the host, leaving the host app stuck in a "connected" state until a new client connected or the server restarted. The callback is suppressed when `stop()` drives the close (server shutdown already sets status to idle) and when a client is evicted by a new one (the new client is already active).

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.7.2`; PatternSpace JSON protocol remains `1.3`.

## [0.7.1] - 2026-06-23

### Fixed
- `PatternSpaceServer` now responds to WebSocket upgrade requests. Each incoming connection was released as soon as it was accepted — before its HTTP upgrade was processed — so the handshake never completed and clients timed out with no response. Connections are now retained until they upgrade or close.
- WebSocket upgrades are accepted on any resource path. `NWProtocolWebSocket` clients connecting through a hostPort or Bonjour service endpoint upgrade against `/` (such endpoints cannot carry a path), which the server previously rejected with `400 Bad Request`. The canonical path remains `/patternspace`, and the bearer token — not the path — stays the authentication boundary.

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.7.1`; PatternSpace JSON protocol remains `1.3`.

## [0.7.0] - 2026-06-19

### Added
- `display.setMeasurementRange` server route, delegate hook, client method, params, and result schemas
- Additive `selectedMeasurementRange` fields on `DisplayEntry` and `DeviceStatus`

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.7.0`; PatternSpace JSON protocol is now `1.3`

### Removed
- Per-preset `measurementRange` from `OutputColorPresetConfig`; measurement range is host-global runtime state

## [0.6.0] - 2026-06-17

### Added
- Preset ID constants for three Linear HDR presets: `extLinearSRGBHDR`, `linearHDRP3D65`, `linearHDRBT2020`
- `OutputColorPresetFamily.linearHDR` convenience constant for clients reading Linear HDR preset metadata

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.6.0`; PatternSpace JSON protocol remains `1.2`
- Protocol documentation and README examples now describe Linear HDR presets and Peak White gating semantics

## [0.5.1] - 2026-06-17

### Added
- Convenience preset ID constants for `sdrReferenceP3D65Gamma22` and `sdrReferenceP3D65Gamma26`
- Open-string convenience constants for `OutputColorPresetTransfer.proPhotoROMM` and `OutputColorPresetInputEncoding.proPhotoROMM`

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.5.1`; PatternSpace JSON protocol remains `1.2`

## [0.5.0] - 2026-06-17

### Added
- `display.getOutputColorPreset` server route, client namespace method, delegate hook, params, and result schemas
- `OutputColorPresetSummary` for lightweight discovery and `OutputColorPresetConfig` for full self-describing preset configuration
- `catalogRevision` on both list and get preset responses, defined as an opaque host-catalog cache token
- Open-string preset metadata wrappers for family, gamut, white point, transfer, input encoding, dynamic range, tone mapping, measurement range, and implementation status

### Changed
- PatternSpace JSON protocol version is now `1.2`
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.5.0`
- `display.listOutputColorPresets` now returns lightweight summaries only; clients should call `display.getOutputColorPreset` when they need full color-science configuration
- Hosts must return full config for known presets even when the current display does not support them; unknown IDs remain `outputColorPresetUnsupported`

### Removed
- Legacy closed color-management mode API: `ColorManagementMode`, mode list/set schemas, delegate hooks, client methods, dispatcher routes, capability flag, and `colorManagementModeUnsupported`
- Legacy color-management fields from `DeviceStatus` and `DisplayEntry`; use output preset fields instead

### Migration
- Replace `display.listColorManagementModes` and `display.setColorManagementMode` with the output preset catalog flow: list summaries, fetch config for a selected ID, then set the preset
- Treat preset IDs and metadata values as open strings; SDK constants are conveniences, not a closed catalog
- Cache full configs by `(presetId, catalogRevision)` when useful
- Continue using `notAuthorized` (`-32009`) for Pro entitlement failures

## [0.4.1] - 2026-06-15

### Added
- Flexible output color preset schemas: `OutputColorPresetID`, `OutputColorPreset`, `OutputColorPresetList`, `SetOutputColorPresetParams`, and `SetOutputColorPresetResult`
- Additive `DisplayEntry` fields for `outputColorPresetId`, `supportedOutputColorPresetIds`, and `outputColorPresetImplementationStatus`
- Additive `DeviceStatus` fields for selected output preset and HDR diagnostics: EDR headroom, reference white, and clip-onset values
- `display.listOutputColorPresets` and `display.setOutputColorPreset` server routes and client display namespace methods
- `CapabilityFeatures.outputColorPresets`
- `PSErrorCode.outputColorPresetUnsupported`

### Changed
- `PatternSpaceProtocolMetadata.sdkVersion` is now `0.4.1`
- `PatternSpaceServerDelegate` has default unsupported implementations for output preset routes, so existing hosts can adopt `0.4.1` without immediately implementing the new API

### Notes
- Preset IDs are open strings; clients should discover presets from the server instead of hardcoding a closed enum
- Unknown preset IDs reach `outputColorPresetUnsupported` instead of failing JSON parameter decoding
- Pro entitlement failures should continue to use `notAuthorized` (`-32009`)
- Legacy color-management fields remain optional and can be `null`/omitted when an HDR output preset has no `ColorManagementMode` equivalent

## [0.4.0] - 2026-06-15

### Added
- `PatternSpaceProtocolMetadata` with protocol version `1.1` and SDK version `0.4.0`
- `capabilities.list` route and `PatternSpaceClient.capabilities.list()` for protocol, app, SDK, namespace, feature, platform, and auth discovery
- Bonjour TXT metadata for `protocolVersion` and `authRequired`
- Richer optional `DeviceStatus` metadata: selected source/display, color-management state, profile resolution, auth mode, client count, app version/build, SDK version, and protocol version
- Color-management schemas: `ColorManagementMode`, `ColorManagementModeEntry`, `ColorManagementModeList`, `SetColorManagementModeParams`, and `SetColorManagementModeResult`
- Additive `DisplayEntry` color-management fields, with forward-compatible decoding for unknown keys and absent mode arrays
- `display.listColorManagementModes` and `display.setColorManagementMode` server routes and client display namespace methods
- `PSErrorCode.colorManagementModeUnsupported` and `.displaySelectionMismatch`
- Route-manifest coverage to keep `capabilities.list` namespaces aligned with dispatcher routes

### Changed
- PatternSpace JSON protocol version is now `1.1`
- `PatternSpaceServerDelegate` adds `capabilities()`, `listColorManagementModes(displayId:)`, and `setColorManagementMode(_:)` host hooks — **source-breaking** for server delegate conformers

### Notes
- `capabilities.list`, `display.listColorManagementModes`, and `display.setColorManagementMode` do not require the JSON source to be active after a WebSocket connection is established
- Unknown color-management mode strings return JSON-RPC `invalidParams`; known but unsupported modes return `colorManagementModeUnsupported`
- Display color-management writes are host-scoped in this release, so hosts should return the selected display that actually changed

## [0.3.0] - 2026-06-03

### Added
- `display.list` — returns display inventory and selected display metadata
- `display.setPeakWhite` — sets Peak White for one display (authenticated, Pro-gated)
- `display.changed` — notification broadcast on display inventory, selection, or Peak White changes
- `DisplayEntry`, `DisplayListResult`, `PeakWhiteRange`, `SetPeakWhiteParams` Codable models in `PatternSpaceSDKCore`
- `PSErrorCode.displayNotFound`, `.peakWhiteOutOfRange`, `.notAuthorized` typed error codes
- `PatternSpaceClient.display` namespace with `list()` and `setPeakWhite(displayId:peakWhite:)`
- `PatternSpaceEvent.displayChanged(DisplayListResult)` — **source-breaking** for exhaustive switches; minor version bump signals this
- `PatternSpaceServerDelegate.listDisplays()` and `setPeakWhite(_:)` host hooks — **source-breaking** for server delegate conformers
- Protocol documentation and README examples for the `display.*` methods

### Notes
- `display.list` and `display.setPeakWhite` do not require the JSON source to be active
- `peakWhite` and `effectivePeakWhite` can differ when the stored value exceeds current display capability (non-destructive clamping)
- `display.setPeakWhite` returns the updated `DisplayEntry` directly, not a wrapper object

## [0.2.1] - 2026-05-19

### Breaking changes

- `DeviceStatus`, `DeviceSnapshot`, and `ConnectionReadyParams` no longer include `connectedClients`. `PatternSpaceServer` enforces single-client behavior unconditionally, so the count carried no useful information for callers.
- Changed `PatternSpaceServer.init(token:delegate:connectionReady:)` so the `connectionReady` closure receives only `authenticated`; the previous `(Bool, Int) -> ConnectionReadyParams` closure is now `(Bool) -> ConnectionReadyParams`.

### Behavioral changes

- New WebSocket connections unconditionally drop any existing client before sending `connectionReady`.
- `sourceActive` in `DeviceStatus`, `DeviceSnapshot`, and `ConnectionReadyParams` is documented as a race-condition guard. In normal operation, source deactivation closes the socket.

### No changes

- JSON-RPC framing, auth handshake, method catalog, error codes, and protocol version remain unchanged.
- `PatternSpaceSDKClient` API is unchanged.

## [0.2.0] - 2026-05-18

### Changed

- Replaced `pattern.displayRectangle` with `pattern.displayPatch`.
- Replaced pixel rectangle coordinates with normalized display-space coordinates.
- Added multi-rectangle patch support with one shared background color.
- Added optional CalMAN-style area percentage `size` to `pattern.displayColor`.
- Removed `currentResolution` from `PatternSpaceServerDelegate`; patch placement no longer depends on client-visible screen resolution.

## [0.1.0] - 2026-05-18

### Added

- Initial Swift Package Manager package.
- `PatternSpaceSDKCore` product with JSON-RPC envelopes, JSON values, error codes, pattern models, device schemas, and events.
- `PatternSpaceSDKClient` product with Bonjour discovery, WebSocket transport, request correlation, reconnection, and typed pattern/device namespaces.
- `PatternSpaceSDKServer` product with TCP listener, WebSocket upgrade handling, manual frame codec, JSON-RPC dispatch, input validation, auth rejection, rate limiting, and event broadcast.
- Swift Testing coverage for core models, validation, dispatch, WebSocket upgrade, and WebSocket frames.
