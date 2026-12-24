import Foundation
import PatternSpaceSDKCore

guard CommandLine.arguments.count == 2 else {
    FileHandle.standardError.write(Data("usage: ContractFixtures <output-dir>\n".utf8))
    exit(2)
}
let outputDirectory = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
try? FileManager.default.removeItem(at: outputDirectory)
try FileManager.default.createDirectory(at: outputDirectory, withIntermediateDirectories: true)

func write(_ name: String, _ value: some Encodable) throws {
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.sortedKeys, .prettyPrinted, .withoutEscapingSlashes]
    try (encoder.encode(value) + Data("\n".utf8)).write(to: outputDirectory.appendingPathComponent("\(name).json"))
}

try write("versions", [
    "sdkVersion": PatternSpaceProtocolMetadata.sdkVersion,
    "protocolVersion": PatternSpaceProtocolMetadata.protocolVersion
])
try writeModels()
try writeSignals()
try writeJSONValues()
try writeRules()
