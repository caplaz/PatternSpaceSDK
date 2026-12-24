import Foundation
import PatternSpaceSDKCore

final class JSONRPCSession: @unchecked Sendable {
    /// A request awaiting its response. `generation` is the transport socket
    /// generation it was written to; nil until the transport accepts it.
    private struct Pending {
        let continuation: CheckedContinuation<(result: JSONValue, generation: UInt64), Error>
        var generation: UInt64?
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
            lock.lock()
            pending[id] = Pending(continuation: continuation)
            lock.unlock()
            // Runs on the transport queue, before the write and before any
            // response or disconnect of that generation can be delivered.
            transport.send(data) { [weak self] generation in
                guard let self else { return }
                self.lock.lock()
                guard let generation else {
                    let rejected = self.pending.removeValue(forKey: id)
                    self.lock.unlock()
                    rejected?.continuation.resume(throwing: PatternSpaceClientError.disconnected)
                    return
                }
                self.pending[id]?.generation = generation
                self.lock.unlock()
            }
        }
    }

    func receive(data: Data) {
        guard let envelope = try? JSONDecoder().decode(JSONValue.self, from: data),
              let object = envelope.object else { return }

        if let method = object["method"]?.string, object["id"] == nil {
            onNotification?(method, object["params"])
            return
        }

        guard let id = object["id"]?.string else { return }
        lock.lock()
        let entry = pending.removeValue(forKey: id)
        let continuation = entry?.continuation
        let generation = entry?.generation ?? 0
        lock.unlock()

        if let result = object["result"] {
            continuation?.resume(returning: (result, generation))
        } else if let errorObject = object["error"]?.object,
                  let code = errorObject["code"]?.int,
                  let message = errorObject["message"]?.string {
            // The host's `data` carries the failure's reason (`badHash`, `badChunk`, …), so it
            // has to survive the trip to the caller.
            let error = PSDispatchError(PSErrorCode(rawValue: code) ?? .internalError,
                                        message: message,
                                        data: errorObject["data"])
            continuation?.resume(throwing: error)
        }
    }

    /// Fails only the requests written to socket `generation`; requests of
    /// other generations, or not yet accepted by the transport, are untouched.
    func failPending(generation: UInt64, with error: Error) {
        lock.lock()
        let ids = pending.filter { $0.value.generation == generation }.map(\.key)
        let failed = ids.compactMap { pending.removeValue(forKey: $0)?.continuation }
        lock.unlock()
        failed.forEach { $0.resume(throwing: error) }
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
