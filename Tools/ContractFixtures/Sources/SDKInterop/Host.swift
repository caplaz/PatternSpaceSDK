import Foundation
import PatternSpaceSDKClient
import PatternSpaceSDKCore
import PatternSpaceSDKServer

/// Accepts only what the interop client is supposed to send.
final class Host: PatternSpaceServerDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private var upload = Data()
    private var revision: UInt64 = 0

    var isSourceActive: Bool { true }
    var supportsRangeScalingControl: Bool { true }

    private func expect(_ condition: Bool, _ what: String) throws {
        if !condition { throw PSDispatchError(.invalidParams, message: "interop host: \(what)") }
    }

    func displayPattern(id: String, context: OutputRequestContext) async throws {}

    func displayColor(_ color: PSColor, bitDepth: BitDepth, context: OutputRequestContext) async throws {
        try expect(false, "the range scaling was lost")
    }

    func displayColor(_ color: PSColor, bitDepth: BitDepth, rangeScaling: RangeScaling?,
                      context: OutputRequestContext) async throws {
        try expect(color == mixed && bitDepth == .ten && rangeScaling == .unscaled, "\(color) \(String(describing: rangeScaling))")
    }

    func displayPatch(_ params: PatchParams, context: OutputRequestContext) async throws {
        try expect(params == PatchParams(background: black, rectangles: [square], bitDepth: .ten), "\(params)")
    }

    func clearDisplay(context: OutputRequestContext) async throws {}
    func blankOutput(context: OutputRequestContext) async throws -> OutputStatus { output(blanked: .remote) }
    func resumeOutput(context: OutputRequestContext) async throws -> OutputStatus { output(blanked: nil) }

    private func output(blanked: PSOutputBlankReason?) -> OutputStatus {
        let revision = lock.withLock { () -> UInt64 in self.revision += 1; return self.revision }
        return OutputStatus(owner: .jsonClient, ownerConnected: true, blankRequester: blanked == nil ? nil : .jsonClient,
                            blanked: blanked, blankPending: false, failure: nil, idleBlankSeconds: nil,
                            epoch: "interop", revision: revision)
    }

    func listPatterns(category: String?, subcategory: String?) async throws -> [PatternInfo] { [] }
    func getPattern(id: String) async throws -> PatternInfo { throw PSDispatchError(.patternNotFound) }

    func deviceInfo() async throws -> DeviceInfo {
        DeviceInfo(name: "Swift", resolution: Resolution(width: 1920, height: 1080), colorFormat: "RGB", bitDepth: 10,
                   hdrMode: "SDR", refreshRate: 60, outputRange: "full")
    }

    func deviceStatus() async throws -> DeviceStatus { DeviceStatus(currentPatternId: nil, sourceActive: true) }

    func capabilities() async throws -> CapabilitiesResult {
        CapabilitiesResult(
            protocolVersion: PatternSpaceProtocolMetadata.protocolVersion,
            app: AppMetadata(name: "interop", version: "1", build: "1"),
            sdkVersion: PatternSpaceProtocolMetadata.sdkVersion, platform: .macOS, authRequired: true,
            namespaces: JSONRPCDispatcher.routeManifest,
            features: CapabilityFeatures(
                events: true, displayInventory: true, peakWhiteControl: false, outputColorPresets: false,
                measurementRange: false, catalogPatterns: false, customICCBuilder: false, httpBridge: false,
                rangeScalingControl: true, calibrationLUTUpload: true),
            outputBlank: true)
    }

    func listDisplays() async throws -> DisplayListResult {
        DisplayListResult(platform: .macOS, selectedDisplayId: nil, displays: [])
    }

    func setPeakWhite(_ params: SetPeakWhiteParams) async throws -> DisplayEntry { throw PSDispatchError(.displayNotFound) }

    func beginLUTUpload(_ params: BeginLUTUploadParams, context: OutputRequestContext) async throws -> BeginLUTUploadResult {
        lock.withLock { upload = Data() }
        return BeginLUTUploadResult(cached: false, uploadId: "upload", chunkCount: CalibrationLUTLimits.chunkCount(size: params.size),
                                    chunkBytes: CalibrationLUTLimits.chunkBytes)
    }

    func uploadLUTChunk(_ params: UploadLUTChunkParams, context: OutputRequestContext) async throws -> UploadLUTChunkResult {
        guard let chunk = Data(base64Encoded: params.data) else { throw PSDispatchError(.invalidParams) }
        return UploadLUTChunkResult(received: lock.withLock { upload.append(chunk); return upload.count })
    }

    func commitLUTUpload(_ params: CommitLUTUploadParams, context: OutputRequestContext) async throws -> CalibrationLUTStatusResult {
        let hash = LUTUploadEncoding.sha256Hex(lock.withLock { upload })
        let expected = LUTUploadEncoding.sha256Hex(try LUTUploadEncoding.payload(rgb: cube, size: 17))
        try expect(hash == expected && hash == params.sha256 && params.uploadId == "upload" && params.apply == true, "the LUT arrived damaged")
        return CalibrationLUTStatusResult(calibrationLUT: CalibrationLUTStatus(state: "active", name: params.name, checksum: hash, blockedReason: nil))
    }
}
