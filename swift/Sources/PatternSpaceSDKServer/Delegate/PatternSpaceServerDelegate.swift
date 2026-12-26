// Sources/PatternSpaceSDKServer/Delegate/PatternSpaceServerDelegate.swift
import PatternSpaceSDKCore

/// Server-side integration point implemented by a PatternSpace host app.
///
/// `PatternSpaceServer` receives JSON-RPC requests and forwards validated
/// operations to this delegate. Output-write methods are invoked only while
/// `isSourceActive` is `true`, and always receive the `OutputRequestContext`
/// of the client connection that sent the request. Hosts must validate that
/// context against their current connection before mutating output.
///
/// Requests of one client arrive in the order they were sent when the delegate
/// is bound to an actor, for example with `@MainActor`. A request can arrive
/// while an earlier one is still waiting for its outcome.
public protocol PatternSpaceServerDelegate: AnyObject, Sendable {

    // MARK: Output write — only invoked when isSourceActive == true

    /// Displays an app-provided pattern by protocol identifier.
    func displayPattern(id: String, context: OutputRequestContext) async throws

    /// Displays a full-screen solid color.
    func displayColor(_ color: PSColor, bitDepth: BitDepth,
                      context: OutputRequestContext) async throws

    /// Displays one or more normalized rectangles over a background color.
    func displayPatch(_ params: PatchParams, context: OutputRequestContext) async throws

    /// Clears the current JSON protocol pattern.
    func clearDisplay(context: OutputRequestContext) async throws

    /// Blanks the output and returns the resulting status (`output.blank`).
    ///
    /// Returns after the blank is confirmed, or with the current status if it
    /// was superseded. Throw `PSDispatchError(.outputNotConfirmed)` when the
    /// blank failed or output state is unknown. Hosts without blank support
    /// must throw `PSDispatchError(.methodNotFound)` and omit
    /// `CapabilitiesResult.outputBlank`.
    func blankOutput(context: OutputRequestContext) async throws -> OutputStatus

    /// Cancels a pending or active blank and returns the resulting status (`output.resume`).
    ///
    /// Throw `PSDispatchError(.outputNotConfirmed)` when output state is unknown.
    /// Hosts without blank support must throw `PSDispatchError(.methodNotFound)`.
    func resumeOutput(context: OutputRequestContext) async throws -> OutputStatus

    /// Opens a calibration LUT upload session (`calibration.beginLUTUpload`).
    ///
    /// The host owns the session, keyed by `context.clientID`, and answers
    /// `cached: true` when it already holds the payload for that hash.
    /// Hosts without LUT upload support must throw `PSDispatchError(.methodNotFound)`.
    func beginLUTUpload(_ params: BeginLUTUploadParams, context: OutputRequestContext) async throws -> BeginLUTUploadResult

    /// Accepts one chunk of an open calibration LUT upload (`calibration.uploadLUTChunk`).
    ///
    /// Hosts without LUT upload support must throw `PSDispatchError(.methodNotFound)`.
    func uploadLUTChunk(_ params: UploadLUTChunkParams, context: OutputRequestContext) async throws -> UploadLUTChunkResult

    /// Completes a calibration LUT upload and returns the resulting state
    /// (`calibration.commitLUTUpload`).
    ///
    /// Hosts without LUT upload support must throw `PSDispatchError(.methodNotFound)`.
    func commitLUTUpload(_ params: CommitLUTUploadParams, context: OutputRequestContext) async throws -> CalibrationLUTStatusResult

    /// Removes the active calibration LUT and returns the resulting state
    /// (`calibration.clearLUT`).
    ///
    /// Hosts without LUT upload support must throw `PSDispatchError(.methodNotFound)`.
    func clearLUT(context: OutputRequestContext) async throws -> CalibrationLUTStatusResult

    // MARK: Read — always invoked

    /// Lists available patterns, optionally filtered by category and subcategory.
    func listPatterns(category: String?, subcategory: String?) async throws -> [PatternInfo]

    /// Returns metadata for a single pattern.
    func getPattern(id: String) async throws -> PatternInfo

    /// Returns static and configuration information about the active display.
    func deviceInfo() async throws -> DeviceInfo

    /// Returns runtime state for the host app.
    func deviceStatus() async throws -> DeviceStatus

    /// Returns protocol, route, and feature metadata for integrators.
    func capabilities() async throws -> CapabilitiesResult

    /// Returns display inventory and selected display metadata.
    func listDisplays() async throws -> DisplayListResult

    /// Sets Peak White for one display and returns the updated record.
    ///
    /// Display configuration writes do not require the JSON source to be active.
    func setPeakWhite(_ params: SetPeakWhiteParams) async throws -> DisplayEntry

    /// Lists lightweight output color preset summaries for a display.
    func listOutputColorPresets(displayId: String) async throws -> OutputColorPresetList

    /// Returns the full config for a known output color preset.
    ///
    /// Hosts should return the config for known presets even when the current
    /// display does not support them (`preset.supported == false`). Throw
    /// `outputColorPresetUnsupported` only for genuinely unknown IDs.
    func getOutputColorPreset(_ params: GetOutputColorPresetParams) async throws -> GetOutputColorPresetResult

    /// Sets the host-global output color preset when the display matches selected output.
    ///
    /// Display configuration writes do not require the JSON source to be active.
    func setOutputColorPreset(_ params: SetOutputColorPresetParams) async throws -> SetOutputColorPresetResult

    /// Sets the host-global measurement range when the display matches selected output.
    ///
    /// Display configuration writes do not require the JSON source to be active.
    func setMeasurementRange(_ params: SetMeasurementRangeParams) async throws -> SetMeasurementRangeResult

    /// Opt-in support; defaults preserve existing 1.0.0 conformers.
    var supportsSignalSnapshot: Bool { get }
    var supportsSignalProbe: Bool { get }
    /// Whether the host honours `rangeScaling: "none"` on every output it can select.
    ///
    /// A host that returns true must apply ``PatchParams/rangeScaling`` in
    /// `displayPatch` and `displayProbe`, and implement
    /// `displayColor(_:bitDepth:rangeScaling:context:)`.
    var supportsRangeScalingControl: Bool { get }
    /// Fills the output with one color, with the range scaling the request asked for.
    func displayColor(_ color: PSColor, bitDepth: BitDepth, rangeScaling: RangeScaling?,
                      context: OutputRequestContext) async throws

    /// Read-only immutable evidence with authorization for this authenticated connection, if eligible.
    func signalSnapshot(context: OutputRequestContext) async throws -> SignalSnapshotResponse

    /// Guarded patch admission. Validate connection/guard/context atomically with normal output admission.
    /// A stale context throws displayError; a different connection throws notAuthorized.
    /// Never implement this by falling back to an unguarded displayPatch call before checking context.
    func displayProbe(_ params: SignalProbeParams, context: OutputRequestContext) async throws

    // MARK: Source state

    /// Returns true when the JSON source is the currently selected PatternSourceSelection.
    var isSourceActive: Bool { get }

}

public extension PatternSpaceServerDelegate {
    var supportsSignalSnapshot: Bool { false }
    var supportsSignalProbe: Bool { false }
    var supportsRangeScalingControl: Bool { false }

    /// Hosts that have not adopted range scaling keep their four-argument
    /// behaviour. They never receive an unscaled request: it is refused here as
    /// well as by the dispatcher, so it cannot be scaled silently.
    func displayColor(_ color: PSColor, bitDepth: BitDepth, rangeScaling: RangeScaling?,
                      context: OutputRequestContext) async throws {
        guard rangeScaling != .unscaled else {
            throw PSDispatchError(.invalidParams, message: "this host cannot show unscaled values",
                                  data: .object(["reason": .string("rangeScalingUnsupported")]))
        }
        try await displayColor(color, bitDepth: bitDepth, context: context)
    }

    /// Protocol 1.4 calls default to "not implemented", so a host that has not
    /// adopted them answers `methodNotFound` instead of failing the request.
    func beginLUTUpload(_ params: BeginLUTUploadParams, context: OutputRequestContext) async throws -> BeginLUTUploadResult {
        throw PSDispatchError(.methodNotFound)
    }

    func uploadLUTChunk(_ params: UploadLUTChunkParams, context: OutputRequestContext) async throws -> UploadLUTChunkResult {
        throw PSDispatchError(.methodNotFound)
    }

    func commitLUTUpload(_ params: CommitLUTUploadParams, context: OutputRequestContext) async throws -> CalibrationLUTStatusResult {
        throw PSDispatchError(.methodNotFound)
    }

    func clearLUT(context: OutputRequestContext) async throws -> CalibrationLUTStatusResult {
        throw PSDispatchError(.methodNotFound)
    }

    func signalSnapshot(context: OutputRequestContext) async throws -> SignalSnapshotResponse {
        throw PSDispatchError(.methodNotFound)
    }
    func displayProbe(_ params: SignalProbeParams, context: OutputRequestContext) async throws {
        throw PSDispatchError(.methodNotFound)
    }

    func listOutputColorPresets(displayId: String) async throws -> OutputColorPresetList {
        OutputColorPresetList(
            displayId: displayId,
            selectedPresetId: nil,
            scope: .host,
            catalogRevision: "unsupported",
            presets: []
        )
    }

    func getOutputColorPreset(_ params: GetOutputColorPresetParams) async throws -> GetOutputColorPresetResult {
        throw PSDispatchError(
            .outputColorPresetUnsupported,
            data: .object([
                "requestedPresetId": .string(params.presetId.rawValue),
                "supportedPresetIds": .array([]),
                "scope": .string(ColorManagementScope.host.rawValue),
                "reason": .string("unknownPreset")
            ])
        )
    }

    func setOutputColorPreset(_ params: SetOutputColorPresetParams) async throws -> SetOutputColorPresetResult {
        throw PSDispatchError(
            .outputColorPresetUnsupported,
            data: .object([
                "requestedPresetId": .string(params.presetId.rawValue),
                "supportedPresetIds": .array([]),
                "scope": .string(ColorManagementScope.host.rawValue),
                "reason": .string("unsupportedPlatform")
            ])
        )
    }

    func setMeasurementRange(_ params: SetMeasurementRangeParams) async throws -> SetMeasurementRangeResult {
        throw PSDispatchError(
            .outputColorPresetUnsupported,
            data: .object([
                "requestedMeasurementRange": .string(params.measurementRange.rawValue),
                "supportedMeasurementRanges": .array([]),
                "scope": .string(ColorManagementScope.host.rawValue),
                "reason": .string("unsupportedPlatform")
            ])
        )
    }
}
