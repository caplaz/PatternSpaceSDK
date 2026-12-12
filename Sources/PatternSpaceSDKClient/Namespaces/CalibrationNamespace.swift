// Sources/PatternSpaceSDKClient/Namespaces/CalibrationNamespace.swift
import Foundation
import PatternSpaceSDKCore

/// Client namespace for the `calibration.*` JSON-RPC methods.
///
/// The methods are available on hosts that advertise
/// `features.calibrationLUTUpload`. On a host without the feature they throw
/// `PatternSpaceClientError.featureUnavailable` without sending the call.
public final class CalibrationNamespace: Sendable {
    private let session: JSONRPCSession
    private let transport: WebSocketTransport

    init(session: JSONRPCSession, transport: WebSocketTransport) {
        self.session = session
        self.transport = transport
    }

    /// Whether the host accepts calibration LUT uploads.
    ///
    /// The host's capabilities are read once per client.
    public func isUploadSupported() async throws -> Bool {
        let capabilities = try await session.cachedCapabilities(via: transport)
        return capabilities.features.calibrationLUTUpload == true
    }

    /// Opens an upload session for a LUT payload (`calibration.beginLUTUpload`).
    ///
    /// When the host already holds the payload for that hash it answers
    /// `cached: true` and the transfer can be skipped.
    public func beginLUTUpload(size: Int, sha256: String) async throws -> BeginLUTUploadResult {
        try await requireUploadSupport()
        do {
            let result = try await session.send(
                method: "calibration.beginLUTUpload",
                params: BeginLUTUploadParams(size: size, sha256: sha256),
                via: transport)
            let begin = try JSONDecoder().decode(BeginLUTUploadResult.self,
                                                  from: JSONEncoder().encode(result))
            // An upload that is not cached needs an id to send its chunks to. A host that does
            // not send one is not merely old, it is answering something the protocol does not
            // allow.
            guard begin.cached || begin.uploadId != nil else {
                throw PatternSpaceClientError.invalidResponse(
                    "the host began an upload without an upload id")
            }
            return begin
        } catch let error as PSDispatchError where error.code == .methodNotFound {
            throw PatternSpaceClientError.featureUnavailable("calibrationLUTUpload")
        }
    }

    /// Sends one chunk of an open upload (`calibration.uploadLUTChunk`).
    ///
    /// The chunk is checked before it is sent: it must be a non-empty run of
    /// whole RGB samples that fits one WebSocket frame, and its index must
    /// count up from zero.
    ///
    /// Returns the number of bytes the host has received so far.
    public func uploadLUTChunk(uploadId: String, index: Int, data: Data) async throws -> Int {
        try await requireUploadSupport()
        try Self.validateChunk(index: index, data: data)
        do {
            let result = try await session.send(
                method: "calibration.uploadLUTChunk",
                params: UploadLUTChunkParams(uploadId: uploadId, index: index,
                                             data: data.base64EncodedString()),
                via: transport)
            let decoded = try JSONDecoder().decode(UploadLUTChunkResult.self,
                                                   from: JSONEncoder().encode(result))
            return decoded.received
        } catch let error as PSDispatchError where error.code == .methodNotFound {
            throw PatternSpaceClientError.featureUnavailable("calibrationLUTUpload")
        }
    }

    /// Checks a chunk against the protocol's limits.
    ///
    /// A chunk larger than `CalibrationLUTLimits.chunkBytes` would not fit one
    /// frame once base64 and the JSON envelope are added, and the host drops a
    /// fragmented message, so the client refuses it rather than losing the
    /// connection.
    static func validateChunk(index: Int, data: Data) throws {
        guard index >= 0 else {
            throw PatternSpaceClientError.invalidArgument("a chunk index must not be negative")
        }
        guard data.count <= CalibrationLUTLimits.chunkBytes else {
            throw PatternSpaceClientError.invalidArgument(
                "a chunk must not exceed \(CalibrationLUTLimits.chunkBytes) bytes")
        }
        guard !data.isEmpty else {
            throw PatternSpaceClientError.invalidArgument("a chunk must not be empty")
        }
        guard data.count % 12 == 0 else {
            throw PatternSpaceClientError.invalidArgument("a chunk must hold whole RGB samples")
        }
    }

    /// Completes an upload and returns the host's LUT state
    /// (`calibration.commitLUTUpload`).
    ///
    /// Pass no `uploadId` when the host reported the payload as cached.
    public func commitLUTUpload(uploadId: String?, sha256: String, name: String?,
                                apply: Bool) async throws -> CalibrationLUTStatus {
        try await requireUploadSupport()
        do {
            let result = try await session.send(
                method: "calibration.commitLUTUpload",
                params: CommitLUTUploadParams(uploadId: uploadId, sha256: sha256,
                                              name: name, apply: apply),
                via: transport)
            let decoded = try JSONDecoder().decode(CalibrationLUTStatusResult.self,
                                                   from: JSONEncoder().encode(result))
            return decoded.calibrationLUT
        } catch let error as PSDispatchError where error.code == .methodNotFound {
            throw PatternSpaceClientError.featureUnavailable("calibrationLUTUpload")
        }
    }

    /// Removes the active LUT and returns the host's state (`calibration.clearLUT`).
    public func clearLUT() async throws -> CalibrationLUTStatus {
        try await requireUploadSupport()
        do {
            let result = try await session.send(method: "calibration.clearLUT",
                                                params: EmptyParams(), via: transport)
            let decoded = try JSONDecoder().decode(CalibrationLUTStatusResult.self,
                                                   from: JSONEncoder().encode(result))
            return decoded.calibrationLUT
        } catch let error as PSDispatchError where error.code == .methodNotFound {
            throw PatternSpaceClientError.featureUnavailable("calibrationLUTUpload")
        }
    }

    /// Uploads a calibration LUT and returns the host's state.
    ///
    /// The samples are validated and encoded before anything is sent, so a
    /// malformed LUT fails without touching the network. The host's cache is
    /// honoured: when it already holds the payload, the helper commits without
    /// transferring a byte.
    ///
    /// - Parameters:
    ///   - size: Cube size: 17, 33 or 65 samples per edge.
    ///   - rgb: The cube's samples, `3 · size³` values in `.cube` order.
    ///   - name: Optional display name for the stored LUT.
    ///   - apply: Whether the host should apply the LUT to patch output.
    ///   - requestInterval: Minimum gap between upload requests.
    ///   - progress: Called after each chunk with the number sent and the total.
    public func uploadLUT(
        size: Int,
        rgb: [Float],
        name: String?,
        apply: Bool,
        requestInterval: Duration = .milliseconds(20),
        progress: (@Sendable (_ sent: Int, _ total: Int) -> Void)? = nil
    ) async throws -> CalibrationLUTStatus {
        try await uploadLUT(
            size: size, rgb: rgb, name: name, apply: apply,
            requestInterval: requestInterval, progress: progress,
            sleep: { try await Task.sleep(for: $0) })
    }

    /// The upload helper with an injectable sleeper.
    ///
    /// The tests drive the pacing through this overload, so the public API
    /// keeps a single stable shape.
    func uploadLUT(
        size: Int,
        rgb: [Float],
        name: String?,
        apply: Bool,
        requestInterval: Duration,
        progress: (@Sendable (_ sent: Int, _ total: Int) -> Void)?,
        sleep: @Sendable (Duration) async throws -> Void
    ) async throws -> CalibrationLUTStatus {
        let payload = try LUTUploadEncoding.payload(rgb: rgb, size: size)
        let sha256 = LUTUploadEncoding.sha256Hex(payload)

        let begin = try await beginLUTUpload(size: size, sha256: sha256)
        if begin.cached {
            return try await commitLUTUpload(uploadId: nil, sha256: sha256,
                                             name: name, apply: apply)
        }
        guard let uploadId = begin.uploadId else {
            throw PatternSpaceClientError.invalidResponse(
                "the host began an upload without an upload id")
        }

        let chunks = LUTUploadEncoding.chunks(payload)
        for (index, chunk) in chunks.enumerated() {
            _ = try await uploadLUTChunk(uploadId: uploadId, index: index, data: chunk)
            progress?(index + 1, chunks.count)
            if index < chunks.count - 1 {
                try await sleep(requestInterval)
            }
        }
        return try await commitLUTUpload(uploadId: uploadId, sha256: sha256,
                                         name: name, apply: apply)
    }

    private func requireUploadSupport() async throws {
        guard try await isUploadSupported() else {
            throw PatternSpaceClientError.featureUnavailable("calibrationLUTUpload")
        }
    }
}
