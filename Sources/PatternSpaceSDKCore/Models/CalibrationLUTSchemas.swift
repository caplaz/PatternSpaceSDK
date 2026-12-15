// Sources/PatternSpaceSDKCore/Models/CalibrationLUTSchemas.swift
import Foundation

/// Limits that shape a calibration LUT upload.
///
/// A LUT is a cube of `size³` RGB samples, each sample three Float32 values
/// (red, green, blue). The transfer is little-endian Float32 in `.cube` order
/// (red fastest), so the whole payload is `12 · size³` bytes.
public enum CalibrationLUTLimits: Sendable {
    /// Cube sizes the protocol accepts.
    public static let sizes: [Int] = [17, 33, 65]

    /// Raw bytes per uploaded chunk, excluding base64 expansion.
    ///
    /// The value is a multiple of 12, so every chunk holds whole RGB samples.
    /// Base64 grows it by 4/3, which keeps a chunk inside the server's
    /// 65,536-byte message limit.
    public static let chunkBytes = 45_000

    /// Payload size in bytes for a cube of `size` samples per edge.
    ///
    /// Returns 0 for a size outside ``sizes``.
    public static func totalBytes(size: Int) -> Int {
        guard sizes.contains(size) else { return 0 }
        return 12 * size * size * size
    }

    /// Number of chunks a cube of `size` samples per edge is split into.
    ///
    /// Returns 0 for a size outside ``sizes``.
    public static func chunkCount(size: Int) -> Int {
        let total = totalBytes(size: size)
        guard total > 0 else { return 0 }
        return (total + chunkBytes - 1) / chunkBytes
    }
}

/// Parameters for `calibration.beginLUTUpload`.
public struct BeginLUTUploadParams: Codable, Sendable, Equatable {
    /// Cube size: 17, 33 or 65 samples per edge.
    public let size: Int

    /// Lowercase hex SHA-256 of the little-endian Float32 payload.
    public let sha256: String

    /// Creates begin-upload parameters.
    public init(size: Int, sha256: String) {
        self.size = size
        self.sha256 = sha256
    }
}

/// Result of `calibration.beginLUTUpload`.
///
/// A cached result means the host already holds the payload for that hash and
/// the client may skip straight to `calibration.commitLUTUpload`.
public struct BeginLUTUploadResult: Codable, Sendable, Equatable {
    /// Whether the host already holds this payload.
    public let cached: Bool

    /// Host-minted identifier for the upload session; nil when cached.
    public let uploadId: String?

    /// Number of chunks the host expects; nil when cached.
    public let chunkCount: Int?

    /// Raw bytes per chunk the host expects; nil when cached.
    public let chunkBytes: Int?

    /// Creates a begin-upload result.
    public init(cached: Bool, uploadId: String?, chunkCount: Int?, chunkBytes: Int?) {
        self.cached = cached
        self.uploadId = uploadId
        self.chunkCount = chunkCount
        self.chunkBytes = chunkBytes
    }
}

/// Parameters for `calibration.uploadLUTChunk`.
public struct UploadLUTChunkParams: Codable, Sendable, Equatable {
    /// Identifier returned by `calibration.beginLUTUpload`.
    public let uploadId: String

    /// Zero-based chunk index. Chunks are sent in order.
    public let index: Int

    /// Base64 of the chunk's little-endian Float32 bytes.
    public let data: String

    /// Creates upload-chunk parameters.
    public init(uploadId: String, index: Int, data: String) {
        self.uploadId = uploadId
        self.index = index
        self.data = data
    }
}

/// Result of `calibration.uploadLUTChunk`.
public struct UploadLUTChunkResult: Codable, Sendable, Equatable {
    /// Raw bytes the host has received for this upload so far.
    public let received: Int

    /// Creates an upload-chunk result.
    public init(received: Int) {
        self.received = received
    }
}

/// Parameters for `calibration.commitLUTUpload`.
public struct CommitLUTUploadParams: Codable, Sendable, Equatable {
    /// Identifier returned by `calibration.beginLUTUpload`; omitted for a cached hash.
    public let uploadId: String?

    /// Lowercase hex SHA-256 of the little-endian Float32 payload.
    public let sha256: String

    /// Optional display name for the stored LUT.
    public let name: String?

    /// Whether the host should apply the LUT to patch output immediately.
    public let apply: Bool?

    /// Creates commit-upload parameters.
    public init(uploadId: String?, sha256: String, name: String?, apply: Bool?) {
        self.uploadId = uploadId
        self.sha256 = sha256
        self.name = name
        self.apply = apply
    }
}

/// Result of `calibration.commitLUTUpload` and `calibration.clearLUT`.
public struct CalibrationLUTStatusResult: Codable, Sendable, Equatable {
    /// The host's calibration LUT state after the call.
    public let calibrationLUT: CalibrationLUTStatus

    /// Creates a calibration LUT status result.
    public init(calibrationLUT: CalibrationLUTStatus) {
        self.calibrationLUT = calibrationLUT
    }
}
