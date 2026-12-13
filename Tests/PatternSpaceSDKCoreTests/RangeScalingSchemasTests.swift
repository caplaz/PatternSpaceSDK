// Tests/PatternSpaceSDKCoreTests/RangeScalingSchemasTests.swift
import Foundation
import Testing
import PatternSpaceSDKCore

@Suite struct RangeScalingSchemasTests {
    private let black = PSColor(r: 0, g: 0, b: 0)

    @Test func wireValuesAreOutputAndNone() {
        #expect(RangeScaling.allCases.map(\.rawValue) == ["output", "none"])
    }

    @Test func patchParamsOmitTheFieldUnlessSet() throws {
        let patch = PatchParams(background: black, rectangles: [], bitDepth: .ten)
        let json = String(decoding: try JSONEncoder().encode(patch), as: UTF8.self)
        #expect(!json.contains("rangeScaling"))
    }

    @Test func patchParamsRoundTripTheField() throws {
        let patch = PatchParams(background: black, rectangles: [], bitDepth: .ten,
                                rangeScaling: .unscaled)
        let decoded = try JSONDecoder().decode(PatchParams.self, from: JSONEncoder().encode(patch))
        #expect(decoded == patch)
        #expect(decoded.rangeScaling == .unscaled)
    }

    @Test func signalProbeParamsCarryTheField() throws {
        let patch = PatchParams(background: black, rectangles: [], bitDepth: .ten,
                                rangeScaling: .unscaled)
        let params = SignalProbeParams(patch: patch, expectedContextGuard: "guard")
        let decoded = try JSONDecoder().decode(SignalProbeParams.self,
                                               from: JSONEncoder().encode(params))
        #expect(decoded.patch.rangeScaling == .unscaled)
    }
}
