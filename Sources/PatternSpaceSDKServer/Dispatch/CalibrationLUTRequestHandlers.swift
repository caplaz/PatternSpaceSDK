// Sources/PatternSpaceSDKServer/Dispatch/CalibrationLUTRequestHandlers.swift
import Foundation
import PatternSpaceSDKCore

/// Handlers for the protocol 1.4 calibration LUT upload methods and the
/// explicit SDI code-mapping switch.
///
/// These calls are connection-scoped configuration, not output writes: they do
/// not require the JSON source to be active. The host owns the per-connection
/// state and validates `context.clientID` against its open connection.
extension JSONRPCDispatcher {

    // MARK: - SDI code mapping

    func handleSetSDICodeMapping(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        guard let raw = obj["mapping"]?.string, let mapping = SDICodeMapping(rawValue: raw) else {
            throw PSDispatchError(.invalidParams, message: "mapping must be 'standard' or 'direct'",
                                  data: .object(["reason": .string("badMapping")]))
        }
        guard let result = try await delegate?.setSDICodeMapping(
            SetSDICodeMappingParams(mapping: mapping), context: context
        ) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(result)
    }

    // MARK: - Calibration LUT upload

    func handleBeginLUTUpload(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        guard let size = obj["size"]?.int else {
            throw PSDispatchError(.invalidParams, message: "size (int) is required")
        }
        guard let sha256 = obj["sha256"]?.string else {
            throw PSDispatchError(.invalidParams, message: "sha256 (string) is required")
        }
        let validSize = try InputValidator.lutSize(size)
        let validHash = try InputValidator.lowercaseSHA256(sha256)
        guard let result = try await delegate?.beginLUTUpload(
            BeginLUTUploadParams(size: validSize, sha256: validHash), context: context
        ) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(result)
    }

    func handleUploadLUTChunk(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        guard let uploadId = obj["uploadId"]?.string else {
            throw PSDispatchError(.invalidParams, message: "uploadId (string) is required")
        }
        guard let index = obj["index"]?.int else {
            throw PSDispatchError(.invalidParams, message: "index (int) is required")
        }
        guard index >= 0 else {
            throw PSDispatchError(.invalidParams, message: "index must not be negative",
                                  data: .object(["reason": .string("outOfOrder")]))
        }
        guard let data = obj["data"]?.string else {
            throw PSDispatchError(.invalidParams, message: "data (string) is required")
        }
        _ = try InputValidator.lutChunk(base64: data)
        guard let result = try await delegate?.uploadLUTChunk(
            UploadLUTChunkParams(uploadId: uploadId, index: index, data: data), context: context
        ) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(result)
    }

    func handleCommitLUTUpload(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        guard let sha256 = obj["sha256"]?.string else {
            throw PSDispatchError(.invalidParams, message: "sha256 (string) is required")
        }
        let validHash = try InputValidator.lowercaseSHA256(sha256)
        // A field that is present but of the wrong type is a malformed request, not an absent
        // field: `"apply": "true"` must not pass for an unset `apply`.
        let uploadId = try optionalString(obj, "uploadId")
        let name = try optionalString(obj, "name")
        let apply = try optionalBool(obj, "apply")
        guard let result = try await delegate?.commitLUTUpload(
            CommitLUTUploadParams(
                uploadId: uploadId,
                sha256: validHash,
                name: name,
                apply: apply
            ),
            context: context
        ) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(result)
    }

    func handleClearLUT(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        try requireNoParams(params)
        guard let result = try await delegate?.clearLUT(context: context) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(result)
    }

    // MARK: - Optional parameters

    /// Reads an optional string parameter.
    ///
    /// A missing field and an explicit `null` are the same thing; a field of the wrong type is
    /// a malformed request.
    private func optionalString(_ obj: [String: JSONValue], _ key: String) throws -> String? {
        guard let value = obj[key], value != .null else { return nil }
        guard let string = value.string else {
            throw PSDispatchError(.invalidParams, message: "\(key) (string) is required when present")
        }
        return string
    }

    /// Reads an optional boolean parameter.
    private func optionalBool(_ obj: [String: JSONValue], _ key: String) throws -> Bool? {
        guard let value = obj[key], value != .null else { return nil }
        guard let bool = value.bool else {
            throw PSDispatchError(.invalidParams, message: "\(key) (bool) is required when present")
        }
        return bool
    }
}
