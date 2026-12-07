// swift-tools-version: 6.0

import PackageDescription

let package = Package(
    name: "SoundFlow",
    platforms: [.iOS(.v17)],
    products: [.library(name: "SoundFlow", targets: ["SoundFlow"])],
    targets: [.target(name: "SoundFlow")]
)
