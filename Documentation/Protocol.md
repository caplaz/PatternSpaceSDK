# PatternSpace Link Protocol

PatternSpace Link is the native PatternSpace protocol. PatternSpaceSDK speaks a JSON-RPC 2.0 subset over WebSocket.

Choose **PatternSpace Link** on the receiver. In ColourSpace, select **PatternSpace** in **Hardware Options**. The other receiver choices are **UPGCI** for compatible CalMAN editions, **PGenerator**, and **Light Illusion Network** for LightSpace and older ColourSpace versions.

Earlier versions called the native connection **PatternSpace** or **PatternSpace JSON**. The receiver continues to report `json` as its selected source identifier. Discovery, pairing and wire messages are unchanged.

```text
ws://<host>:7878/patternspace
```

`/patternspace` is the canonical path, but the server accepts the upgrade on any
resource path (e.g. `/`) so that hostPort and Bonjour client endpoints — which
cannot carry a path — can connect. The bearer token is the authentication
boundary.

DNS-SD (Bonjour) service type:

```text
_patternspace._tcp
```

The server advertises `protocolVersion=1.4` and `authRequired=true|false` in the TXT record.

## Verified discovery

SDK 1.6 servers also advertise `discoveryVersion=1`, `instanceID` (a random UUID shared by listeners for the lifetime of the app process) and `platform`. Resolve the local Bonjour service and use the advertised port. Only probe services that opt in. Send an ordinary HTTP read without credentials or WebSocket headers.

```http
GET /patternspace/health HTTP/1.1
Host: studio.local:7878
Connection: close

```

The server sends HTTP 200 with `Content-Type: application/json`, a byte `Content-Length`, `Cache-Control: no-store` and `Connection: close`. Example payload

```json
{"service":"PatternSpace","discoveryVersion":1,"protocolVersion":"1.4","instanceID":"546ABE2D-DA13-4243-B900-62B13D9DF14F","platform":"macOS","authRequired":true}
```

Match the UUID across Bonjour, the resolved record and the response. Require a compatible protocol and the PatternSpace service marker. Use the connected IP address and resolved port for the selected host. This endpoint never registers a controller, changes output or displaces a session. Discovery is unauthenticated. A WebSocket upgrade on any path still follows the usual pairing rules.

## Authentication

If the server is configured with a token, the HTTP upgrade request must include:

```http
Authorization: Bearer <token>
```

Invalid or missing credentials receive HTTP `401 Unauthorized`; valid clients receive `101 Switching Protocols`. When auth is required, unauthenticated clients are rejected during the WebSocket upgrade before JSON-RPC dispatch. Clients can still discover whether auth is required from the Bonjour TXT record.

A malformed upgrade request receives HTTP `400 Bad Request`. A rejected request always gets its full HTTP response before the server closes the connection (SDK 1.2.0 and later), so a client can tell a wrong or missing token (`401`) apart from a network failure or a server that isn't listening, and show the user that the pairing code is the problem. Servers built with SDK 1.1.0 or earlier could close the socket before the response was written.

## Envelopes

Requests use JSON-RPC 2.0 with a string or integer `id`. Notifications omit `id`.

```json
{
  "jsonrpc": "2.0",
  "id": 1,
  "method": "pattern.displayColor",
  "params": {
    "r": 1.0,
    "g": 0.0,
    "b": 0.0,
    "bitDepth": 10,
    "size": 10
  }
}
```

Success responses carry `result`; failures carry JSON-RPC errors with PatternSpace-specific codes where appropriate.

## Capabilities

### `capabilities.list`

Returns protocol, app, SDK, route, feature, platform, and auth metadata. Integrators should call this after connecting to discover the server's supported namespaces.

```json
{
  "jsonrpc": "2.0",
  "id": 0,
  "result": {
    "protocolVersion": "1.4",
    "app": { "name": "PatternSpace", "version": "2.6.1", "build": "1" },
    "sdkVersion": "1.5.1",
    "platform": "macOS",
    "authRequired": true,
    "namespaces": {
      "capabilities": ["list"],
      "device": ["info", "status"],
      "display": ["list", "setPeakWhite", "listOutputColorPresets", "getOutputColorPreset", "setOutputColorPreset", "setMeasurementRange"],
      "output": ["blank", "resume"],
      "pattern": ["display", "displayColor", "displayPatch", "clear", "list", "get"],
      "calibration": ["beginLUTUpload", "uploadLUTChunk", "commitLUTUpload", "clearLUT"]
    },
    "features": {
      "events": true,
      "displayInventory": true,
      "peakWhiteControl": true,
      "outputColorPresets": true,
      "measurementRange": true,
      "catalogPatterns": true,
      "customICCBuilder": false,
      "httpBridge": false,
      "rangeScalingControl": true,
      "calibrationLUTUpload": true
    },
    "outputBlank": true
  }
}
```

`outputBlank` is a top-level optional flag (absent from older hosts). Call `output.*` only when it is `true`. The SDK route manifest always lists the `output` namespace, so hosts that do not implement blanking reply `methodNotFound` (`-32601`) and omit `outputBlank`.

Protocol `1.4` adds two optional feature flags:

| Flag | Meaning |
| --- | --- |
| `rangeScalingControl` | The host honours [`rangeScaling`](#values-bit-depth-and-range-scaling) on pattern calls, on every output it can select. Check it before sending `"rangeScaling": "none"`. |
| `calibrationLUTUpload` | The host accepts chunked calibration LUT uploads. Check it before calling the `calibration.*` methods. |

Both are absent from hosts that speak protocol `1.3` or earlier, so a client must read "absent" as "unsupported". This check is not optional for `rangeScaling`: an older host ignores parameters it does not know, so it would accept the patch and range-scale it without any error. The SDK clients read `capabilities.list` once per connection and throw `PatternSpaceClientError.featureUnavailable` (Kotlin: `FeatureUnavailable`) before sending a call the host does not support; a host that advertises a flag it does not implement answers `methodNotFound`, which the client maps to the same error. After a reconnect the client reads the capabilities again, because the next host may be a different version.

## Pattern Methods

### Values, bit depth and range scaling

Applies to `pattern.displayColor`, `pattern.displayPatch` and `pattern.displayProbe`.

Color channels are normalized `0.0...1.0`. To name an exact code `c` at depth `n`, send `c / (2ⁿ − 1)` with `"bitDepth": n`. On DeckLink SDI, use the depth of the current output, reported by `device.info` as `bitDepth`: at another depth the host converts the value, and the code is not guaranteed. See [Which value to send](#which-value-to-send) for screen outputs.

`rangeScaling` is optional and says what the host does with the values:

| Value | Meaning |
| --- | --- |
| `output` | Default, and the behaviour of protocol `1.3` and earlier. The host scales the values to the range of its current output: full-range values are legal-encoded where that output is legal (video) range. |
| `none` | The host does no range scaling. `value × (2ⁿ − 1)` is the code it hands to the output, so sub-black and super-white codes can be sent. |

With `none`:

- The host clamps to the codes the output can carry.
- A colour-format conversion the output needs, such as RGB to YCbCr, is done without rescaling the range.
- It overrides the host's measurement range and the range of the output format for this request only. No setting changes, and the format's range still sets the signalling.
- A calibration LUT, when active, is applied to the values first.
- It covers range scaling only. On a screen output, colour presets, the operating system and the display itself can still change values.

```json
{ "jsonrpc": "2.0", "id": 5, "method": "pattern.displayColor",
  "params": { "r": 0.9188660801564027, "g": 0.9188660801564027, "b": 0.9188660801564027,
              "bitDepth": 10, "rangeScaling": "none" } }
```

```json
{ "jsonrpc": "2.0", "id": 5, "result": { "rangeScaling": "none" } }
```

Here the value is 940 / 1023, so the output code is 940.

The field applies to the request that carries it and to nothing else: send it on every patch that needs it. There is no connection state to set up, restore after a reconnect, or lose when another source takes over.

A request that carries `rangeScaling` is answered with `{"rangeScaling": …}`, naming what was applied; without the field the result stays `{}`. Treat a `none` request whose result does not say `none` as not honoured. Errors are `invalidParams` (`-32602`) with `data.reason`:

| Reason | Meaning |
| --- | --- |
| `badRangeScaling` | The value is neither `output` nor `none`. An explicit `null` counts as absent. |
| `rangeScalingUnsupported` | `none` was sent to a host that cannot honour it. Nothing was displayed. |

#### Which value to send

A client does not need to know whether the host drives a screen or DeckLink SDI. `rangeScaling` says what the client's values mean, not what the host is connected to.

| The client's values are | Send | Who chooses legal or full |
| --- | --- | --- |
| Final output codes, as from a calibration engine that applies its own range | `none` on every patch | The client. For 10-bit legal range send 64 and 940; for full range send 0 and 1023 (SDI clamps these to 4 and 1019). |
| Full-range colours that the host should show correctly | Nothing, or `output` | The host, from its current output. |

`none` sets the code values, not the range that the output tells the display to expect. The person must set PatternSpace and the display to the range the client's codes are in. What a client can check depends on the output:

- **DeckLink SDI.** `device.info` reports the SDI format: `bitDepth` (10 or 12) and `outputRange` (`video`, meaning legal, or `full`). Send codes at that depth, and warn if the client's range does not match `outputRange`, because the display would read the levels wrongly.
- **Screen output on macOS.** `device.info` reports fixed values (`bitDepth` 10, `outputRange` `full`) that do not describe the link to the display. Declare the depth of your own codes, and do not infer the signal range from these fields.

On macOS, `device.status` omits `selectedDisplayId` while DeckLink SDI is selected (app version 2.6.0 and later). Only DeckLink SDI output is code-exact, apart from the clamp to reserved codes and a YCbCr conversion; on a screen output `none` cannot promise which codes reach the cable.

### `pattern.displayColor`

Displays an RGB color. By default the color fills the whole screen. When `size` is provided, it uses CalMAN-style screen area percentage and displays a centered patch over black.

```json
{
  "r": 1.0,
  "g": 1.0,
  "b": 1.0,
  "bitDepth": 10,
  "size": 10
}
```

Color channels are normalized `0.0...1.0` (see [Values, bit depth and range scaling](#values-bit-depth-and-range-scaling), which also covers the optional `rangeScaling`). `size` is optional, defaults to `100`, and must be in `(0, 100]`. A `size` of `10` means 10% of total screen area; the centered rectangle side length is `sqrt(size / 100)`.

### `pattern.displayPatch`

Displays one or more normalized rectangles over one background color. Rectangles are rendered in array order.

```json
{
  "background": { "r": 0.0, "g": 0.0, "b": 0.0 },
  "rectangles": [
    {
      "color": { "r": 1.0, "g": 1.0, "b": 1.0 },
      "x": 0.25,
      "y": 0.25,
      "width": 0.5,
      "height": 0.5
    }
  ],
  "bitDepth": 10
}
```

Rectangle coordinates are normalized display-space values. `(0, 0)` is the top-left of the active output and `(1, 1)` is the bottom-right. Each rectangle must fit inside the normalized display space. A patch may contain up to 64 rectangles. `rangeScaling` is optional and applies to the background and every rectangle (see [Values, bit depth and range scaling](#values-bit-depth-and-range-scaling)).

### `pattern.clear`

Clears the active remote pattern.

```json
{}
```

### `pattern.list`

Lists built-in patterns, optionally filtered by category and subcategory.

```json
{
  "category": "color",
  "subcategory": "primary"
}
```

### `pattern.display`

Displays a built-in pattern by id.

```json
{
  "patternId": "color/red"
}
```

### `pattern.get`

Gets metadata for one built-in pattern.

```json
{
  "patternId": "color/red"
}
```

## Device Methods

### `device.info`

Returns static device information such as name, resolution, color format, bit depth, HDR mode, refresh rate, and output range.

### `device.status`

Returns runtime state: current pattern id, JSON source activity, selected source/display, profile resolution, auth mode, connected client count, app version/build, SDK version, protocol version, selected output preset, EDR headroom, reference-white, and clip-onset diagnostics. Decoders should ignore unknown additive fields.

When the host reports output ownership and blank state, `device.status` includes an optional `output` object with the [`OutputStatus`](#outputstatus) shape.

When the host applies a calibration LUT to patch output, `device.status` includes an optional `calibrationLUT` object with the [`CalibrationLUTStatus`](#calibrationlutstatus) shape. The same object appears on the `device.statusChanged` payload, so clients learn about LUT changes without polling.

`device.status` also carries an optional `panelChange` object:

| Field | Type | Meaning |
| --- | --- | --- |
| `from` | string | The panel that was showing output before the change. |
| `to` | string | The panel that is showing output after the change. |

The host pauses live output when the panel showing it changes — a folded screen, a different panel of a dual-screen device, or a reconfigured display — and reports the transition until a new patch supersedes it. Both fields are open strings: hosts report their own panel vocabulary and clients must accept values they do not know. The object is absent when no panel change is pending.

Protocol `1.2` no longer defines the legacy typed color-management mode fields. Hosts using output presets should report `outputColorPresetId` and `outputColorPresetImplementationStatus`.

## Display Methods

Display methods expose display inventory, Peak White control, and output color preset control. They are authenticated when the server requires a token, but they do not require the JSON source to be active.

### `display.list`

Returns display inventory and selected display metadata.

```json
{
  "jsonrpc": "2.0",
  "id": 7,
  "result": {
    "platform": "macOS",
    "selectedDisplayId": "69734272",
    "displays": [
      {
        "id": "69734272",
        "name": "Studio Display",
        "selected": true,
        "connection": "wired",
        "resolution": { "width": 5120, "height": 2880 },
        "refreshRate": 60,
        "colorSpaceName": "Display P3",
        "cgColorSpaceName": "kCGColorSpaceDisplayP3",
        "maximumPotentialEDR": 4.0,
        "maximumCurrentEDR": 2.0,
        "peakWhite": 4.0,
        "effectivePeakWhite": 2.0,
        "peakWhiteRange": { "minimum": 0.25, "maximum": 4.0 },
        "supportsPeakWhiteControl": false,
        "displayProfileResolved": true,
        "outputColorPresetId": "deviceNative",
        "supportedOutputColorPresetIds": ["deviceNative", "sdrReferenceSRGB", "hdrP3D65PQ", "hdrBT2020PQ", "extLinearSRGBHDR", "linearHDRP3D65", "linearHDRBT2020"],
        "outputColorPresetImplementationStatus": "native"
      }
    ]
  }
}
```

`platform` is `macOS`, `iOS`, `tvOS` or `Android`. Clients must accept other names. `connection` is `builtIn`, `wired`, `airPlay`, or `unknown`. `peakWhite` is the stored EDR-relative Peak White value. `effectivePeakWhite` is the value currently in use after non-destructive clamping to the display's current capability.

Before SDK 2.0.0 the Swift SDK treated `platform` as a closed enumeration and failed to decode the whole response of `display.list` and `capabilities.list` for a name it did not know: `"tvOS"` up to SDK 1.2.0, `"Android"` in all of 1.x. Upgrade clients to SDK 2.0.0 before they meet an Android host.

Preset IDs are open strings. `supportedOutputColorPresetIds` is a quick display-entry summary; clients that need labels, groups, support reasons, or color-science details should call the preset catalog methods below. The arrays in this document are illustrative and are not exhaustive; use `display.listOutputColorPresets` for the live catalog.

### `display.setPeakWhite`

Sets Peak White for one display and returns the updated display entry directly.

```json
{
  "displayId": "69734272",
  "peakWhite": 3.0
}
```

`peakWhite` must be a finite number in the returned display's accepted `peakWhiteRange`. Out-of-range writes return `peakWhiteOutOfRange` with the rejected value and accepted bounds.

```json
{
  "jsonrpc": "2.0",
  "id": 8,
  "error": {
    "code": -32008,
    "message": "Peak White out of range",
    "data": {
      "displayId": "69734272",
      "peakWhite": 12.0,
      "minimum": 0.25,
      "maximum": 4.0
    }
  }
}
```

Other display errors include `displayNotFound` (`-32007`) and `notAuthorized` (`-32009`).

### Output Color Preset Catalog

Output presets replace the old closed color-management mode API. The SDK defines convenience constants for known preset IDs, but IDs and metadata vocabularies are open strings. Adding a host preset should not require an SDK update. SDK `0.6.0` includes convenience constants for SDR Reference, HDR PQ, and Linear HDR presets, including `extLinearSRGBHDR`, `linearHDRP3D65`, and `linearHDRBT2020`.

Remote patches follow the active preset's input encoding exactly: SDR Reference decodes the configured transfer function, HDR PQ decodes normalized PQ signals, Linear HDR treats values as linear light, and Device Native passes values through raw. Built-in PatternSpace Library patterns are generated internally in linear light. They use the active preset's output color space when applicable, and Linear HDR presets apply Peak White. HDR PQ presets do not make Library patterns PQ-encoded; use HDR PQ when an external measurement workflow sends PQ patch values.

The `toneMappedHDRP3D65PQ` and `toneMappedHDRBT2020PQ` presets are distinct
from the untone-mapped `hdrP3D65PQ` and `hdrBT2020PQ` presets. They accept
normalized ST 2084 PQ signal values but delegate PQ interpretation and tone
mapping to macOS through a PQ-tagged layer. Their output depends on the active
display and macOS tone-mapping behavior. They omit `clipOnsetNits` and
`clipOnsetPQSignal`, and should not be used for deterministic EOTF calibration.
For that, use the untone-mapped PQ presets, where PatternSpace decodes PQ and
reports the predicted hard-clip onset.

`catalogRevision` is an opaque cache token sourced from the host catalog. It is identical across `display.listOutputColorPresets` and `display.getOutputColorPreset` while the catalog is unchanged, and it changes whenever the preset set, summary metadata, or full config for any preset changes. Clients may cache full configs by `(presetId, catalogRevision)`.

### `display.listOutputColorPresets`

Returns lightweight preset summaries for UI/discovery.

```json
{
  "displayId": "69734272"
}
```

```json
{
  "jsonrpc": "2.0",
  "id": 11,
  "result": {
    "displayId": "69734272",
    "selectedPresetId": "hdrBT2020PQ",
    "scope": "host",
    "catalogRevision": "2026-06-17.1",
    "presets": [
      {
        "id": "hdrBT2020PQ",
        "label": "BT.2020 PQ",
        "group": "hdr",
        "family": "hdrReference",
        "implementationStatus": "native",
        "supported": true,
        "requiresPro": true
      },
      {
        "id": "toneMappedHDRBT2020PQ",
        "label": "BT.2020 ST 2084",
        "group": "toneMappedHDR",
        "family": "hdrReference",
        "implementationStatus": "native",
        "supported": true,
        "requiresPro": true
      }
    ]
  }
}
```

The list result intentionally omits full config fields such as gamut, transfer, EDR diagnostics, and input encoding. Call `display.getOutputColorPreset` for those.

### `display.getOutputColorPreset`

Returns the full self-describing config for a known preset.

```json
{
  "displayId": "69734272",
  "presetId": "toneMappedHDRBT2020PQ"
}
```

```json
{
  "jsonrpc": "2.0",
  "id": 12,
  "result": {
    "displayId": "69734272",
    "catalogRevision": "2026-06-17.1",
    "preset": {
      "id": "toneMappedHDRBT2020PQ",
      "label": "BT.2020 ST 2084",
      "group": "toneMappedHDR",
      "family": "hdrReference",
      "gamut": "bt2020",
      "whitePoint": "d65",
      "transfer": "pqSt2084",
      "dynamicRange": "hdr",
      "toneMapping": "system",
      "inputEncoding": "pqSt2084",
      "implementationStatus": "native",
      "supported": true,
      "requiresPro": true,
      "layerColorSpace": "itur_2100_PQ",
      "edrHeadroomRequired": 2.0,
      "edrHeadroomPotential": 4.0,
      "edrHeadroomCurrent": 2.0,
      "edrHeadroomReference": 1.0,
      "referenceWhiteNits": 100.0,
      "referenceWhiteNitsSource": "defaultCalibration100",
      "peakLuminanceNits": 200.0
    }
  }
}
```

Hosts must return the config for any known preset, even when the current display cannot use it. In that case the preset config reports `supported: false`, an implementation status such as `insufficientHeadroom`, and an optional `unsupportedReason`. Throw `outputColorPresetUnsupported` only for genuinely unknown preset IDs.

Measurement range is host-global runtime state, not an intrinsic preset field.
Read the effective value from `selectedMeasurementRange` on `DisplayEntry` or
`DeviceStatus`.

### `display.setOutputColorPreset`

Sets the host-global output color preset and returns the selected display that actually changed.

```json
{
  "displayId": "69734272",
  "presetId": "hdrBT2020PQ"
}
```

```json
{
  "jsonrpc": "2.0",
  "id": 13,
  "result": {
    "scope": "host",
    "selectedPresetId": "hdrBT2020PQ",
    "selectedDisplayId": "69734272",
    "display": {
      "id": "69734272",
      "name": "Studio Display",
      "selected": true,
      "connection": "wired",
      "resolution": { "width": 5120, "height": 2880 },
      "maximumPotentialEDR": 4.0,
      "maximumCurrentEDR": 2.0,
      "peakWhite": 3.0,
      "effectivePeakWhite": 2.0,
      "peakWhiteRange": { "minimum": 0.25, "maximum": 4.0 },
      "supportsPeakWhiteControl": false,
      "outputColorPresetId": "hdrBT2020PQ",
      "supportedOutputColorPresetIds": ["deviceNative", "sdrReferenceSRGB", "hdrP3D65PQ", "hdrBT2020PQ", "toneMappedHDRP3D65PQ", "toneMappedHDRBT2020PQ", "extLinearSRGBHDR", "linearHDRP3D65", "linearHDRBT2020"],
      "outputColorPresetImplementationStatus": "native"
    }
  }
}
```

Unknown preset IDs return `outputColorPresetUnsupported` (`-32012`) with `requestedPresetId`, `supportedPresetIds`, `scope`, and `reason` in error data. Known-but-unsupported presets are discoverable via `getOutputColorPreset`; writes to them also fail with `outputColorPresetUnsupported`. Pro entitlement failures use `notAuthorized` (`-32009`). If a host requires the write target to match selected output, mismatches return `displaySelectionMismatch` (`-32011`).

### `display.setMeasurementRange`

Sets the host-global measurement range to the open-string value `full` or
`legal` and returns the effective selected range plus the updated display.

```json
{
  "displayId": "69734272",
  "measurementRange": "legal"
}
```

```json
{
  "scope": "host",
  "selectedMeasurementRange": "legal",
  "selectedDisplayId": "69734272",
  "display": {
    "id": "69734272",
    "selectedMeasurementRange": "legal"
  }
}
```

Legal range assumes full-range source values. Do not legal-encode in both the
source and PatternSpace, or the signal will be encoded twice.

Hosts differ in what they accept:

- macOS stores the range for the selected screen.
- PatternSpace for iOS and tvOS always outputs full range. From app version
  2.6.0, `full` succeeds and `legal` fails with `outputColorPresetUnsupported`
  and `reason: "unsupportedPlatform"`. Earlier versions reject both.
- macOS with DeckLink SDI selected: see below.

### DeckLink SDI output (macOS)

The SDI format fixes the signal, so the screen settings do not apply. From app
version 2.6.0:

- `device.status` and `display.list` omit `selectedDisplayId`, and every display
  entry has `selected: false`.
- `selectedMeasurementRange` is the range of the SDI format: `legal` for a
  video-range format, `full` for a full-range one, and `legal` when no signal is
  configured.
- `display.setMeasurementRange` succeeds for any listed display and stores
  nothing. It returns the SDI range, whatever was requested, and omits
  `selectedDisplayId`. An unknown `displayId` still fails with `displayNotFound`.
- `display.setOutputColorPreset` stores the screen preset, which has no effect on
  SDI.

SDI values:

- Declare the container's bit depth in patch requests: 12 for an R12L format,
  10 otherwise. SDI accepts 8, 10 and 12.
- By default (`rangeScaling` absent or `output`) send full-range values. The
  host does the legal encoding for video-range formats.
- With `"rangeScaling": "none"`, `value × (2ⁿ − 1)` is the SDI code:
  - codes are clamped to 4–1019 at 10-bit and 16–4079 at 12-bit, the codes SDI
    does not reserve;
  - RGB 4:4:4 formats carry the codes as sent;
  - YCbCr 4:2:2 formats convert with the format's matrix (BT.709 for SDR,
    BT.2020 for HDR) without range scaling: `Y = (2ⁿ − 1) · Y′`,
    `C = (2ⁿ − 1) · C′ + 2ⁿ⁻¹`. Greys keep their code in Y with neutral Cb and
    Cr; saturated colours can leave the legal codes and be clamped;
  - the format's range sets only the payload ID signalled on the wire.
- Output that is not confirmed within 2 seconds fails, and later requests fail
  with `reason: "outputRecoveryRequired"` until the output is recovered on the
  Mac.

## Output Methods

Output methods blank and restore the host output on purpose (for example, black between measurements while a calibration run is paused) and report who owns the content underneath. They have the same trust boundary as the `pattern.*` write methods: the connection must have passed token authentication, and the JSON source must be active (`sourceNotActive`, `-32005`, otherwise). The server attaches the sending connection's identity to each request; it is never read from params, and requests from an evicted or closed connection cannot change output.

`output.blank` and `output.resume` take no parameters. `params` may be absent, `{}`, or `[]`. Non-empty params, `null`, and scalar values return `invalidParams` (`-32602`).

### `output.blank`

Blanks the output and returns the resulting [`OutputStatus`](#outputstatus).

```json
{ "jsonrpc": "2.0", "id": 20, "method": "output.blank" }
```

```json
{
  "jsonrpc": "2.0",
  "id": 20,
  "result": {
    "owner": "jsonClient",
    "ownerConnected": true,
    "blankRequester": "jsonClient",
    "blanked": "remote",
    "blankPending": false,
    "failure": null,
    "idleBlankSeconds": null,
    "epoch": "7C9E6679-7425-40DE-944B-E07FC1F90AE7",
    "revision": 42
  }
}
```

- The response is sent after the host confirms the blank on the selected output. Repeated calls while a blank is pending join that attempt; calls while already blanked are idempotent.
- If newer output supersedes the blank before it is confirmed (for example, a new patch from the owning controller), the call succeeds with the current status, which may show no blank or a pending blank for a new target. Superseded is not a failure; read the returned status rather than assuming black.
- If the blank failed or the selected output's state is unknown, the call fails with `outputNotConfirmed` (`-32013`).

### `output.resume`

Cancels a pending or active blank, restores the underlying content, and returns the resulting `OutputStatus` after restoration is submitted. When nothing is blanked it is a no-op that returns the current status, unless the output state is unknown, which returns `outputNotConfirmed` (`-32013`). Neither method clears an unknown-output state; that requires explicit recovery on the host.

### Success after supersession

A success response from any output write (`pattern.*` or `output.*`) means the host accepted the request. On SDI outputs it does not guarantee the frame was physically emitted: an accepted patch can be superseded by newer output before emission. Clients that need to know what is currently on screen should read the latest `OutputStatus`.

### `OutputStatus`

| Field | Type | Meaning |
| --- | --- | --- |
| `owner` | string | Owner of the underlying content, not the blank requester: `none`, `colourSpace`, `calman`, `pGenerator`, `jsonClient`, or `local`. |
| `ownerConnected` | bool | Whether the exact connection that produced the content is still active. |
| `blankRequester` | string or null | Producer that requested the pending or active blank (same vocabulary as `owner`); `null` outside a pending or active blank. |
| `blanked` | string or null | `manual`, `idle`, or `remote`, set only after the blank is confirmed; `null` while pending or when not blanked. |
| `blankPending` | bool | A blank has been requested but not yet confirmed. |
| `failure` | string or null | `notPresented` (the blank never reached the selected display) or `outputUnknown` (the selected output's state is unknown and requires explicit recovery); `null` otherwise. Failure takes priority over retained content: retained content is intent, not proof of physical output. |
| `idleBlankSeconds` | integer or null | Host idle-blank interval in seconds; `null` when idle blank is off. |
| `epoch` | string | Opaque UUID minted each time the host server starts. Epochs have no order; never compare them except for equality. |
| `revision` | integer | Status revision, monotonic within an `epoch` for the life of that server (not reset per client connection). |

The SDK encodes absent optional fields as explicit `null`; decoders accept either `null` or a missing key.

Ordering rules for clients:

- `revision` orders statuses only within the same `epoch`. A different `epoch` means the host server restarted; resynchronize (for example, call `device.status`) rather than comparing values.
- After `connectionReady`, apply a status from an event or a current-connection RPC result only if its `epoch` matches the handshake and its `revision` is greater than the last one applied. Discard results of requests sent on an earlier connection.
- `epoch` and `revision` do not identify a client connection.

`OutputStatus` appears as:

- the result of `output.blank` and `output.resume`;
- optional `output` on `device.status`;
- optional `output` on the `device.statusChanged` payload, which the host broadcasts on every status revision;
- optional `output` on `connectionReady`.

The `output` field is absent from hosts that do not report it.

### `CalibrationLUTStatus`

| Field | Type | Meaning |
| --- | --- | --- |
| `state` | string | `off`, `active` or `blocked`. Open string: clients must accept unknown values. |
| `name` | string or null | File name of the loaded LUT; `null` when no LUT is loaded. |
| `checksum` | string or null | SHA-256, lowercase hex; `null` when no LUT is loaded. For a LUT sent with `calibration.*` it is the hash of the payload bytes, the same `sha256` the client sent. For a LUT loaded from a file on the host it is the hash of that file. |
| `blockedReason` | string or null | `needsPro`, `needsDeviceNativeOrSDI` or `deviceNativeUnavailable` when the state is `blocked`; `null` otherwise. Open string. |
| `sdiOutput` | string or null | SDI only: `pending`, `confirmed`, `notConfirmed` or `blanked`; `null` away from SDI. Open string. |

```json
{
  "state": "active",
  "name": "calibration.cube",
  "checksum": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
  "blockedReason": null,
  "sdiOutput": "confirmed"
}
```

The object is read-only. It reports the LUT the host holds; the routes that change it are in the next section.

## Calibration LUT Methods

Protocol `1.4` adds the `calibration` namespace, which uploads a calibration LUT to the host. The host owns the upload session, the stored LUT and the cache; the SDK holds no upload state.

Check `capabilities.features.calibrationLUTUpload == true` before calling these methods. Hosts that do not implement them answer `methodNotFound` (`-32601`) and omit the flag.

These calls configure the host rather than write output, so they do not require an active JSON source. They are still bound to the authenticated connection.

### Payload format

A LUT is a cube of `size³` RGB samples, each sample three Float32 values (red, green, blue). The transfer is little-endian Float32 in `.cube` order (red fastest), so the whole payload is `12 · size³` bytes and every sample must be finite and within `0…1`.

| `size` | RGB samples | Payload bytes | Chunks |
| --- | --- | --- | --- |
| 17 | 14,739 | 58,956 | 2 |
| 33 | 107,811 | 431,244 | 10 |
| 65 | 823,875 | 3,295,500 | 74 |

### Why the payload is chunked

Send one JSON-RPC request per WebSocket text message. SDK 1.5.1 reassembles continuation frames before dispatch. The entire UTF-8 message, including the JSON envelope, must fit in 65,536 bytes. Hosts using SDK 1.5.0 require a single frame.

A chunk carries exactly 45,000 raw bytes, the last one the remainder. The size is fixed in protocol `1.4`: `chunkBytes` in an uncached `begin` result is 45,000, a multiple of 12, so a chunk holds whole RGB samples. That is 60,000 base64 characters and still fits with the JSON envelope, **as long as `/` is sent as it is**. JSON allows writing it as `\/`, and some encoders do by default; base64 can be mostly `/` (samples just below 1.0 are), so escaping can push a chunk past the limit and the connection is dropped. The host accepts 60 requests per second, so a client paces the chunks rather than sending them back to back: a 65³ upload is 76 requests and takes about three seconds at the SDK client's default 20 ms interval.

### `calibration.beginLUTUpload`

Opens an upload session for one payload.

```json
{
  "jsonrpc": "2.0",
  "id": 30,
  "method": "calibration.beginLUTUpload",
  "params": { "size": 17, "sha256": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08" }
}
```

```json
{
  "jsonrpc": "2.0",
  "id": 30,
  "result": { "cached": false, "uploadId": "5F1C…", "chunkCount": 2, "chunkBytes": 45000 }
}
```

| Field | Type | Meaning |
| --- | --- | --- |
| `size` | integer | Cube size: 17, 33 or 65. |
| `sha256` | string | Lowercase hex SHA-256 of the payload bytes. |
| `cached` | boolean | The host already holds this payload; the client may skip straight to `calibration.commitLUTUpload`. |
| `uploadId` | string (optional) | Host-minted session identifier. Omitted when cached. |
| `chunkCount` | integer (optional) | Chunks the host expects. Omitted when cached. |
| `chunkBytes` | integer (optional) | Raw bytes per chunk the host expects. Omitted when cached. |

For a cache hit, the result is `{"cached":true}`. Skip the chunks and call
`calibration.commitLUTUpload` with the same `sha256` and no `uploadId`.

### `calibration.uploadLUTChunk`

Sends one chunk. Chunks are sent in ascending `index` order, starting at 0.

```json
{
  "jsonrpc": "2.0",
  "id": 31,
  "method": "calibration.uploadLUTChunk",
  "params": { "uploadId": "5F1C…", "index": 0, "data": "AAAA…" }
}
```

```json
{ "jsonrpc": "2.0", "id": 31, "result": { "received": 45000 } }
```

`data` is the base64 of the chunk's raw bytes. `received` is the number of raw bytes the host has for this upload so far.

### `calibration.commitLUTUpload`

Completes the upload and returns the host's LUT state.

```json
{
  "jsonrpc": "2.0",
  "id": 32,
  "method": "calibration.commitLUTUpload",
  "params": {
    "uploadId": "5F1C…",
    "sha256": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
    "name": "calibration.cube",
    "apply": true
  }
}
```

```json
{
  "jsonrpc": "2.0",
  "id": 32,
  "result": {
    "calibrationLUT": {
      "state": "active",
      "name": "calibration.cube",
      "checksum": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
      "blockedReason": null,
      "sdiOutput": "confirmed"
    }
  }
}
```

`uploadId` is required after an upload and omitted when the host reported the payload as cached. `name` and `apply` are optional. `"apply": true` asks the host to apply the LUT to patch output immediately; when it is absent or `false` the LUT is stored and not applied. The host reports the outcome through `calibrationLUT`: the LUT is in use only when `state` is `active` and `checksum` equals the `sha256` you sent.

The LUT takes full-range `0…1` input and gives full-range `0…1` output. It is applied to patch values before any range scaling, so with `"rangeScaling": "none"` it works directly on the client's codes.

The host verifies the byte count and the hash against what it received. A failed commit leaves the previous LUT state in place; start again from `begin`.

### `calibration.clearLUT`

Removes the active LUT and returns the host's state. It takes no parameters.

```json
{ "jsonrpc": "2.0", "id": 33, "method": "calibration.clearLUT" }
```

### Failure reasons

The `calibration.*` calls fail with `invalidParams` (`-32602`) and a `data.reason`:

| Reason | Meaning |
| --- | --- |
| `badSize` | `size` is not 17, 33 or 65. |
| `badHash` | `sha256` is not 64 lowercase hex characters. |
| `badChunk` | `data` is not base64, is empty, does not hold whole RGB samples, exceeds 45,000 decoded bytes, has the wrong length for its position, or holds a value that is not a finite number in `0…1`. |
| `outOfOrder` | The chunk `index` is negative or is not the next one expected. |
| `unknownUpload` | No open upload has this `uploadId`: it was never issued, was replaced by a later `begin`, or ended with its connection. Also a commit without `uploadId` for a payload the host does not hold. |
| `incompleteUpload` | `commit` arrived before every chunk. |
| `hashMismatch` | The received bytes do not have the `sha256` given. |

Entitlement failures use `notAuthorized` (`-32009`) with `reason: "requiresPro"`. A host that does not implement a call answers `methodNotFound` (`-32601`).

See [Calibration LUT upload](LUTUpload.md) for a worked example.

## Errors

PatternSpace-specific JSON-RPC error codes:

| Code | Name | Meaning |
| --- | --- | --- |
| `-32002` | `patternNotFound` | Unknown pattern id. |
| `-32003` | `displayError` | The host failed to display the requested pattern. |
| `-32004` | `invalidBitDepth` | Unsupported bit depth. |
| `-32005` | `sourceNotActive` | The JSON source is not the active source. |
| `-32006` | `rateLimitExceeded` | Too many requests in the current rate-limit window. |
| `-32007` | `displayNotFound` | Unknown display id. |
| `-32008` | `peakWhiteOutOfRange` | Peak White outside the accepted range. |
| `-32009` | `notAuthorized` | Not authorized. Check `error.data.reason`: `requiresPro` (Pro feature), `evaluationLimitReached` (free rendering allowance used up) or `staleConnection` (evicted, closed or stopped connection; reconnect). |
| `-32011` | `displaySelectionMismatch` | Write target does not match the selected output. |
| `-32012` | `outputColorPresetUnsupported` | Unknown or unsupported output color preset. |
| `-32013` | `outputNotConfirmed` | Output blank failed, or the selected output state is unknown. |

Standard JSON-RPC codes (`-32700`, `-32600`, `-32601`, `-32602`, `-32603`) keep their usual meanings.

## Notifications

### `connectionReady`

Sent after a successful WebSocket upgrade. The server accepts one client at a time. A new successful WebSocket upgrade drops any existing client before `connectionReady` is sent to the new client. The payload may include an optional `output` [`OutputStatus`](#outputstatus), which establishes the status `epoch` for the connection.

The SDK clients fence delivery by connection: no event from a replaced socket is delivered after the new connection's `connectionReady`.

### `pattern.changed`

Sent when the displayed pattern changes.

### `device.statusChanged`

Sent when device state changes. The payload may include an optional `output` [`OutputStatus`](#outputstatus) and an optional `calibrationLUT` [`CalibrationLUTStatus`](#calibrationlutstatus).

### `display.changed`

Sent when display inventory, selected display, Peak White values, or output preset fields change. The payload has the same shape as a `display.list` result.

```json
{
  "jsonrpc": "2.0",
  "method": "display.changed",
  "params": {
    "platform": "macOS",
    "selectedDisplayId": "69734272",
    "displays": []
  }
}
```

## Limits

- The 16 KiB HTTP upgrade limit includes the terminating blank line. The limit excludes WebSocket data received in the same read.
- An incoming WebSocket text message can contain up to 65,536 UTF-8 bytes across all fragments.
- Client frames must be masked
- A nonfinal text frame starts a fragmented request. Send continuation frames until the final frame sets FIN. Each complete request counts once. Ping and pong frames can interleave with fragments. A close frame ends the connection and discards the unfinished request.
- The host closes the connection for invalid sequencing (1002), unsupported binary messages (1003), invalid UTF-8 (1007) or an oversized message (1009).
- Maximum 60 requests per second per connection; excess requests fail with `rateLimitExceeded` (`-32006`)
- A calibration LUT chunk carries at most 45,000 raw bytes, which is 60,000 base64 characters
