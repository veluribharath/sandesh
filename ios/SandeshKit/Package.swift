// swift-tools-version:5.9
import PackageDescription

// The sorting rules, shared by the app and its message filter. Plain Swift and Foundation, so
// `swift test` runs on a Mac or on Linux, with no simulator.
let package = Package(
    name: "SandeshKit",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [.library(name: "SandeshKit", targets: ["SandeshKit"])],
    targets: [
        .target(name: "SandeshKit"),
        .testTarget(name: "SandeshKitTests", dependencies: ["SandeshKit"]),
    ]
)
