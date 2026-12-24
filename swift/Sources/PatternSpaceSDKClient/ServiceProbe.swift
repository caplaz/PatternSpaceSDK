import Foundation
import Network
import PatternSpaceSDKCore

/// Discovery must never perform a WebSocket upgrade. A successful upgrade
/// claims the controller session and may evict another client.
enum ServiceProbe {
    private static let maximumResponseBytes = 8_192

    static func verify(_ result: NWBrowser.Result) async -> VerifiedPatternSpaceService? {
        guard !Task.isCancelled,
              case .service(let name, _, _, let interface) = result.endpoint,
              case .bonjour(let txt) = result.metadata,
              let id = advertisedID(txt.dictionary),
              let service = await ResolvedService.resolve(result.endpoint),
              service.instanceID == id,
              let port = NWEndpoint.Port(rawValue: service.port) else { return nil }

        let endpoint = NWEndpoint.hostPort(host: .name(service.hostname + ".", interface), port: port)
        return await request(name: name, service: service, endpoint: endpoint)
    }

    static func advertisedID(_ txt: [String: String]) -> UUID? {
        guard txt["discoveryVersion"] == "1", let value = txt["instanceID"] else { return nil }
        return UUID(uuidString: value)
    }

    static func request(
        name: String, service: ResolvedService, endpoint: NWEndpoint
    ) async -> VerifiedPatternSpaceService? {
        guard !Task.isCancelled, ResolvedService.isLocalHost(service.hostname) else { return nil }
        let connection = NWConnection(to: endpoint, using: .tcp)
        let (replies, result) = AsyncStream<VerifiedPatternSpaceService>.makeStream(bufferingPolicy: .bufferingNewest(1))
        connection.stateUpdateHandler = { [weak connection] state in
            switch state {
            case .ready:
                guard let connection,
                      case .hostPort(let host, let port) = connection.currentPath?.remoteEndpoint,
                      port.rawValue == service.port, let ip = numericAddress(host) else {
                    return result.finish()
                }
                let request = "GET \(PatternSpaceHealth.path) HTTP/1.1\r\n" +
                    "Host: \(service.hostname):\(service.port)\r\nConnection: close\r\n\r\n"
                connection.send(content: Data(request.utf8), completion: .contentProcessed { error in
                    if error != nil { result.finish() }
                })
                // The health endpoint closes after one response. Read across TCP
                // segments until EOF or the first byte beyond the size bound.
                let limit = maximumResponseBytes + 1
                connection.receive(minimumIncompleteLength: limit, maximumLength: limit) { data, _, _, error in
                    defer { result.finish() }
                    guard error == nil, let data,
                          let health = decode(data, expectedID: service.instanceID) else { return }
                    result.yield(VerifiedPatternSpaceService(
                        name: name, hostname: service.hostname, ipAddress: ip, port: service.port, health: health
                    ))
                }
            case .failed, .cancelled: result.finish()
            default: break
            }
        }
        let timeout = Task {
            try await Task.sleep(for: .seconds(2))
            result.finish()
        }
        defer {
            timeout.cancel()
            connection.cancel()
        }
        connection.start(queue: .global(qos: .utility))
        for await address in replies where !Task.isCancelled { return address }
        return nil
    }

    static func numericAddress(_ host: NWEndpoint.Host) -> String? {
        switch host {
        case .ipv4(let value):
            return String(value.debugDescription.prefix { $0 != "%" })
        case .ipv6(let value):
            let address = value.debugDescription
            return value.isLinkLocal ? address : String(address.prefix { $0 != "%" })
        default: return nil
        }
    }

    static func decode(_ data: Data, expectedID: UUID) -> PatternSpaceHealth? {
        guard data.count <= maximumResponseBytes,
              let split = data.range(of: Data("\r\n\r\n".utf8)),
              let header = String(data: data[..<split.lowerBound], encoding: .utf8) else { return nil }
        let lines = header.components(separatedBy: "\r\n")
        guard lines.first == "HTTP/1.1 200 OK" else { return nil }
        var fields: [String: String] = [:]
        for line in lines.dropFirst() {
            guard let colon = line.firstIndex(of: ":") else { return nil }
            let key = line[..<colon].lowercased()
            guard !key.isEmpty, fields[key] == nil else { return nil }
            fields[key] = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
        }
        let body = data[split.upperBound...]
        guard fields["transfer-encoding"] == nil, fields["content-length"] == String(body.count),
              fields["content-type"]?.lowercased().split(separator: ";").first == "application/json",
              let health = try? JSONDecoder().decode(PatternSpaceHealth.self, from: body),
              health.isCompatible, health.instanceID == expectedID else { return nil }
        return health
    }
}
