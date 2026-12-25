#!/usr/bin/env bash
set -euo pipefail

# 开发期替代 `swift run` 的一键启动脚本：
# 增量编译 debug 二进制 -> 组装轻量 MacToAndroid.app（含 AppIcon 与 CFBundleIdentifier）-> ad-hoc 签名 -> open 启动。

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="$(cd "$PROJECT_DIR/.." && pwd)"
EXEC_NAME="XiaomiContinuityDesktop"
DISPLAY_NAME="MacToAndroid"
BUNDLE_ID="com.xiaomicontinuity.desktop"
APP_BUNDLE="$PROJECT_DIR/.build/dev-app/$DISPLAY_NAME.app"
ICNS_PATH="$PROJECT_DIR/Resources/AppIcon.icns"

VERSION="0.0.1"
BUILD_NUM="1"
if [[ -f "$REPO_ROOT/VERSION" ]]; then
  # shellcheck disable=SC1090
  source "$REPO_ROOT/VERSION"
  BUILD_NUM="${BUILD_NUMBER:-$BUILD_NUM}"
fi

cd "$PROJECT_DIR"
swift build

if [[ ! -f "$ICNS_PATH" ]]; then
  mkdir -p "$PROJECT_DIR/Resources" "$PROJECT_DIR/.build"
  ICON_PNG="$PROJECT_DIR/.build/AppIcon-1024.png"
  ICONSET_DIR="$PROJECT_DIR/.build/AppIcon.iconset"
  swift "$SCRIPT_DIR/generate-app-icon.swift" "$ICON_PNG"
  rm -rf "$ICONSET_DIR" && mkdir -p "$ICONSET_DIR"
  for sz in 16 32 128 256 512; do
    sips -z "$sz" "$sz" "$ICON_PNG" --out "$ICONSET_DIR/icon_${sz}x${sz}.png" >/dev/null
    dbl=$((sz * 2))
    sips -z "$dbl" "$dbl" "$ICON_PNG" --out "$ICONSET_DIR/icon_${sz}x${sz}@2x.png" >/dev/null
  done
  iconutil -c icns "$ICONSET_DIR" -o "$ICNS_PATH"
  rm -rf "$ICONSET_DIR"
fi

BIN_PATH="$PROJECT_DIR/.build/debug/$EXEC_NAME"
mkdir -p "$APP_BUNDLE/Contents/MacOS" "$APP_BUNDLE/Contents/Resources"
cp "$BIN_PATH" "$APP_BUNDLE/Contents/MacOS/$EXEC_NAME"
chmod +x "$APP_BUNDLE/Contents/MacOS/$EXEC_NAME"
cp "$ICNS_PATH" "$APP_BUNDLE/Contents/Resources/AppIcon.icns"

cat > "$APP_BUNDLE/Contents/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key>
    <string>zh_CN</string>
    <key>CFBundleDisplayName</key>
    <string>$DISPLAY_NAME</string>
    <key>CFBundleExecutable</key>
    <string>$EXEC_NAME</string>
    <key>CFBundleIconFile</key>
    <string>AppIcon</string>
    <key>CFBundleIdentifier</key>
    <string>$BUNDLE_ID</string>
    <key>CFBundleInfoDictionaryVersion</key>
    <string>6.0</string>
    <key>CFBundleName</key>
    <string>$DISPLAY_NAME</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>${VERSION}-dev</string>
    <key>CFBundleVersion</key>
    <string>$BUILD_NUM</string>
    <key>LSMinimumSystemVersion</key>
    <string>13.0</string>
    <key>NSHighResolutionCapable</key>
    <true/>
    <key>NSLocalNetworkUsageDescription</key>
    <string>用于在局域网内发现安卓手机并进行消息通知同步与文件直传。</string>
    <key>NSBluetoothAlwaysUsageDescription</key>
    <string>用于在无局域网或隔离网络环境下通过蓝牙与安卓手机直连，同步通知、来电与剪贴板。</string>
</dict>
</plist>
EOF

codesign --force --deep --sign - "$APP_BUNDLE" >/dev/null 2>&1 || true

pkill -x "$EXEC_NAME" 2>/dev/null || true
sleep 0.3
open "$APP_BUNDLE"
echo "Launched $APP_BUNDLE"
