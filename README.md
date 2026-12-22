# MacAndAndroid

轻量级局域网跨设备互联工具（Monorepo 双端同仓），当前版本 `0.0.1`（`BUILD_NUMBER=1`，由根目录 [`VERSION`](VERSION) 统一管理双端版本号）：

- **Mac 端 (`MacToAndroid`)**：位于 `macos/`，基于原生 Swift + SwiftUI + Network framework 构建（最低支持 macOS 13.0）
- **Android 端 (`AndroidToMac`)**：位于 `android/`，基于原生 Kotlin + Jetpack Compose + Material 3 构建（`minSdk 26` / `compileSdk 35` / `targetSdk 35`）

## 核心能力

- **局域网多设备发现与配对**：通过 UDP `38899` 广播自动发现局域网内的 Mac，支持 4 步可视化连接流程、6 位核对码首次配对确认与已信任设备管理。
- **全通道 Token 鉴权**：握手确认（TCP `38900`，协议 v2）后签发 `authToken`，未信任设备无法发送通知或传输文件。
- **手机通知实时同步**：基于 Android `NotificationListenerService` 将手机系统通知完整正文实时转发至 Mac 原生通知中心，点击通知可查看详情并一键复制验证码。
- **局域网双向文件直传**：基于 TCP `38901` 流式传输，支持手机 SAF 选文件发 Mac、Mac 拖拽/选文件发手机，接收端采用 `.part` 临时文件原子落盘。

## 端口与协议概览

| 通道 | 协议 / 端口 | 说明 |
| :--- | :--- | :--- |
| 设备发现 | UDP `38899` | 局域网广播发现（`XIAOMI_CONTINUITY_DISCOVER` / `XIAOMI_CONTINUITY_HERE:`） |
| 握手与消息 | TCP `38900` | 首次配对握手、Token 鉴权、聊天消息与手机通知转发（JSON，协议版本 v2） |
| 文件互传 | TCP `38901` | 双端监听的流式文件直传通道，支持双向发送 |

## 目录结构

```text
MacAndAndroid/
├── VERSION                          # 双端共享版本号（VERSION / BUILD_NUMBER）
├── README.md                        # 项目说明文档
├── android/                         # AndroidToMac 客户端（Gradle 独立模块）
│   ├── app/src/main/java/com/xiaomicontinuity/companion/
│   │   ├── discovery/               # UDP 局域网设备发现
│   │   ├── notifications/           # NotificationListenerService 通知转发
│   │   ├── protocol/                # 协议常量与数据结构
│   │   ├── transport/               # 握手、消息、文件直传与连接状态存储
│   │   ├── ui/motion/               # Compose 流体光环动效组件
│   │   └── MainActivity.kt          # 主界面入口
│   └── build.gradle.kts
├── macos/                           # MacToAndroid 客户端（SwiftPM 独立模块）
│   ├── Package.swift
│   ├── Sources/XiaomiContinuityDesktop/
│   │   ├── Discovery/               # UDP 发现响应服务
│   │   ├── Models/                  # 协议定义、状态、信任设备与日志
│   │   ├── Transport/               # 消息监听、文件直传与原生通知中心管理
│   │   ├── App.swift                # 应用入口
│   │   └── ContentView.swift        # 主界面
│   └── scripts/
│       ├── generate-app-icon.swift  # 生成 AppIcon 图标资源
│       ├── run-macos-app.sh         # 开发期一键组装 .app 并启动
│       └── package-macos-app.sh     # 打包 Release .app 与带自定义卷标的 .dmg
├── docs/                            # 架构、协议、兼容性与安全文档
├── scripts/
│   └── build-all.sh                 # 一键编译双端（.dmg + .apk）并输出至 release/
└── release/                         # 构建产物归档目录（默认不提交到 Git）
```

## 环境要求

- **macOS 端构建**：macOS 13+，Swift 5.9+（Xcode 或 Command Line Tools）
- **Android 端构建**：JDK 17（Gradle 8.10 / AGP 8.5.2 不支持 JDK 25+），Android SDK（需包含 API 35 平台与 build-tools）

## 快速构建与运行

### 1. 一键编译双端安装包（推荐）

脚本会自动定位本机 JDK 17 与 `ANDROID_HOME`（默认 `~/Library/Android/sdk`），并将双端产物归档到 `release/`：

```bash
./scripts/build-all.sh
```

输出产物：
- `release/MacToAndroid-0.0.1.dmg`
- `release/AndroidToMac-0.0.1.apk`

### 2. 单独开发与运行

**macOS 端**：

```bash
# 开发期秒级启动原生 MacToAndroid.app（带 Bundle ID 与图标，支持系统通知中心）
./macos/scripts/run-macos-app.sh

# 或仅编译调试二进制
cd macos && swift build
```

**Android 端**：

```bash
cd android
JAVA_HOME="$(/usr/libexec/java_home -v 17)" \
ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}" \
./gradlew assembleDebug
```

安装到已连接的 Android 设备或模拟器：

```bash
"$HOME/Library/Android/sdk/platform-tools/adb" install -r android/app/build/outputs/apk/debug/app-debug.apk
```

## 版本号管理

修改根目录 [`VERSION`](VERSION) 中的 `VERSION` 与 `BUILD_NUMBER` 后重新执行 `./scripts/build-all.sh`，即可同步更新：
- macOS 应用的 `CFBundleShortVersionString` / `CFBundleVersion` 及 `.dmg` 文件名
- Android 应用的 `versionName` / `versionCode` 及 `.apk` 文件名

## 文档索引

- [架构设计](docs/ARCHITECTURE.md)
- [开发指南](docs/DEVELOPMENT.md)
- [传输协议](docs/TRANSPORT.md)
- [安全机制](docs/SECURITY.md)
- [macOS 兼容性说明](docs/MACOS_COMPATIBILITY.md)
- [Android 兼容性说明](docs/ANDROID_COMPATIBILITY.md)
- [测试计划](docs/TEST_PLAN.md)
