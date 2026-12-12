import Foundation
import PatternSpaceSDKCore

/// Client namespace for `output.*` JSON-RPC methods.
///
/// Check `CapabilitiesResult.outputBlank` before calling: hosts without blank
/// support reply with `methodNotFound`.
public final class OutputNamespace: Sendable {
    private let session: JSONRPCSession
    private let transport: WebSocketTransport

    init(session: JSONRPCSession, transport: WebSocketTransport) {
        self.session = session
        self.transport = transport
    }

    /// Blanks the host output and returns the resulting status.
    ///
    /// Returns once the blank is confirmed, or with the current status when a
    /// newer output superseded it. Throws `PSDispatchError` with
    /// `outputNotConfirmed` when the blank failed or output state is unknown.
    public func blank() async throws -> OutputStatus {
        try await send(method: "output.blank")
    }

    /// Cancels a pending or active blank and returns the resulting status.
    ///
    /// Resume is a no-op when not blanked. Throws `PSDispatchError` with
    /// `outputNotConfirmed` when output state is unknown.
    public func resume() async throws -> OutputStatus {
        try await send(method: "output.resume")
    }

    /// Whether the host can put client values on SDI without legal-range encoding.
    ///
    /// The host's capabilities are read once per client.
    public func isSDICodeMappingSupported() async throws -> Bool {
        let capabilities = try await session.cachedCapabilities(via: transport)
        return capabilities.features.sdiDirectCodes == true
    }

    /// Switches the connection between standard legal-range encoding and direct
    /// SDI codes (`output.setSDICodeMapping`).
    ///
    /// The mapping applies to the current connection only. Throws
    /// `PatternSpaceClientError.featureUnavailable` on a host without the
    /// feature.
    public func setSDICodeMapping(_ mapping: SDICodeMapping) async throws -> SDICodeMapping {
        guard try await isSDICodeMappingSupported() else {
            throw PatternSpaceClientError.featureUnavailable("sdiDirectCodes")
        }
        do {
            let result = try await session.send(
                method: "output.setSDICodeMapping",
                params: SetSDICodeMappingParams(mapping: mapping),
                via: transport)
            let decoded = try JSONDecoder().decode(SetSDICodeMappingResult.self,
                                                   from: JSONEncoder().encode(result))
            return decoded.mapping
        } catch let error as PSDispatchError where error.code == .methodNotFound {
            throw PatternSpaceClientError.featureUnavailable("sdiDirectCodes")
        }
    }

    private func send(method: String) async throws -> OutputStatus {
        struct Params: Encodable {}
        let result = try await session.send(method: method, params: Params(), via: transport)
        let data = try JSONEncoder().encode(result)
        return try JSONDecoder().decode(OutputStatus.self, from: data)
    }
}
