import Foundation
import PatternSpaceSDKCore

let red = PSColor(r: 1, g: 0.5, b: 0)
let rectangle = PatchRectangle(color: red, x: 0.25, y: 0.25, width: 0.5, height: 0.5)
let resolution = Resolution(width: 3840, height: 2160)
let output = OutputStatus(owner: .jsonClient, ownerConnected: true, blankRequester: .colourSpace, blanked: .remote,
                          blankPending: true, failure: .outputUnknown, idleBlankSeconds: 300, epoch: "epoch-1",
                          revision: 9_007_199_254_740_993)
let lut = CalibrationLUTStatus(state: "blocked", name: "Rec.709", checksum: "abc", blockedReason: "hdr",
                               sdiOutput: "active")
let panel = PanelChangeNotice(from: "sdr", to: "hdr10")
let features = CapabilityFeatures(events: true, displayInventory: true, peakWhiteControl: true,
                                  outputColorPresets: true, measurementRange: true, catalogPatterns: true,
                                  customICCBuilder: false, httpBridge: false)
let app = AppMetadata(name: "PatternSpace", version: "3.0.0", build: "42")

func display(full: Bool) -> DisplayEntry {
    DisplayEntry(id: "main", name: "Main", selected: true, connection: .builtIn, resolution: resolution,
                 refreshRate: full ? 60 : nil, colorSpaceName: full ? "Display P3" : nil,
                 cgColorSpaceName: full ? "kCGColorSpaceDisplayP3" : nil, maximumPotentialEDR: 4,
                 maximumCurrentEDR: 2, peakWhite: 1.5, effectivePeakWhite: 1.5,
                 peakWhiteRange: PeakWhiteRange(maximum: 4), supportsPeakWhiteControl: true,
                 displayProfileResolved: full ? true : nil, outputColorPresetId: full ? .hdrBT2020PQ : nil,
                 selectedMeasurementRange: full ? .legal : nil,
                 supportedOutputColorPresetIds: full ? [.deviceNative, "vendor.new"] : [],
                 outputColorPresetImplementationStatus: full ? "native" : nil)
}

func presetConfig(full: Bool) -> OutputColorPresetConfig {
    OutputColorPresetConfig(
        id: .hdrP3D65PQ, label: "HDR", group: "hdr", family: .hdrReference, gamut: .p3D65, whitePoint: .d65,
        transfer: .pqSt2084, dynamicRange: .hdr, toneMapping: .none, inputEncoding: .pqSt2084,
        implementationStatus: .native, supported: true, requiresPro: true,
        unsupportedReason: full ? "headroom" : nil, layerColorSpace: full ? "itur_2100_PQ" : nil,
        edrHeadroomRequired: full ? 4 : nil, edrHeadroomPotential: full ? 16 : nil,
        edrHeadroomCurrent: full ? 8 : nil, edrHeadroomReference: full ? 5 : nil,
        referenceWhiteNits: full ? 100 : nil, referenceWhiteNitsSource: full ? "system" : nil,
        peakLuminanceNits: full ? 1600 : nil, clipOnsetNits: full ? 1000 : nil, clipOnsetPQSignal: full ? 0.75 : nil)
}

func writeModels() throws {
    try write("pattern-info", PatternInfo(id: "p", name: "Red", category: "Color", subcategory: "Solid"))
    try write("patch-params.minimal", PatchParams(background: red, rectangles: [rectangle], bitDepth: .ten))
    try write("patch-params.full", PatchParams(background: red, rectangles: [rectangle, rectangle],
                                               bitDepth: .sixteen, rangeScaling: .unscaled))
    try write("range-scaling-result", RangeScalingResult(rangeScaling: .output))
    try write("output-status.minimal", OutputStatus(owner: .none, ownerConnected: false, blankRequester: nil,
                                                    blanked: nil, blankPending: false, failure: nil,
                                                    idleBlankSeconds: nil, epoch: "epoch-1", revision: 0))
    try write("output-status.full", output)
    try write("output-enums", [
        "owners": PSOutputOwner.allCases.map(\.rawValue),
        "blankReasons": PSOutputBlankReason.allCases.map(\.rawValue),
        "failures": PSOutputFailure.allCases.map(\.rawValue)
    ])
    try write("device-info", DeviceInfo(name: "TV", resolution: resolution, colorFormat: "RGB", bitDepth: 10,
                                        hdrMode: "HDR10", refreshRate: 60, outputRange: "full"))
    try write("device-status.minimal", DeviceStatus(currentPatternId: nil, sourceActive: false))
    try write("device-status.full", DeviceStatus(
        currentPatternId: "p", sourceActive: true, selectedSource: "json", selectedDisplayId: "main",
        displayProfileResolved: true, authRequired: true, connectedClientCount: 1, appVersion: "3.0.0",
        buildNumber: "42", sdkVersion: "1.6.0", protocolVersion: "1.4", outputColorPresetId: .sdrReferenceSRGB,
        selectedMeasurementRange: .full, outputColorPresetImplementationStatus: "native", edrHeadroomPotential: 16,
        edrHeadroomCurrent: 8, edrHeadroomReference: 5, referenceWhiteNits: 100, referenceWhiteNitsSource: "system",
        clipOnsetNits: 1000, clipOnsetPQSignal: 0.75, output: output, calibrationLUT: lut, panelChange: panel))
    for full in [false, true] {
        let suffix = full ? "full" : "minimal"
        try write("device-snapshot.\(suffix)", DeviceSnapshot(
            name: "TV", resolution: resolution, colorFormat: "RGB", bitDepth: 10, hdrMode: "SDR", refreshRate: 60,
            outputRange: "full", currentPatternId: full ? "p" : nil, sourceActive: true, output: full ? output : nil,
            calibrationLUT: full ? lut : nil, panelChange: full ? panel : nil))
        try write("connection-ready.\(suffix)", ConnectionReadyParams(
            protocolVersion: "1.4", name: "TV", resolution: resolution, colorFormat: "RGB", bitDepth: 10,
            hdrMode: "SDR", refreshRate: 60, outputRange: "full", currentPatternId: full ? "p" : nil,
            sourceActive: true, authenticated: true, output: full ? output : nil))
        try write("display-list.\(suffix)", DisplayListResult(platform: .tvOS, selectedDisplayId: full ? "main" : nil,
                                                              displays: full ? [display(full: true)] : []))
        try write("display-entry.\(suffix)", display(full: full))
        try write("capabilities.\(suffix)", CapabilitiesResult(
            protocolVersion: "1.4", app: app, sdkVersion: "1.6.0", platform: .macOS, authRequired: true,
            namespaces: ["pattern": ["display", "clear"]],
            features: full ? CapabilityFeatures(
                events: true, displayInventory: true, peakWhiteControl: true, outputColorPresets: true,
                measurementRange: true, catalogPatterns: true, customICCBuilder: true, httpBridge: true,
                signalSnapshot: true, signalProbe: false, rangeScalingControl: true, calibrationLUTUpload: true)
                : features,
            outputBlank: full ? true : nil))
        try write("output-color-preset-list.\(suffix)", OutputColorPresetList(
            displayId: "main", selectedPresetId: full ? .deviceNative : nil, scope: .host,
            catalogRevision: full ? "2026-06-17.1" : "",
            presets: [OutputColorPresetSummary(
                id: "vendor.new", label: "New", group: "device", family: .device, supported: false, requiresPro: false,
                implementationStatus: .unsupported, unsupportedReason: full ? "headroom" : nil)]))
        try write("get-output-color-preset-result.\(suffix)", GetOutputColorPresetResult(
            displayId: "main", catalogRevision: "r1", preset: presetConfig(full: full)))
        try write("set-output-color-preset-result.\(suffix)", SetOutputColorPresetResult(
            scope: .host, selectedPresetId: .deviceNative, selectedDisplayId: full ? "main" : nil,
            display: display(full: full)))
        try write("set-measurement-range-result.\(suffix)", SetMeasurementRangeResult(
            scope: .host, selectedMeasurementRange: .legal, selectedDisplayId: full ? "main" : nil,
            display: display(full: full)))
        try write("calibration-lut-status-result.\(suffix)", CalibrationLUTStatusResult(
            calibrationLUT: full ? lut : CalibrationLUTStatus(state: "none", name: nil, checksum: nil,
                                                              blockedReason: nil)))
        try write("begin-lut-upload-result.\(suffix)", BeginLUTUploadResult(
            cached: !full, uploadId: full ? "u1" : nil, chunkCount: full ? 2 : nil, chunkBytes: full ? 45_000 : nil))
        try write("commit-lut-upload-params.\(suffix)", CommitLUTUploadParams(
            uploadId: full ? "u1" : nil, sha256: "abc", name: full ? "Rec.709" : nil, apply: full ? false : nil))
    }
    try write("set-peak-white-params", SetPeakWhiteParams(displayId: "main", peakWhite: 2.5))
    try write("get-output-color-preset-params", GetOutputColorPresetParams(displayId: "main", presetId: .linearHDRP3D65))
    try write("set-output-color-preset-params", SetOutputColorPresetParams(displayId: "main", presetId: .managedSRGB))
    try write("set-measurement-range-params", SetMeasurementRangeParams(displayId: "main", measurementRange: .full))
    try write("begin-lut-upload-params", BeginLUTUploadParams(size: 17, sha256: "abc"))
    try write("upload-lut-chunk-params", UploadLUTChunkParams(uploadId: "u1", index: 1, data: "AAAA//8="))
    try write("upload-lut-chunk-result", UploadLUTChunkResult(received: 1))

    // `localInstanceID` changes on every launch, so this value is decoded from fixed text.
    let health = #"{"service":"PatternSpace","discoveryVersion":1,"instanceID":"0A1B2C3D-0000-4000-8000-ABCDEF012345","#
        + #""platform":"macOS","protocolVersion":"1.4","authRequired":true}"#
    try write("health", JSONDecoder().decode(PatternSpaceHealth.self, from: Data(health.utf8)))
}
