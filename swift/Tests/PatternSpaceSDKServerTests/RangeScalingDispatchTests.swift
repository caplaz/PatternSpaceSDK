// Tests/PatternSpaceSDKServerTests/RangeScalingDispatchTests.swift
import Foundation
import Testing
@testable import PatternSpaceSDKServer
import PatternSpaceSDKCore

@Suite struct RangeScalingDispatchTests {
    private let context = OutputRequestContext(clientID: UUID())
    private let color = #""r":1,"g":1,"b":1,"bitDepth":10"#
    private let patch = #""background":{"r":0,"g":0,"b":0},"rectangles":[{"color":{"r":1,"g":1,"b":1},"x":0,"y":0,"width":1,"height":1}],"bitDepth":10"#

    private func send(_ method: String, _ params: String, to host: MockDelegate) async throws -> [String: JSONValue] {
        let request = #"{"jsonrpc":"2.0","id":1,"method":"\#(method)","params":{\#(params)}}"#
        let data = await JSONRPCDispatcher(delegate: host).dispatch(Data(request.utf8), context: context)
        return try #require(try JSONDecoder().decode(JSONValue.self, from: data).object)
    }

    private func supportingHost() -> MockDelegate {
        let host = MockDelegate()
        host.supportsRangeScalingControl = true
        host.supportsSignalProbe = true
        return host
    }

    private func reason(_ response: [String: JSONValue]) -> String? {
        response["error"]?.object?["data"]?.object?["reason"]?.string
    }

    private func echoed(_ response: [String: JSONValue]) -> String? {
        response["result"]?.object?["rangeScaling"]?.string
    }

    @Test func fullFieldColorPassesTheFieldToTheHostAndEchoesIt() async throws {
        let host = supportingHost()
        let response = try await send("pattern.displayColor", color + #","rangeScaling":"none""#, to: host)
        #expect(echoed(response) == "none")
        #expect(host.displayedColorScaling == .unscaled)
    }

    @Test func sizedColorPassesTheFieldInThePatch() async throws {
        let host = supportingHost()
        let response = try await send("pattern.displayColor", color + #","size":10,"rangeScaling":"none""#, to: host)
        #expect(echoed(response) == "none")
        #expect(host.displayedPatch?.rangeScaling == .unscaled)
    }

    @Test func patchPassesTheFieldToTheHostAndEchoesIt() async throws {
        let host = supportingHost()
        let response = try await send("pattern.displayPatch", patch + #","rangeScaling":"none""#, to: host)
        #expect(echoed(response) == "none")
        #expect(host.displayedPatch?.rangeScaling == .unscaled)
    }

    @Test func probePassesTheFieldToTheHostAndEchoesIt() async throws {
        let host = supportingHost()
        let response = try await send("pattern.displayProbe",
                                      patch + #","rangeScaling":"none","expectedContextGuard":"g""#, to: host)
        #expect(echoed(response) == "none")
        #expect(host.signalProbeParams?.patch.rangeScaling == .unscaled)
    }

    @Test func requestsWithoutTheFieldKeepTheEmptyResult() async throws {
        let host = supportingHost()
        let response = try await send("pattern.displayPatch", patch, to: host)
        #expect(response["result"] == .object([:]))
        #expect(host.displayedPatch?.rangeScaling == nil)
    }

    @Test(arguments: ["pattern.displayColor", "pattern.displayPatch"])
    func hostWithoutSupportRejectsUnscaledInsteadOfScalingSilently(method: String) async throws {
        let host = MockDelegate()
        let body = method == "pattern.displayColor" ? color : patch
        let response = try await send(method, body + #","rangeScaling":"none""#, to: host)
        #expect(reason(response) == "rangeScalingUnsupported")
        #expect(host.displayedColor == nil)
        #expect(host.displayedPatch == nil)
    }

    @Test func hostWithoutSupportStillAcceptsOutputScaling() async throws {
        let host = MockDelegate()
        let response = try await send("pattern.displayColor", color + #","rangeScaling":"output""#, to: host)
        #expect(echoed(response) == "output")
        #expect(host.displayedColor != nil)
    }

    @Test(arguments: [#""full""#, "1", "true"])
    func malformedFieldIsRejected(value: String) async throws {
        let host = supportingHost()
        let response = try await send("pattern.displayColor", color + ",\"rangeScaling\":\(value)", to: host)
        #expect(reason(response) == "badRangeScaling")
        #expect(host.displayedColor == nil)
    }

    @Test func nullFieldCountsAsAbsent() async throws {
        let host = supportingHost()
        let response = try await send("pattern.displayColor", color + #","rangeScaling":null"#, to: host)
        #expect(response["result"] == .object([:]))
    }

    @Test(arguments: [true, false])
    func capabilityFlagFollowsTheHost(supported: Bool) async throws {
        let host = MockDelegate()
        host.supportsRangeScalingControl = supported
        let features = host.capabilitiesResult.features
        host.capabilitiesResult = CapabilitiesResult(
            protocolVersion: host.capabilitiesResult.protocolVersion,
            app: host.capabilitiesResult.app,
            sdkVersion: host.capabilitiesResult.sdkVersion,
            platform: host.capabilitiesResult.platform,
            authRequired: host.capabilitiesResult.authRequired,
            namespaces: host.capabilitiesResult.namespaces,
            features: CapabilityFeatures(
                events: features.events, displayInventory: features.displayInventory,
                peakWhiteControl: features.peakWhiteControl,
                outputColorPresets: features.outputColorPresets,
                measurementRange: features.measurementRange,
                catalogPatterns: features.catalogPatterns,
                customICCBuilder: features.customICCBuilder, httpBridge: features.httpBridge,
                rangeScalingControl: true),
            outputBlank: host.capabilitiesResult.outputBlank)
        let response = try await send("capabilities.list", "", to: host)
        let flag = response["result"]?.object?["features"]?.object?["rangeScalingControl"]
        #expect(flag == (supported ? .bool(true) : nil))
    }
}
