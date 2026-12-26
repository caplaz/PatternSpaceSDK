import Foundation
import PatternSpaceSDKCore

/// Client namespace for `pattern.*` JSON-RPC methods.
public final class PatternNamespace: Sendable {
    private let session: JSONRPCSession
    private let transport: WebSocketTransport

    init(session: JSONRPCSession, transport: WebSocketTransport) {
        self.session = session
        self.transport = transport
    }

    /// Displays a pattern by protocol identifier.
    ///
    /// - Parameter id: Pattern identifier returned by `list` or `get`.
    public func display(id: String) async throws {
        struct Params: Encodable { let patternId: String }
        _ = try await session.send(method: "pattern.display",
                                   params: Params(patternId: id),
                                   via: transport)
    }

    /// Displays a solid color, optionally as a centered area patch.
    ///
    /// When `size` is omitted, the color fills the whole display. When `size`
    /// is provided, it represents the percentage of screen area to cover, using
    /// the same area-based convention as CalMAN. For example, `size: 10`
    /// displays a centered square covering 10% of the screen area.
    ///
    /// Pass `rangeScaling: .unscaled` to have the values used as output codes,
    /// with no range scaling. It needs `features.rangeScalingControl`.
    public func displayColor(_ color: PSColor, bitDepth: BitDepth, size: Double? = nil,
                             rangeScaling: RangeScaling? = nil) async throws {
        struct Params: Encodable {
            let r: Double; let g: Double; let b: Double; let bitDepth: Int; let size: Double?
            let rangeScaling: RangeScaling?
        }
        try await sendPattern(
            method: "pattern.displayColor",
            params: Params(r: color.r, g: color.g, b: color.b, bitDepth: bitDepth.rawValue, size: size,
                           rangeScaling: rangeScaling),
            rangeScaling: rangeScaling
        )
    }

    /// Displays one or more normalized rectangles over a shared background.
    ///
    /// Rectangles use normalized display coordinates, where `0...1` maps to
    /// the current active display area.
    public func displayPatch(background: PSColor,
                             rectangles: [PatchRectangle],
                             bitDepth: BitDepth,
                             rangeScaling: RangeScaling? = nil) async throws {
        struct ColorParams: Encodable { let r: Double; let g: Double; let b: Double }
        struct WireRectangleParams: Encodable {
            let color: ColorParams
            let x: Double
            let y: Double
            let width: Double
            let height: Double
        }
        struct Params: Encodable {
            let background: ColorParams
            let rectangles: [WireRectangleParams]
            let bitDepth: Int
            let rangeScaling: RangeScaling?
        }

        try await sendPattern(
            method: "pattern.displayPatch",
            params: Params(
                background: ColorParams(r: background.r, g: background.g, b: background.b),
                rectangles: rectangles.map {
                    WireRectangleParams(
                        color: ColorParams(r: $0.color.r, g: $0.color.g, b: $0.color.b),
                        x: $0.x,
                        y: $0.y,
                        width: $0.width,
                        height: $0.height
                    )
                },
                bitDepth: bitDepth.rawValue,
                rangeScaling: rangeScaling
            ),
            rangeScaling: rangeScaling
        )
    }

    /// Explicit guarded diagnostic sample; success retains the host's normal admission contract.
    /// This method never falls back to displayPatch. Check the signalProbe capability first.
    /// Cancellation cannot recall an already submitted sample, and after a timeout the outcome is unknown.
    public func displayProbe(_ params: SignalProbeParams) async throws {
        guard SignalProbeParams.isValidGuard(params.expectedContextGuard) else {
            throw PSDispatchError(.invalidParams, message: "Malformed expectedContextGuard")
        }
        try await sendPattern(method: "pattern.displayProbe", params: params,
                              rangeScaling: params.patch.rangeScaling)
    }

    /// Clears the current JSON protocol pattern from the display.
    public func clear() async throws {
        struct Params: Encodable {}
        _ = try await session.send(method: "pattern.clear", params: Params(), via: transport)
    }

    /// Lists available patterns, optionally filtered by category.
    public func list(category: String? = nil, subcategory: String? = nil) async throws -> [PatternInfo] {
        struct Params: Encodable { let category: String?; let subcategory: String? }
        struct Response: Decodable { let patterns: [PatternInfo] }

        let result = try await session.send(
            method: "pattern.list",
            params: Params(category: category, subcategory: subcategory),
            via: transport
        )
        let data = try JSONEncoder().encode(result)
        return try JSONDecoder().decode(Response.self, from: data).patterns
    }

    /// Returns metadata for one pattern.
    public func get(id: String) async throws -> PatternInfo {
        struct Params: Encodable { let patternId: String }
        let result = try await session.send(method: "pattern.get",
                                            params: Params(patternId: id),
                                            via: transport)
        let data = try JSONEncoder().encode(result)
        return try JSONDecoder().decode(PatternInfo.self, from: data)
    }

    /// Sends a pattern call. An unscaled request goes only to a host that says it
    /// honours the field (an older host would ignore it and scale), and counts as
    /// shown only when the reply confirms it.
    private func sendPattern<Params: Encodable>(method: String, params: Params,
                                                rangeScaling: RangeScaling?) async throws {
        if rangeScaling == .unscaled {
            let capabilities = try await session.cachedCapabilities(via: transport)
            guard capabilities.features.rangeScalingControl == true else {
                throw PatternSpaceClientError.featureUnavailable("rangeScalingControl")
            }
        }
        let result = try await session.send(method: method, params: params, via: transport)
        if rangeScaling == .unscaled,
           result.object?["rangeScaling"]?.string != RangeScaling.unscaled.rawValue {
            throw PatternSpaceClientError.invalidResponse("the host did not confirm unscaled output")
        }
    }
}
