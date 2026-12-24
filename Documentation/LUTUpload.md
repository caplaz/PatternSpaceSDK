# Calibration LUT upload

Protocol `1.4` lets a client upload a calibration LUT to a PatternSpace host.
This note is the developer guide for integrators — it covers the message order,
the chunking rules, the hashing rules, the pacing the host expects, the
failure reasons, and a worked example with real bytes.

The wire format is specified in [Protocol.md](Protocol.md); this note is the
how-to.

## Before you start

Ask the host what it supports:

```json
{ "jsonrpc": "2.0", "id": 0, "method": "capabilities.list" }
```

The upload methods exist only when the host answers with:

```json
{ "features": { "calibrationLUTUpload": true } }
```

A host that does not implement the upload answers `methodNotFound`
(`-32601`) to every `calibration.*` call. Check the flag once per connection
and keep the answer; the flag does not change while the connection is open.

If your client library fragments large requests, also check `result.sdkVersion`
in the `capabilities.list` response. PatternSpace hosts using SDK 1.5.1 support
fragmentation. SDK 1.5.0 hosts require a single frame. Both advertise protocol
1.4 and can offer the same LUT upload feature.

The upload methods are configuration, not output writes: they work while the
JSON source is inactive. They are still bound to the authenticated connection,
so a client that is evicted has to reconnect and start again. A host that
keeps upload sessions discards the session for a connection when the server's
`onClientDisconnected` callback reports it.

## The payload

A LUT is a cube of `size³` RGB samples. Each sample is three Float32 values
in red, green, blue order, and the samples are laid out in `.cube` order —
red varies fastest, then green, then blue.

The payload is the samples as **little-endian Float32**, with no header, no
padding and no `.cube` text:

```text
payload = float32le(r₀) float32le(g₀) float32le(b₀) float32le(r₁) …
```

Total size is `12 · size³` bytes:

| `size` | RGB samples | Payload bytes | Chunks |
| --- | --- | --- | --- |
| 17 | 14,739 | 58,956 | 2 |
| 33 | 107,811 | 431,244 | 10 |
| 65 | 823,875 | 3,295,500 | 74 |

Only 17, 33 and 65 are accepted. Every sample must be a finite number in
`0…1`; the SDK client refuses anything else before it sends a byte.

## The message sequence

Four calls, in this order:

1. **`calibration.beginLUTUpload`** — announce the size and the hash. The
   host either opens a session (`uploadId`) or answers `cached: true` when it
   already holds this exact payload.
2. **`calibration.uploadLUTChunk`** — send each chunk in order, index 0
   upwards. The host answers with the number of raw bytes it has so far.
3. **`calibration.commitLUTUpload`** — close the session. The host verifies
   the hash against the bytes it received and returns its LUT state.
4. **`calibration.clearLUT`** — remove the active LUT. Not part of an upload;
   call it on its own when the user asks for the LUT to go away.

If `begin` answers `cached: true`, skip step 2 and call `commit` without an
`uploadId`. The host still has the bytes, so there is nothing to send.

```text
client                                host
  │  capabilities.list ──────────────►│
  │  ◄───────────────────────────────│  features.calibrationLUTUpload = true
  │
  │  calibration.beginLUTUpload ─────►│  { size, sha256 }
  │  ◄───────────────────────────────│  { cached: false, uploadId, chunkCount, chunkBytes }
  │
  │  calibration.uploadLUTChunk ─────►│  { uploadId, index: 0, data }
  │  ◄───────────────────────────────│  { received }
  │  calibration.uploadLUTChunk ─────►│  { uploadId, index: 1, data }
  │  ◄───────────────────────────────│  { received }
  │
  │  calibration.commitLUTUpload ────►│  { uploadId, sha256, name, apply }
  │  ◄───────────────────────────────│  { calibrationLUT: { state, name, checksum, … } }
```

## Chunking

### LUT chunks

For an uncached upload, protocol `1.4` sets `chunkBytes` to **45,000 raw bytes**
(3,750 RGB samples). Send one `calibration.uploadLUTChunk` request per chunk,
starting at index 0. Only the last chunk can be shorter. Sending fewer than
45,000 raw bytes in an earlier request returns `badChunk`.

### WebSocket frames

Send each request as **one WebSocket text message**. A full chunk encodes
to 60,000 base64 characters. The complete message, including the JSON
envelope, must fit in 65,536 UTF-8 bytes.

On a host using SDK 1.5.1, a WebSocket library may split that message at
32 KiB or another frame boundary. Keep one request ID and one chunk index
across all frames. Wait for one reply after the last fragment before
sending the next chunk. SDK 1.5.0 hosts require one frame per request.
If your library always fragments large messages, update the host.

Send `/` in the base64 as it is. JSON allows writing it as `\/`, and some encoders
do that by default (Swift's `JSONEncoder` does unless you set
`.withoutEscapingSlashes`, and so does Android's `JSONObject`). Base64 can be mostly `/` (samples just below 1.0 are),
so escaping can push a chunk past 65,536 bytes and the connection is dropped.

## Hashing

- The hash is the **SHA-256 of the payload bytes** — the same little-endian
  Float32 bytes you send, not the `.cube` file and not the base64 text.
- It is **lowercase hex, exactly 64 characters**. An uppercase digest or one
  of the wrong length is rejected with `badHash`.
- The hash is how the host recognises a payload it already holds, and how it
  proves at commit time that the bytes it received are the bytes you meant.

## Pacing

The host accepts **60 requests per second** per connection and rejects the
excess with `rateLimitExceeded` (`-32006`). A 65³ upload is 76 requests
(begin + 74 chunks + commit), so send the chunks with a small gap between
them — 20 ms is the SDK client's default and puts a full upload at about
three seconds.

Wait for each chunk's reply and keep the pacing interval between requests.
A fragmented request counts once. Stop immediately if a chunk fails.

## Failure reasons

The upload calls fail with `invalidParams` (`-32602`) and a `data.reason`:

| Reason | Meaning | What to do |
| --- | --- | --- |
| `badSize` | The size is not 17, 33 or 65. | Fix the cube size. |
| `badHash` | The hash is not 64 lowercase hex characters. | Lowercase it and check the length. |
| `badChunk` | The chunk is not base64, is empty, has the wrong length, or holds a value outside `0…1`. | Fix the data, then start again from `begin`. |
| `outOfOrder` | The chunk index is negative or is not the next one expected. | Number chunks 0, 1, 2 … and wait for each reply. |
| `unknownUpload` | No open upload has this `uploadId`, or a cached commit names a payload the host does not hold. | Start again from `begin`. |
| `incompleteUpload` | `commit` arrived before every chunk. | Send every chunk before committing. |
| `hashMismatch` | The received bytes do not match `sha256`. | Hash exactly the bytes you send. |

A LUT that needs PatternSpace Pro fails with `notAuthorized` (`-32009`) and
`reason: "requiresPro"`.

## Checking the result

The LUT is in use only when `calibrationLUT.state` is `active` and
`calibrationLUT.checksum` equals the `sha256` you sent. `commit` without
`"apply": true` stores the LUT without applying it. `device.status` reports the
same object, so check it again before profiling.

The LUT takes full-range `0…1` input and gives full-range `0…1` output, and is
applied to patch values before any range scaling. To send your own codes
through it, add `"rangeScaling": "none"` to each patch (see
[Protocol.md](Protocol.md#values-bit-depth-and-range-scaling)).

## Worked example: a 17³ ramp

This is the example in full, with the real bytes.

The LUT is a 17³ ramp: red runs 0…1 across the first axis, green across the
second, blue across the third, each with 17 steps. The first samples are
therefore:

| Sample | r | g | b | Bytes (little-endian) |
| --- | --- | --- | --- | --- |
| 0 | 0 | 0 | 0 | `00 00 00 00 00 00 00 00 00 00 00 00` |
| 1 | 1/16 | 0 | 0 | `00 00 80 3d 00 00 00 00 00 00 00 00` |
| 2 | 2/16 | 0 | 0 | `00 00 00 3e 00 00 00 00 00 00 00 00` |

The payload is 58,956 bytes, split into 2 chunks: 45,000 bytes and 13,956
bytes. 45,000 bytes is 3,750 whole samples, so the split falls on a sample
boundary.

The payload's SHA-256 is:

```text
aeafdd92a6160e27c03e803c91e96cd59bdd71c98beb819fb12bf7c4ccc73074
```

**1. Begin.**

```json
{
  "jsonrpc": "2.0",
  "id": 30,
  "method": "calibration.beginLUTUpload",
  "params": {
    "size": 17,
    "sha256": "aeafdd92a6160e27c03e803c91e96cd59bdd71c98beb819fb12bf7c4ccc73074"
  }
}
```

```json
{
  "jsonrpc": "2.0",
  "id": 30,
  "result": { "cached": false, "uploadId": "5F1C…", "chunkCount": 2, "chunkBytes": 45000 }
}
```

**2. Chunk 0.** The first 24 bytes of the payload are

```text
00 00 00 00 00 00 00 00 00 00 00 00 00 00 80 3d 00 00 00 00 00 00 00 00
```

which base64-encode to `AAAAAAAAAAAAAAAAAACAPQAAAAAAAAAA`. The chunk field
carries 60,000 such characters for the whole chunk.

```json
{
  "jsonrpc": "2.0",
  "id": 31,
  "method": "calibration.uploadLUTChunk",
  "params": { "uploadId": "5F1C…", "index": 0, "data": "AAAAAAAAAAAAAAAAAACAPQAAAAAAAAAA…" }
}
```

```json
{ "jsonrpc": "2.0", "id": 31, "result": { "received": 45000 } }
```

**3. Chunk 1.** The last 13,956 bytes, ending in the blue ramp's top value:

```text
00 00 80 3f 00 00 80 3f 00 00 80 3f
```

**4. Commit.**

```json
{
  "jsonrpc": "2.0",
  "id": 32,
  "method": "calibration.commitLUTUpload",
  "params": {
    "uploadId": "5F1C…",
    "sha256": "aeafdd92a6160e27c03e803c91e96cd59bdd71c98beb819fb12bf7c4ccc73074",
    "name": "ramp.cube",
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
      "name": "ramp.cube",
      "checksum": "aeafdd92a6160e27c03e803c91e96cd59bdd71c98beb819fb12bf7c4ccc73074",
      "blockedReason": null,
      "sdiOutput": "confirmed"
    }
  }
}
```

## Using the SDK client

The SDK client does all of the above. It validates the samples, encodes the
payload, hashes it, splits it into chunks, paces the requests, honours the
host's cache and stops at the first error.

Swift:

```swift
import PatternSpaceSDKClient
import PatternSpaceSDKCore

// 17³ ramp, in .cube order.
let size = 17
let rgb: [Float] = (0..<(3 * size * size * size)).map { Float($0 % 1000) / 1000 }

let status = try await client.calibration.uploadLUT(
    size: size,
    rgb: rgb,
    name: "ramp.cube",
    apply: true,
    progress: { sent, total in print("uploaded \(sent)/\(total)") }
)

print(status.state)      // "active"
print(status.checksum)   // the host's SHA-256 of the stored payload bytes
```

Kotlin:

```kotlin
// 17³ ramp, in .cube order.
val size = 17
val rgb = FloatArray(3 * size * size * size) { it % 1000 / 1000f }

val status = client.calibration.uploadLUT(
    size = size,
    rgb = rgb,
    name = "ramp.cube",
    apply = true,
    progress = { sent, total -> println("uploaded $sent/$total") },
)

println(status.state)      // "active"
println(status.checksum)   // the host's SHA-256 of the stored payload bytes
```

The errors below have the same names in Kotlin, with a capital first letter:
`PatternSpaceClientError.FeatureUnavailable`.

The client reads `capabilities.list` once per connection and throws
`PatternSpaceClientError.featureUnavailable` before sending anything when the
host does not support the upload. After a reconnect it reads the capabilities
again, because the next host may be a different version.

The client also refuses to send a chunk it knows the host cannot accept: a
chunk that is empty, that does not hold whole RGB samples, that carries a
negative index, or that is larger than 45,000 bytes is rejected with
`PatternSpaceClientError.invalidArgument` before anything goes out.
Fragmentation leaves the protocol's raw chunk size unchanged.

A host failure reaches the caller with its reason intact: the error is a
`PSDispatchError` and its `reason` holds the `data.reason` from the wire
(`badHash`, `badChunk`, …). A host that answers something the protocol does not
allow — a `begin` without an upload id, for instance — is reported as
`PatternSpaceClientError.invalidResponse`.

To clear a LUT later:

```swift
let status = try await client.calibration.clearLUT()
```

```kotlin
val status = client.calibration.clearLUT()
```

## Using the raw protocol

An integrator that speaks the protocol directly has to do the encoding
itself. The pieces are:

- float32 little-endian, `.cube` order, red fastest;
- SHA-256 over those bytes, lowercase hex;
- base64 per 45,000-byte chunk;
- one JSON-RPC request per chunk, in index order, with a gap between them.

Any language with a SHA-256 and a base64 implementation can do this. The SDK
clients' `LUTUploadEncoding` ([Swift](../swift/Sources/PatternSpaceSDKClient/LUTUploadEncoding.swift), [Kotlin](../kotlin/sdk-client/src/main/java/com/patternspace/sdk/client/LUTUploadEncoding.kt)) is the reference implementation.
