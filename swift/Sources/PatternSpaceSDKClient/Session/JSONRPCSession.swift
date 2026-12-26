import Foundation
import PatternSpaceSDKCore

final class JSONRPCSession: @unchecked Sendable {
    /// A request awaiting its response. `generation` is the transport socket
    /// generation it was written to; nil until the transport accepts it.
    private struct Pending {
        let continuation: CheckedContinuation<(result: JSONValue, generation: UInt64), Error>
        var generation: UInt64?
        /// Ends the wait when the host stays silent.
        let timeout: Task<Void, Never>
    }

    private var pending: [String: Pending] = [:]
    private let lock = NSLock()
    private var cachedCapabilities: CapabilitiesResult?
    /// The capabilities fetch in flight, so concurrent feature checks read `capabilities.list`
    /// once between them.
    private var capabilityFetch: (id: UUID, task: Task<CapabilitiesResult, Error>)?
    /// The newest socket generation that has ended. A capabilities answer belongs to the socket
    /// it came from, so an answer from a socket that has since ended is not cached.
    private var lastEndedGeneration: UInt64 = 0
    var onNotification: ((String, JSONValue?) -> Void)?
    private let callTimeout: TimeInterval

    init(callTimeout: TimeInterval = 30) {
        self.callTimeout = callTimeout
    }

    /// Returns the host's capabilities, fetching them once per connection.
    ///
    /// The feature checks in the client namespaces use this, so a client that
    /// asks about several features still reads `capabilities.list` once. The
    /// cache belongs to the connection: after a reconnect the next host may be
    /// a different version, so its capabilities are read again.
    func cachedCapabilities(via transport: WebSocketTransport) async throws -> CapabilitiesResult {
        if let cached = lock.withLock({ cachedCapabilities }) { return cached }
        let fetch = lock.withLock { () -> Task<CapabilitiesResult, Error> in
            if let existing = capabilityFetch { return existing.task }
            let id = UUID()
            let task = Task { [weak self] () throws -> CapabilitiesResult in
                guard let self else { throw PatternSpaceClientError.disconnected }
                defer { self.clearCapabilityFetch(id) }
                let (result, generation) = try await self.sendReportingGeneration(
                    method: "capabilities.list", params: EmptyParams(), via: transport)
                let decoded = try JSONDecoder().decode(CapabilitiesResult.self,
                                                       from: JSONEncoder().encode(result))
                let stored = self.lock.withLock { () -> Bool in
                    // The socket the answer came from has to be the newest one: a host that
                    // ended before the answer arrived cannot vouch for the next connection.
                    guard generation > self.lastEndedGeneration else { return false }
                    self.cachedCapabilities = decoded
                    return true
                }
                guard stored else { throw PatternSpaceClientError.disconnected }
                return decoded
            }
            capabilityFetch = (id, task)
            return task
        }
        return try await fetch.value
    }

    /// Drops the cached capabilities when the connection ends.
    ///
    /// The next host may be a different version, so the next feature check reads
    /// `capabilities.list` again instead of trusting the old answer.
    ///
    /// - Parameter endedGeneration: The socket generation that ended, when the caller knows it.
    func invalidateCapabilities(endedGeneration: UInt64? = nil) {
        lock.withLock {
            if let endedGeneration {
                lastEndedGeneration = max(lastEndedGeneration, endedGeneration)
            }
            cachedCapabilities = nil
            capabilityFetch = nil
        }
    }

    /// Clears the in-flight fetch, unless a newer one has taken its place.
    private func clearCapabilityFetch(_ id: UUID) {
        lock.withLock {
            if capabilityFetch?.id == id { capabilityFetch = nil }
        }
    }

    func send<P: Encodable>(method: String, params: P, via transport: WebSocketTransport) async throws -> JSONValue {
        try await sendReportingGeneration(method: method, params: params, via: transport).result
    }

    /// Sends a request and reports the socket generation it was written to.
    ///
    /// The generation says which connection carried the answer, which matters for the
    /// capabilities: they belong to the host that answered, not to the client.
    func sendReportingGeneration<P: Encodable>(method: String, params: P, via transport: WebSocketTransport) async throws -> (result: JSONValue, generation: UInt64) {
        let id = UUID().uuidString
        let request = OutgoingRequest(id: id, method: method, params: params)
        // "/" is left unescaped: base64 LUT chunks can be mostly slashes, and "\/" would push
        // a chunk past the server's message limit.
        let encoder = JSONEncoder()
        encoder.outputFormatting = .withoutEscapingSlashes
        let data = try encoder.encode(request)

        return try await withCheckedThrowingContinuation { continuation in
            // The lock keeps a very short time limit from ending before the entry is stored.
            lock.withLock {
                pending[id] = Pending(continuation: continuation, timeout: Task { [weak self, callTimeout] in
                    try? await Task.sleep(for: .seconds(callTimeout))
                    guard !Task.isCancelled else { return }
                    self?.timeOut(id: id, method: method, via: transport)
                })
            }
            // Runs on the transport queue, before the write and before any
            // response or disconnect of that generation can be delivered.
            transport.send(data) { [weak self] generation in
                guard let self else { return }
                guard let generation else {
                    self.takePending(id)?.continuation.resume(throwing: PatternSpaceClientError.disconnected)
                    return
                }
                self.lock.withLock { self.pending[id]?.generation = generation }
            }
        }
    }

    /// Removes a request, so that only the caller can settle it.
    private func takePending(_ id: String) -> Pending? {
        let entry = lock.withLock { pending.removeValue(forKey: id) }
        entry?.timeout.cancel()
        return entry
    }

    /// Fails a request without an answer, and its connection: a host that stays silent once may be gone.
    private func timeOut(id: String, method: String, via transport: WebSocketTransport) {
        guard let entry = takePending(id) else { return }
        let error = PatternSpaceClientError.timedOut(method)
        entry.continuation.resume(throwing: error)
        if let generation = entry.generation { transport.fail(generation: generation, error) }
    }

    func receive(data: Data) {
        guard let envelope = try? JSONDecoder().decode(JSONValue.self, from: data),
              let object = envelope.object else { return }

        if let method = object["method"]?.string, object["id"] == nil {
            onNotification?(method, object["params"])
            return
        }

        guard let id = object["id"]?.string, let entry = takePending(id) else { return }

        if let result = object["result"] {
            entry.continuation.resume(returning: (result, entry.generation ?? 0))
        } else if let errorObject = object["error"]?.object,
                  let code = errorObject["code"]?.int,
                  let message = errorObject["message"]?.string {
            // The host's `data` carries the failure's reason (`badHash`, `badChunk`, …), so it
            // has to survive the trip to the caller.
            let error = PSDispatchError(PSErrorCode(rawValue: code) ?? .internalError,
                                        message: message,
                                        data: errorObject["data"])
            entry.continuation.resume(throwing: error)
        } else {
            entry.continuation.resume(throwing: PatternSpaceClientError.invalidResponse(
                "the answer has neither a result nor an error"))
        }
    }

    /// Fails only the requests written to socket `generation`; requests of
    /// other generations, or not yet accepted by the transport, are untouched.
    func failPending(generation: UInt64, with error: Error) {
        let ids = lock.withLock { pending.filter { $0.value.generation == generation }.map(\.key) }
        ids.compactMap(takePending).forEach { $0.continuation.resume(throwing: error) }
    }
}

private struct OutgoingRequest<P: Encodable>: Encodable {
    let jsonrpc = "2.0"
    let id: String
    let method: String
    let params: P
}

/// Parameters for a method that takes none.
struct EmptyParams: Encodable {}
