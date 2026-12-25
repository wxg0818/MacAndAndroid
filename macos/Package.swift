// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "XiaomiContinuityDesktop",
    platforms: [
        .macOS(.v13) // 与 PhoneBridge README 记录的最低系统要求一致（见 docs/MACOS_COMPATIBILITY.md）
    ],
    targets: [
        .executableTarget(
            name: "XiaomiContinuityDesktop",
            path: "Sources/XiaomiContinuityDesktop",
            linkerSettings: [
                .linkedFramework("IOBluetooth")
            ]
        )
    ]
)
