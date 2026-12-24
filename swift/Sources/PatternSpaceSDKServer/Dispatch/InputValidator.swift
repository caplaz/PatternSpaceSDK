// Sources/PatternSpaceSDKServer/Dispatch/InputValidator.swift
import Foundation
import PatternSpaceSDKCore

/// Validation helpers shared by JSON-RPC dispatch handlers.
public enum InputValidator {
    /// Maximum number of rectangles accepted by `pattern.displayPatch`.
    public static let maxPatchRectangles = 64

    /// Validates normalized RGB color components.
    public static func validateColor(r: Double, g: Double, b: Double) throws {
        guard r.isFinite, g.isFinite, b.isFinite else {
            throw PSDispatchError(.invalidParams, message: "r, g, b must be finite numbers")
        }
        guard (0.0...1.0).contains(r), (0.0...1.0).contains(g), (0.0...1.0).contains(b) else {
            throw PSDispatchError(.invalidParams, message: "r, g, b must be in [0.0, 1.0]")
        }
    }

    /// Validates that an integer maps to a supported `BitDepth`.
    public static func validateBitDepth(_ value: Int) throws {
        guard BitDepth(rawValue: value) != nil else {
            throw PSDispatchError(.invalidBitDepth)
        }
    }

    /// Validates a rectangle in normalized display coordinates.
    public static func validateRectangle(x: Double, y: Double, width: Double, height: Double) throws {
        guard x.isFinite, y.isFinite, width.isFinite, height.isFinite else {
            throw PSDispatchError(.invalidParams, message: "x, y, width, height must be finite numbers")
        }
        guard width > 0, height > 0 else {
            throw PSDispatchError(.invalidParams, message: "width and height must be > 0")
        }
        guard x >= 0, y >= 0, x + width <= 1.0, y + height <= 1.0 else {
            throw PSDispatchError(.invalidParams, message: "rectangle coordinates must fit within normalized display space")
        }
    }

    /// Validates the number of rectangles in a patch request.
    public static func validateRectangleCount(_ count: Int) throws {
        guard count > 0 else {
            throw PSDispatchError(.invalidParams, message: "rectangles must not be empty")
        }
        guard count <= maxPatchRectangles else {
            throw PSDispatchError(.invalidParams, message: "rectangles must contain at most \(maxPatchRectangles) items")
        }
    }

    /// Converts a CalMAN-style area percentage into a centered square patch.
    ///
    /// `nil` means 100% of the screen. A value of `10` produces a centered
    /// square whose area covers 10% of the display.
    public static func rectangleForCenteredPatch(sizePercent: Double?) throws -> NormalizedRectangle {
        let size = sizePercent ?? 100
        guard size.isFinite else {
            throw PSDispatchError(.invalidParams, message: "size must be a finite number")
        }
        guard size > 0, size <= 100 else {
            throw PSDispatchError(.invalidParams, message: "size must be in (0, 100]")
        }
        let side = (size / 100).squareRoot()
        let origin = (1 - side) / 2
        return NormalizedRectangle(x: origin, y: origin, width: side, height: side)
    }

    /// Validates that a pattern identifier is present.
    public static func validatePatternId(_ id: String) throws {
        guard !id.isEmpty else {
            throw PSDispatchError(.invalidParams, message: "patternId must not be empty")
        }
    }

    /// Validates that a peak-white EDR value is a finite number.
    public static func validatePeakWhite(_ value: Double) throws {
        guard value.isFinite else {
            throw PSDispatchError(.invalidParams, message: "peakWhite must be a finite number")
        }
    }

    // MARK: - Calibration LUT upload

    /// Validates a calibration LUT cube size.
    ///
    /// The protocol accepts 17, 33 and 65 samples per edge.
    public static func lutSize(_ value: Int) throws -> Int {
        guard CalibrationLUTLimits.sizes.contains(value) else {
            throw lutError(reason: "badSize", message: "size must be one of \(CalibrationLUTLimits.sizes)")
        }
        return value
    }

    /// Validates a SHA-256 digest of the LUT payload.
    ///
    /// The protocol carries lowercase hex only, so an uppercase digest is
    /// rejected rather than silently normalised.
    public static func lowercaseSHA256(_ value: String) throws -> String {
        let bytes = Array(value.utf8)
        let isLowercaseHex = bytes.count == 64 && bytes.allSatisfy { byte in
            (UInt8(ascii: "0")...UInt8(ascii: "9")).contains(byte)
                || (UInt8(ascii: "a")...UInt8(ascii: "f")).contains(byte)
        }
        guard isLowercaseHex else {
            throw lutError(reason: "badHash", message: "sha256 must be 64 lowercase hex characters")
        }
        return value
    }

    /// Decodes and validates one uploaded LUT chunk.
    ///
    /// A chunk carries whole RGB samples, so its decoded length is a multiple of
    /// 12 bytes, it must fit inside a single WebSocket frame, and every sample is
    /// a finite number in `0...1`.
    public static func lutChunk(base64: String) throws -> Data {
        guard let data = Data(base64Encoded: base64), !data.isEmpty else {
            throw lutError(reason: "badChunk", message: "data must be base64")
        }
        guard data.count % 12 == 0 else {
            throw lutError(reason: "badChunk", message: "data must hold whole RGB samples")
        }
        guard data.count <= CalibrationLUTLimits.chunkBytes else {
            throw lutError(reason: "badChunk", message: "data must not exceed \(CalibrationLUTLimits.chunkBytes) bytes")
        }
        let samplesInRange = data.withUnsafeBytes { bytes in
            stride(from: 0, to: bytes.count, by: 4).allSatisfy { offset in
                let bits = UInt32(littleEndian: bytes.loadUnaligned(fromByteOffset: offset, as: UInt32.self))
                // A range check is false for NaN as well as for infinities.
                return (0...1).contains(Float(bitPattern: bits))
            }
        }
        guard samplesInRange else {
            throw lutError(reason: "badChunk", message: "samples must be finite numbers in 0...1")
        }
        return data
    }

    /// Builds the `invalidParams` error the calibration LUT calls report.
    private static func lutError(reason: String, message: String) -> PSDispatchError {
        PSDispatchError(.invalidParams, message: message, data: .object(["reason": .string(reason)]))
    }
}
