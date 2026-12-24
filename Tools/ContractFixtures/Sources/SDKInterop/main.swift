import Foundation
import Network
import PatternSpaceSDKClient
import PatternSpaceSDKCore
import PatternSpaceSDKServer

// The Swift half of Tools/interop.sh. InteropMain.kt is the Kotlin half and does the same.
//   SDKInterop host <port>      serves until standard input closes
//   SDKInterop client <port>    runs every case and exits with 1 at the first failure

setvbuf(stdout, nil, _IOLBF, 0)
let arguments = CommandLine.arguments
guard arguments.count == 3, let port = UInt16(arguments[2]) else { fatalError("usage: SDKInterop host|client <port>") }

struct InteropError: Error { let what: String }

func require(_ condition: Bool, _ what: String) throws {
    if !condition { throw InteropError(what: what) }
}

let black = PSColor(r: 0, g: 0, b: 0)
let mixed = PSColor(r: 0.5, g: 0.25, b: 1)
let square = PatchRectangle(color: PSColor(r: 1, g: 1, b: 1), x: 0.25, y: 0.25, width: 0.5, height: 0.5)
let cube = (0..<3 * 17 * 17 * 17).map { Float($0 % 1024) / 1024 }

if arguments[1] == "host" {
    let host = Host()
    let server = PatternSpaceServer(token: "interop", delegate: host) { authenticated in
        ConnectionReadyParams(
            protocolVersion: PatternSpaceProtocolMetadata.protocolVersion, name: "Swift",
            resolution: Resolution(width: 1920, height: 1080), colorFormat: "RGB", bitDepth: 10, hdrMode: "SDR",
            refreshRate: 60, outputRange: "full", currentPatternId: nil, sourceActive: true, authenticated: authenticated)
    }
    server.onListenerEvent = { print("\($0)".hasPrefix("ready") ? "ready" : "\($0)") }
    try server.start(port: port, deviceName: "PatternSpaceSDK interop")
    while readLine() != nil {}
    server.stop()
} else {
    do {
        try await runClient()
    } catch {
        print("FAIL Swift client: \(error)")
        exit(1)
    }
}

func runClient() async throws {
    func pass(_ name: String) { print("PASS Swift client, Kotlin host: \(name)") }
    let service = PatternSpaceService(
        name: "interop", endpoint: .hostPort(host: "127.0.0.1", port: NWEndpoint.Port(rawValue: port)!), port: port)
    let client = PatternSpaceClient(service: service, token: "interop")
    client.connect()
    var events = client.events.makeAsyncIterator()

    guard case .connectionReady(let ready)? = await events.next() else { throw InteropError(what: "no connectionReady") }
    try require(ready.authenticated && ready.protocolVersion == PatternSpaceProtocolMetadata.protocolVersion, "\(ready)")
    pass("connect")

    let capabilities = try await client.capabilities.list()
    try require(capabilities.platform == .android && capabilities.outputBlank == true, "\(capabilities)")
    try require(capabilities.sdkVersion == PatternSpaceProtocolMetadata.sdkVersion, "\(capabilities)")
    pass("capabilities")

    try await client.pattern.displayPatch(background: black, rectangles: [square], bitDepth: .ten)
    pass("patch")
    try await client.pattern.displayColor(mixed, bitDepth: .ten, rangeScaling: .unscaled)
    pass("unscaled patch")

    try require(try await client.output.blank().blanked == .remote, "not blanked")
    pass("blank")
    try require(try await client.output.resume().blanked == nil, "still blanked")
    pass("resume")

    let status = try await client.calibration.uploadLUT(size: 17, rgb: cube, name: "a/b.cube", apply: true)
    let hash = LUTUploadEncoding.sha256Hex(try LUTUploadEncoding.payload(rgb: cube, size: 17))
    try require(status.checksum == hash && status.name == "a/b.cube", "\(status)")
    pass("LUT upload")

    try await client.pattern.clear()
    pass("clear")

    let url = URL(string: "http://127.0.0.1:\(port)\(PatternSpaceHealth.path)")!
    let (body, _) = try await URLSession.shared.data(from: url)
    let health = try JSONDecoder().decode(PatternSpaceHealth.self, from: body)
    try require(health.isCompatible && health.platform == "Android" && health.authRequired, "\(health)")
    pass("health")

    let second = PatternSpaceClient(service: service, token: "interop")
    second.connect()
    while let event = await events.next() {
        if case .connectionFailed = event { break }
    }
    client.disconnect()
    try require(try await second.device.status().sourceActive, "the second client has no status")
    second.disconnect()
    pass("client replacement")
}
