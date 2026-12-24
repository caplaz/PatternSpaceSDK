import Foundation
import Network
import PatternSpaceSDKCore
import Testing
@testable import PatternSpaceSDKClient

struct ServiceProbeTests {
    @Test func requiresDiscoveryOptInAndInstanceIdentity() {
        let id = UUID()
        #expect(ServiceProbe.advertisedID(["protocolVersion": "1.4", "authRequired": "false"]) == nil)
        #expect(ServiceProbe.advertisedID(["discoveryVersion": "1", "instanceID": "invalid"]) == nil)
        #expect(ServiceProbe.advertisedID(["discoveryVersion": "2", "instanceID": id.uuidString]) == nil)
        #expect(ServiceProbe.advertisedID(["discoveryVersion": "1", "instanceID": id.uuidString]) == id)
    }

    @Test func onlyLocalDNSHostnamesAreAccepted() {
        #expect(ResolvedService.isLocalHost("Studio-1.local"))
        for host in [".local", "studio..local", "192.0.2.1", "a\r\nb.local", "a:443.local", "a.example"] {
            #expect(!ResolvedService.isLocalHost(host))
        }
    }

    @Test func strictHealthResponseFramingAndMatchingIdentity() throws {
        let health = PatternSpaceHealth(authRequired: true)
        let body = try JSONEncoder().encode(health)
        let good = response(body)
        #expect(ServiceProbe.decode(good, expectedID: health.instanceID) == health)
        #expect(ServiceProbe.decode(good, expectedID: UUID()) == nil)
        let malformed = [
            response(body, status: "400 Bad Request"),
            response(body, extra: "Content-Length: \(body.count)\r\n"),
            response(body, extra: "Transfer-Encoding: chunked\r\n"),
            response(body, extra: "Padding: \(String(repeating: "x", count: 8192))\r\n"),
            response(Data("{}".utf8)),
            good.dropLast(), good + Data([0])
        ]
        for packet in malformed {
            #expect(ServiceProbe.decode(packet, expectedID: health.instanceID) == nil)
        }
        var object = try #require(JSONSerialization.jsonObject(with: body) as? [String: Any])
        for version in ["", "1.", "1.-1", "1.4.0", "other", "2.0"] {
            object["protocolVersion"] = version
            let unsupported = response(try JSONSerialization.data(withJSONObject: object))
            #expect(ServiceProbe.decode(unsupported, expectedID: health.instanceID) == nil)
        }
        object["protocolVersion"] = health.protocolVersion
        object["service"] = "Other"
        let incompatible = response(try JSONSerialization.data(withJSONObject: object))
        #expect(ServiceProbe.decode(incompatible, expectedID: health.instanceID) == nil)
    }

    @Test func loopbackProbeUsesOnlyHealthAndReportsConnectedAddress() async throws {
        let health = PatternSpaceHealth(authRequired: true)
        let reply = response(try JSONEncoder().encode(health))
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        let listener = try NWListener(using: parameters)
        defer { listener.cancel() }
        let queue = DispatchQueue(label: "probe.loopback.test")
        listener.newConnectionHandler = { [weak listener] client in
            client.start(queue: queue)
            guard let port = listener?.port else { return client.cancel() }
            let request = "GET /patternspace/health HTTP/1.1\r\nHost: studio.local:\(port.rawValue)\r\nConnection: close\r\n\r\n"
            client.receive(minimumIncompleteLength: request.utf8.count, maximumLength: 1024) { data, _, _, _ in
                guard data == Data(request.utf8) else { return client.cancel() }
                client.send(content: reply.prefix(12), completion: .idempotent)
                client.send(content: reply.dropFirst(12), contentContext: .finalMessage, isComplete: true,
                            completion: .contentProcessed { _ in client.cancel() })
            }
        }
        listener.start(queue: queue)
        let deadline = ContinuousClock.now + .seconds(3)
        while (listener.port?.rawValue ?? 0) == 0 && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(10))
        }
        let port = try #require(listener.port)
        let service = ResolvedService(hostname: "studio.local", port: port.rawValue, instanceID: health.instanceID)
        let result = await ServiceProbe.request(
            name: "Studio", service: service, endpoint: .hostPort(host: "127.0.0.1", port: port)
        )
        #expect(result?.health == health)
        #expect(result?.ipAddress == "127.0.0.1")
        #expect(result?.port == port.rawValue)
        #expect(result?.hostname == "studio.local")
    }

    private func response(_ body: Data, status: String = "200 OK", extra: String = "") -> Data {
        let header = "HTTP/1.1 \(status)\r\nContent-Type: application/json\r\n" +
            "\(extra)Content-Length: \(body.count)\r\n\r\n"
        return Data(header.utf8) + body
    }
}
