import Foundation
import PatternSpaceSDKClient
import PatternSpaceSDKCore
import PatternSpaceSDKServer
import Testing

/// Requires a multicast-capable interface and local network permission.
struct LiveDiscoveryTests {
    @Test(.enabled(if: ProcessInfo.processInfo.environment["PATTERNSPACE_LIVE_DISCOVERY"] == "1"))
    func verifiedArrivalAndDeparture() async throws {
        let server = PatternSpaceServer(token: nil, delegate: MockDelegate()) { _ in
            fatalError("Discovery opened a controller session")
        }
        defer { server.stop() }
        let name = "Discovery-" + UUID().uuidString
        let stream = PatternSpaceDiscovery().verifiedServices(excluding: nil)
        try server.start(port: 28_796, deviceName: name)
        try await withThrowingTaskGroup(of: Bool.self) { group in
            group.addTask {
                var found = false
                for try await snapshot in stream {
                    if let host = snapshot.first(where: { $0.name == name }) {
                        #expect(host.id == PatternSpaceHealth.localInstanceID)
                        #expect(host.port == 28_796)
                        #expect(!host.health.authRequired)
                        #expect(host.hostname.hasSuffix(".local"))
                        found = true
                        server.stop()
                    } else if found {
                        return true
                    }
                }
                return false
            }
            group.addTask {
                try await Task.sleep(for: .seconds(12))
                return false
            }
            defer { group.cancelAll() }
            let success = try await group.next()
            #expect(success == true)
        }
    }
}
