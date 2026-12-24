// Sources/PatternSpaceSDKClient/LUTUploadEncoding.swift
import CryptoKit
import Foundation
import PatternSpaceSDKCore

/// Encoding helpers for the calibration LUT upload protocol.
///
/// A LUT payload is the cube's samples as little-endian Float32 values in
/// `.cube` order (red fastest). The host hashes exactly these bytes, so the
/// client and the host must agree byte for byte.
public enum LUTUploadEncoding {
    /// Encodes a flat RGB sample array as the upload payload.
    ///
    /// The array holds `3 · size³` values in `.cube` order. Every value must
    /// be finite and within `0...1`; anything else is rejected before a byte
    /// is sent.
    public static func payload(rgb: [Float], size: Int) throws -> Data {
        guard CalibrationLUTLimits.sizes.contains(size) else {
            throw LUTUploadError.invalidSize(size)
        }
        let expected = 3 * size * size * size
        guard rgb.count == expected else {
            throw LUTUploadError.invalidSampleCount(expected: expected, actual: rgb.count)
        }
        for value in rgb {
            guard value.isFinite else {
                throw LUTUploadError.notFinite
            }
            guard value >= 0, value <= 1 else {
                throw LUTUploadError.outOfRange(value)
            }
        }
        var data = Data(capacity: expected * 4)
        for value in rgb {
            var littleEndian = value.bitPattern.littleEndian
            withUnsafeBytes(of: &littleEndian) { data.append(contentsOf: $0) }
        }
        return data
    }

    /// Returns the lowercase hex SHA-256 of a payload.
    public static func sha256Hex(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    /// Splits a payload into upload-sized chunks.
    ///
    /// Every chunk but the last is exactly ``CalibrationLUTLimits/chunkBytes``
    /// long, which keeps each chunk's base64 form within the WebSocket message limit.
    public static func chunks(_ payload: Data) -> [Data] {
        guard !payload.isEmpty else { return [] }
        let size = CalibrationLUTLimits.chunkBytes
        var result: [Data] = []
        var offset = payload.startIndex
        while offset < payload.endIndex {
            let end = payload.index(offset, offsetBy: size, limitedBy: payload.endIndex) ?? payload.endIndex
            result.append(payload[offset..<end])
            offset = end
        }
        return result
    }
}

/// Why a LUT payload could not be encoded.
public enum LUTUploadError: Error, Equatable, CustomStringConvertible {
    /// The cube size is not one the protocol accepts.
    case invalidSize(Int)

    /// The sample array does not hold `3 · size³` values.
    case invalidSampleCount(expected: Int, actual: Int)

    /// A sample is NaN or infinite.
    case notFinite

    /// A sample is outside `0...1`.
    case outOfRange(Float)

    public var description: String {
        switch self {
        case .invalidSize(let size):
            return "Unsupported LUT size \(size); expected one of \(CalibrationLUTLimits.sizes)"
        case .invalidSampleCount(let expected, let actual):
            return "Expected \(expected) LUT samples, got \(actual)"
        case .notFinite:
            return "LUT samples must be finite numbers"
        case .outOfRange(let value):
            return "LUT sample \(value) is outside 0...1"
        }
    }
}
