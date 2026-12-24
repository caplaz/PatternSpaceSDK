// swift-tools-version: 5.9
import PackageDescription

// A separate package, so it never becomes part of what SDK users download as a product.
let package = Package(
    name: "ContractFixtures",
    platforms: [.macOS(.v13)],
    dependencies: [.package(name: "PatternSpaceSDK", path: "../..")],
    targets: [
        .executableTarget(
            name: "ContractFixtures",
            dependencies: [.product(name: "PatternSpaceSDKCore", package: "PatternSpaceSDK")]
        ),
        .executableTarget(
            name: "SDKInterop",
            dependencies: [
                .product(name: "PatternSpaceSDKClient", package: "PatternSpaceSDK"),
                .product(name: "PatternSpaceSDKServer", package: "PatternSpaceSDK"),
            ]
        )
    ]
)
