// Sources/PatternSpaceSDKServer/Dispatch/JSONRPCDispatcher.swift
import Foundation
import PatternSpaceSDKCore

enum JSONRPCRoute: String, CaseIterable {
    case capabilitiesList = "capabilities.list"
    case deviceInfo = "device.info"
    case deviceStatus = "device.status"
    case deviceSignalSnapshot = "device.signalSnapshot"
    case patternList = "pattern.list"
    case patternGet = "pattern.get"
    case patternDisplay = "pattern.display"
    case patternDisplayColor = "pattern.displayColor"
    case patternDisplayPatch = "pattern.displayPatch"
    case patternDisplayProbe = "pattern.displayProbe"
    case patternClear = "pattern.clear"
    case displayList = "display.list"
    case displaySetPeakWhite = "display.setPeakWhite"
    case displayListOutputColorPresets = "display.listOutputColorPresets"
    case displayGetOutputColorPreset = "display.getOutputColorPreset"
    case displaySetOutputColorPreset = "display.setOutputColorPreset"
    case displaySetMeasurementRange = "display.setMeasurementRange"
    case outputBlank = "output.blank"
    case outputResume = "output.resume"
    case calibrationBeginLUTUpload = "calibration.beginLUTUpload"
    case calibrationUploadLUTChunk = "calibration.uploadLUTChunk"
    case calibrationCommitLUTUpload = "calibration.commitLUTUpload"
    case calibrationClearLUT = "calibration.clearLUT"

    var namespace: String {
        rawValue.split(separator: ".", maxSplits: 1).map(String.init)[0]
    }

    var methodName: String {
        rawValue.split(separator: ".", maxSplits: 1).map(String.init)[1]
    }
}

/// Dispatches validated JSON-RPC requests to a `PatternSpaceServerDelegate`.
///
/// This type owns protocol-level request validation, method routing, and
/// JSON-RPC error response construction.
public final class JSONRPCDispatcher: @unchecked Sendable {
    weak var delegate: (any PatternSpaceServerDelegate)?

    /// Creates a dispatcher for a server delegate.
    public init(delegate: any PatternSpaceServerDelegate) {
        self.delegate = delegate
    }

    /// Methods advertised by `capabilities.list`, grouped by namespace.
    public static let routeManifest: [String: [String]] = {
        var manifest: [String: [String]] = [:]
        for route in JSONRPCRoute.allCases {
            manifest[route.namespace, default: []].append(route.methodName)
        }
        return manifest
    }()

    /// Handles one raw JSON-RPC request payload and returns an encoded response.
    ///
    /// - Parameters:
    ///   - data: Raw request payload.
    ///   - context: Server-generated identity of the sending client. Output
    ///     writes forward it to the delegate; read handlers ignore it.
    public func dispatch(_ data: Data, context: OutputRequestContext) async -> Data {
        await dispatchInOrder(data, context: context)
    }

    @RequestOrder func dispatchInOrder(_ data: Data, context: OutputRequestContext) async -> Data {
        // Stage 1: JSON syntax. Any failure → -32700, id is null per spec §5.
        guard let raw = try? JSONDecoder().decode(JSONValue.self, from: data) else {
            return errorResponseNullId(code: .parseError)
        }
        // Stage 2: envelope validation. Errors carry a recovered id when possible.
        guard case .object(let obj) = raw else {
            // Root is array (batch) or scalar.
            return errorResponseNullId(code: .invalidRequest, message: "Batch requests are not supported")
        }
        // Try to recover id for error responses before full validation.
        let recoveredId = extractId(from: obj)
        guard obj["jsonrpc"]?.string == "2.0" else {
            // Use recovered id when available; null only when id is absent/invalid.
            return errorResponseOptional(id: recoveredId, code: .invalidRequest, message: "jsonrpc must be '2.0'")
        }
        guard let method = obj["method"]?.string, !method.isEmpty else {
            return errorResponseOptional(id: recoveredId, code: .invalidRequest, message: "method is required")
        }
        guard let id = recoveredId else {
            // id missing, null, or non-string/int — client notification not supported.
            return errorResponseNullId(code: .invalidRequest, message: "id is required and must not be null")
        }
        if method.hasPrefix("rpc.") {
            return errorResponse(id: id, code: .methodNotFound)
        }
        let params = obj["params"]
        do {
            let result = try await route(method: method, params: params, context: context)
            let response = encode(JSONRPCSuccessResponse(id: id, result: result))
            if method == "device.signalSnapshot", response.count > SignalSnapshotResponse.maximumPayloadBytes {
                return errorResponse(id: id, code: .internalError, message: "Signal snapshot exceeds payload limit")
            }
            return response
        } catch let e as PSDispatchError {
            return errorResponse(id: id, code: e.code, message: e.message, data: e.data)
        } catch {
            return errorResponse(id: id, code: .internalError)
        }
    }

    private func extractId(from obj: [String: JSONValue]) -> JSONRPCId? {
        switch obj["id"] {
        case .string(let s): return .string(s)
        case .int(let i):    return .integer(i)
        default:             return nil   // null, missing, or non-string/int
        }
    }

    // MARK: - Routing

    @RequestOrder private func route(method: String, params: JSONValue?,
                       context: OutputRequestContext) async throws -> JSONValue {
        guard let route = JSONRPCRoute(rawValue: method) else {
            throw PSDispatchError(.methodNotFound)
        }
        switch route {
        case .capabilitiesList: return try await handleCapabilities()
        case .patternDisplay: return try await handleDisplay(params, context: context)
        case .patternDisplayColor: return try await handleDisplayColor(params, context: context)
        case .patternDisplayPatch: return try await handleDisplayPatch(params, context: context)
        case .patternClear: return try await handleClear(context: context)
        case .patternList: return try await handleList(params)
        case .patternGet: return try await handleGet(params)
        case .deviceInfo: return try await handleDeviceInfo()
        case .deviceStatus: return try await handleDeviceStatus()
        case .deviceSignalSnapshot: return try await handleSignalSnapshot(params, context: context)
        case .patternDisplayProbe: return try await handleSignalProbe(params, context: context)
        case .displayList: return try await handleDisplayList()
        case .displaySetPeakWhite: return try await handleSetPeakWhite(params)
        case .displayListOutputColorPresets: return try await handleListOutputColorPresets(params)
        case .displayGetOutputColorPreset: return try await handleGetOutputColorPreset(params)
        case .displaySetOutputColorPreset: return try await handleSetOutputColorPreset(params)
        case .displaySetMeasurementRange: return try await handleSetMeasurementRange(params)
        case .outputBlank: return try await handleOutputBlank(params, context: context)
        case .outputResume: return try await handleOutputResume(params, context: context)
        case .calibrationBeginLUTUpload: return try await handleBeginLUTUpload(params, context: context)
        case .calibrationUploadLUTChunk: return try await handleUploadLUTChunk(params, context: context)
        case .calibrationCommitLUTUpload: return try await handleCommitLUTUpload(params, context: context)
        case .calibrationClearLUT: return try await handleClearLUT(params, context: context)
        }
    }

    // MARK: - Write handlers

    func requireSourceActive() throws {
        guard delegate?.isSourceActive == true else { throw PSDispatchError(.sourceNotActive) }
    }

    @RequestOrder private func handleDisplay(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        guard let id = params?.object?["patternId"]?.string else {
            throw PSDispatchError(.invalidParams, message: "patternId (string) is required")
        }
        try InputValidator.validatePatternId(id)
        try requireSourceActive()
        try await delegate?.displayPattern(id: id, context: context)
        return .object(["patternId": .string(id)])
    }

    @RequestOrder private func handleDisplayColor(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        guard let r = obj["r"]?.number, let g = obj["g"]?.number, let b = obj["b"]?.number,
              let bdInt = obj["bitDepth"]?.int else {
            throw PSDispatchError(.invalidParams, message: "r, g, b (numbers) and bitDepth (int) are required")
        }
        try InputValidator.validateColor(r: r, g: g, b: b)
        try InputValidator.validateBitDepth(bdInt)
        let bitDepth = BitDepth(rawValue: bdInt)!
        let rangeScaling = try InputValidator.rangeScaling(params)
        try requireRangeScalingSupport(rangeScaling)
        try requireSourceActive()
        if let size = obj["size"]?.number {
            let rect = try InputValidator.rectangleForCenteredPatch(sizePercent: size)
            let patch = PatchParams(
                background: PSColor(r: 0, g: 0, b: 0),
                rectangles: [PatchRectangle(color: PSColor(r: r, g: g, b: b), rectangle: rect)],
                bitDepth: bitDepth,
                rangeScaling: rangeScaling
            )
            try await delegate?.displayPatch(patch, context: context)
        } else if delegate?.supportsRangeScalingControl == true {
            try await delegate?.displayColor(PSColor(r: r, g: g, b: b), bitDepth: bitDepth,
                                             rangeScaling: rangeScaling, context: context)
        } else {
            // Not through the default of the method above: it is bound to no actor, so Swift would run
            // it on its thread pool, where two colors can swap places.
            try await delegate?.displayColor(PSColor(r: r, g: g, b: b), bitDepth: bitDepth, context: context)
        }
        return try patternResult(rangeScaling)
    }

    @RequestOrder private func handleDisplayPatch(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        let patch = try InputValidator.patch(params)
        try requireRangeScalingSupport(patch.rangeScaling)
        try requireSourceActive()
        try await delegate?.displayPatch(patch, context: context)
        return try patternResult(patch.rangeScaling)
    }

    /// Refuses an unscaled request on a host that would scale it anyway.
    func requireRangeScalingSupport(_ rangeScaling: RangeScaling?) throws {
        guard rangeScaling == .unscaled, delegate?.supportsRangeScalingControl != true else { return }
        throw PSDispatchError(.invalidParams, message: "this host cannot show unscaled values",
                              data: .object(["reason": .string("rangeScalingUnsupported")]))
    }

    /// The result of a pattern call: it confirms `rangeScaling` when the request carried it.
    func patternResult(_ rangeScaling: RangeScaling?) throws -> JSONValue {
        guard let rangeScaling else { return .object([:]) }
        return try encodeToJSONValue(RangeScalingResult(rangeScaling: rangeScaling))
    }

    @RequestOrder private func handleClear(context: OutputRequestContext) async throws -> JSONValue {
        try requireSourceActive()
        try await delegate?.clearDisplay(context: context)
        return .object([:])
    }

    // MARK: - Output handlers

    /// Output methods take no params: accept absent, `{}` or `[]` only.
    func requireNoParams(_ params: JSONValue?) throws {
        switch params {
        case nil: return
        case .object(let object) where object.isEmpty: return
        case .array(let array) where array.isEmpty: return
        default: throw PSDispatchError(.invalidParams, message: "params must be absent, {} or []")
        }
    }

    @RequestOrder private func handleOutputBlank(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        try requireNoParams(params)
        try requireSourceActive()
        guard let status = try await delegate?.blankOutput(context: context) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(status)
    }

    @RequestOrder private func handleOutputResume(_ params: JSONValue?, context: OutputRequestContext) async throws -> JSONValue {
        try requireNoParams(params)
        try requireSourceActive()
        guard let status = try await delegate?.resumeOutput(context: context) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(status)
    }

    // MARK: - Read handlers

    @RequestOrder private func handleList(_ params: JSONValue?) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        let category    = obj["category"]?.string
        let subcategory = obj["subcategory"]?.string
        let patterns = try await delegate?.listPatterns(category: category, subcategory: subcategory) ?? []
        let items: [JSONValue] = patterns.map { p in
            .object(["id": .string(p.id), "name": .string(p.name),
                     "category": .string(p.category), "subcategory": .string(p.subcategory)])
        }
        return .object(["patterns": .array(items)])
    }

    @RequestOrder private func handleGet(_ params: JSONValue?) async throws -> JSONValue {
        guard let id = params?.object?["patternId"]?.string else {
            throw PSDispatchError(.invalidParams, message: "patternId (string) is required")
        }
        try InputValidator.validatePatternId(id)
        guard let p = try await delegate?.getPattern(id: id) else {
            throw PSDispatchError(.patternNotFound, data: .object(["patternId": .string(id)]))
        }
        return .object(["id": .string(p.id), "name": .string(p.name),
                         "category": .string(p.category), "subcategory": .string(p.subcategory)])
    }

    @RequestOrder private func handleDeviceInfo() async throws -> JSONValue {
        guard let info = try await delegate?.deviceInfo() else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(info)
    }

    @RequestOrder private func handleDeviceStatus() async throws -> JSONValue {
        guard let status = try await delegate?.deviceStatus() else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(status)
    }

    @RequestOrder private func handleCapabilities() async throws -> JSONValue {
        guard let capabilities = try await delegate?.capabilities() else {
            throw PSDispatchError(.internalError)
        }
        return try filteredSignalCapabilities(capabilities)
    }

    // MARK: - Display handlers

    @RequestOrder private func handleDisplayList() async throws -> JSONValue {
        let result = try await delegate?.listDisplays()
            ?? DisplayListResult(platform: .macOS, selectedDisplayId: nil, displays: [])
        return try encodeToJSONValue(result)
    }

    @RequestOrder private func handleSetPeakWhite(_ params: JSONValue?) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        guard let displayId = obj["displayId"]?.string, !displayId.isEmpty else {
            throw PSDispatchError(.invalidParams, message: "displayId (string) is required")
        }
        guard let peakWhite = obj["peakWhite"]?.number else {
            throw PSDispatchError(.invalidParams, message: "peakWhite (number) is required")
        }
        try InputValidator.validatePeakWhite(peakWhite)
        guard let display = try await delegate?.setPeakWhite(SetPeakWhiteParams(displayId: displayId, peakWhite: peakWhite)) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(display)
    }

    @RequestOrder private func handleListOutputColorPresets(_ params: JSONValue?) async throws -> JSONValue {
        guard let displayId = params?.object?["displayId"]?.string, !displayId.isEmpty else {
            throw PSDispatchError(.invalidParams, message: "displayId (string) is required")
        }
        guard let result = try await delegate?.listOutputColorPresets(displayId: displayId) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(result)
    }

    @RequestOrder private func handleGetOutputColorPreset(_ params: JSONValue?) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        guard let displayId = obj["displayId"]?.string, !displayId.isEmpty else {
            throw PSDispatchError(.invalidParams, message: "displayId (string) is required")
        }
        guard let presetId = obj["presetId"]?.string, !presetId.isEmpty else {
            throw PSDispatchError(.invalidParams, message: "presetId (string) is required")
        }
        guard let result = try await delegate?.getOutputColorPreset(
            GetOutputColorPresetParams(
                displayId: displayId,
                presetId: OutputColorPresetID(rawValue: presetId)
            )
        ) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(result)
    }

    @RequestOrder private func handleSetOutputColorPreset(_ params: JSONValue?) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        guard let displayId = obj["displayId"]?.string, !displayId.isEmpty else {
            throw PSDispatchError(.invalidParams, message: "displayId (string) is required")
        }
        guard let presetId = obj["presetId"]?.string, !presetId.isEmpty else {
            throw PSDispatchError(.invalidParams, message: "presetId (string) is required")
        }
        guard let result = try await delegate?.setOutputColorPreset(
            SetOutputColorPresetParams(
                displayId: displayId,
                presetId: OutputColorPresetID(rawValue: presetId)
            )
        ) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(result)
    }

    @RequestOrder private func handleSetMeasurementRange(_ params: JSONValue?) async throws -> JSONValue {
        let obj = params?.object ?? [:]
        guard let displayId = obj["displayId"]?.string, !displayId.isEmpty else {
            throw PSDispatchError(.invalidParams, message: "displayId (string) is required")
        }
        guard let measurementRange = obj["measurementRange"]?.string,
              !measurementRange.isEmpty else {
            throw PSDispatchError(
                .invalidParams,
                message: "measurementRange (string) is required"
            )
        }
        guard let result = try await delegate?.setMeasurementRange(
            SetMeasurementRangeParams(
                displayId: displayId,
                measurementRange: OutputColorPresetMeasurementRange(
                    rawValue: measurementRange
                )
            )
        ) else {
            throw PSDispatchError(.internalError)
        }
        return try encodeToJSONValue(result)
    }

    // MARK: - Helpers

    private func errorResponse(id: JSONRPCId, code: PSErrorCode,
                                message: String? = nil, data: JSONValue? = nil) -> Data {
        let payload = JSONRPCErrorPayload(code: code.rawValue,
                                          message: message ?? code.defaultMessage,
                                          data: data)
        return encode(JSONRPCErrorResponse(id: id, error: payload))
    }

    // Uses id when recoverable; falls back to null id only when id is absent/invalid.
    private func errorResponseOptional(id: JSONRPCId?, code: PSErrorCode, message: String? = nil) -> Data {
        if let id { return errorResponse(id: id, code: code, message: message) }
        return errorResponseNullId(code: code, message: message)
    }

    // Used only when id truly cannot be recovered (batch root, JSON syntax error, missing/null id).
    private func errorResponseNullId(code: PSErrorCode, message: String? = nil) -> Data {
        struct NullIdError: Encodable {
            let jsonrpc = "2.0"; let id: JSONValue = .null; let error: JSONRPCErrorPayload
        }
        let payload = JSONRPCErrorPayload(code: code.rawValue, message: message ?? code.defaultMessage)
        return encode(NullIdError(error: payload))
    }

    private func encode<T: Encodable>(_ value: T) -> Data {
        (try? JSONEncoder().encode(value)) ?? Data()
    }

    func encodeToJSONValue<T: Encodable>(_ value: T) throws -> JSONValue {
        let data = try JSONEncoder().encode(value)
        return try JSONDecoder().decode(JSONValue.self, from: data)
    }
}
