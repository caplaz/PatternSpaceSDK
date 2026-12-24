// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "PatternSpaceSDK",
    platforms: [.macOS(.v13), .iOS(.v16), .tvOS(.v16)],
    products: [
        .library(name: "PatternSpaceSDKCore",   targets: ["PatternSpaceSDKCore"]),
        .library(name: "PatternSpaceSDKClient", targets: ["PatternSpaceSDKClient"]),
        .library(name: "PatternSpaceSDKServer", targets: ["PatternSpaceSDKServer"]),
    ],
    targets: [
        .target(name: "PatternSpaceSDKCore", path: "swift/Sources/PatternSpaceSDKCore"),
        .target(name: "PatternSpaceSDKClient", dependencies: ["PatternSpaceSDKCore"], path: "swift/Sources/PatternSpaceSDKClient"),
        .target(name: "PatternSpaceSDKServer", dependencies: ["PatternSpaceSDKCore"], path: "swift/Sources/PatternSpaceSDKServer"),
        .testTarget(name: "PatternSpaceSDKCoreTests",   dependencies: ["PatternSpaceSDKCore"],   path: "swift/Tests/PatternSpaceSDKCoreTests"),
        .testTarget(name: "PatternSpaceSDKServerTests", dependencies: ["PatternSpaceSDKServer", "PatternSpaceSDKClient"], path: "swift/Tests/PatternSpaceSDKServerTests"),
        .testTarget(name: "PatternSpaceSDKClientTests", dependencies: ["PatternSpaceSDKClient"], path: "swift/Tests/PatternSpaceSDKClientTests"),
    ]
)
