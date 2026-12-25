#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
REPO_ROOT="$(cd "$PROJECT_DIR/.." && pwd)"
DIST_DIR="$PROJECT_DIR/dist"
RES_DIR="$PROJECT_DIR/Resources"

EXEC_NAME="XiaomiContinuityDesktop"
DISPLAY_NAME="MacToAndroid"
BUNDLE_ID="com.xiaomicontinuity.desktop"

# 优先从仓库根目录 VERSION 读取统一版本号
VERSION="0.0.1"
BUILD_NUM="1"
if [[ -f "$REPO_ROOT/VERSION" ]]; then
  # shellcheck disable=SC1090
  source "$REPO_ROOT/VERSION"
  BUILD_NUM="${BUILD_NUMBER:-$BUILD_NUM}"
fi

echo "==> [1/5] Generating AppIcon.icns..."
mkdir -p "$RES_DIR" "$PROJECT_DIR/.build"
ICON_PNG="$PROJECT_DIR/.build/AppIcon-1024.png"
ICONSET_DIR="$PROJECT_DIR/.build/AppIcon.iconset"
ICNS_PATH="$RES_DIR/AppIcon.icns"

swift "$SCRIPT_DIR/generate-app-icon.swift" "$ICON_PNG"
rm -rf "$ICONSET_DIR"
mkdir -p "$ICONSET_DIR"

for sz in 16 32 128 256 512; do
  sips -z "$sz" "$sz" "$ICON_PNG" --out "$ICONSET_DIR/icon_${sz}x${sz}.png" >/dev/null
  dbl=$((sz * 2))
  sips -z "$dbl" "$dbl" "$ICON_PNG" --out "$ICONSET_DIR/icon_${sz}x${sz}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET_DIR" -o "$ICNS_PATH"
rm -rf "$ICONSET_DIR"

echo "==> [2/5] Building release binary ($DISPLAY_NAME v$VERSION build $BUILD_NUM)..."
cd "$PROJECT_DIR"
swift build -c release

BIN_PATH="$PROJECT_DIR/.build/release/$EXEC_NAME"
if [[ ! -f "$BIN_PATH" ]]; then
  echo "ERROR: release binary not found at $BIN_PATH" >&2
  exit 1
fi

echo "==> [3/5] Assembling $DISPLAY_NAME.app bundle..."
rm -rf "$DIST_DIR"
APP_BUNDLE="$DIST_DIR/$DISPLAY_NAME.app"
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
    <string>$VERSION</string>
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

SIGN_IDENTITY="${MAC_CODESIGN_IDENTITY:-}"
if [[ -z "$SIGN_IDENTITY" ]]; then
  if security find-identity -v -p codesigning 2>/dev/null | grep -q "MacToAndroid Local Dev"; then
    SIGN_IDENTITY="MacToAndroid Local Dev"
  else
    APPLE_DEV_ID="$(security find-identity -v -p codesigning 2>/dev/null | awk -F\" '/Apple Development:/ {print $2; exit}' || true)"
    if [[ -n "$APPLE_DEV_ID" ]]; then
      SIGN_IDENTITY="$APPLE_DEV_ID"
    fi
  fi
fi

if [[ -n "$SIGN_IDENTITY" ]]; then
  echo "==> [4/5] Signing $DISPLAY_NAME.app with identity: $SIGN_IDENTITY..."
  codesign --force --deep --sign "$SIGN_IDENTITY" "$APP_BUNDLE"
else
  echo "==> [4/5] Ad-hoc signing $DISPLAY_NAME.app (可在「钥匙串访问」新建「MacToAndroid Local Dev」代码签名证书避免重装掉蓝牙权限)..."
  codesign --force --deep --sign - --identifier "$BUNDLE_ID" "$APP_BUNDLE"
fi

echo "==> [5/5] Creating DMG installer with custom volume icon..."
DMG_STAGING="$DIST_DIR/dmg-staging"
RW_DMG="$DIST_DIR/${DISPLAY_NAME}-rw.dmg"
DMG_PATH="$DIST_DIR/${DISPLAY_NAME}-${VERSION}.dmg"
MOUNT_DIR="$DIST_DIR/dmg-mount"
mkdir -p "$DMG_STAGING" "$MOUNT_DIR"
cp -R "$APP_BUNDLE" "$DMG_STAGING/"
ln -s /Applications "$DMG_STAGING/Applications"

# 先生成可读写镜像 -> 写入 .VolumeIcon.icns 并打上 Custom Icon 标记 -> 压缩为只读 UDZO
hdiutil create \
  -volname "$DISPLAY_NAME" \
  -srcfolder "$DMG_STAGING" \
  -ov -format UDRW \
  "$RW_DMG" >/dev/null

hdiutil attach "$RW_DMG" -mountpoint "$MOUNT_DIR" -nobrowse -quiet
cp "$ICNS_PATH" "$MOUNT_DIR/.VolumeIcon.icns"
if command -v SetFile >/dev/null 2>&1; then
  SetFile -a C "$MOUNT_DIR"
fi
hdiutil detach "$MOUNT_DIR" -quiet

hdiutil convert "$RW_DMG" -format UDZO -ov -o "$DMG_PATH" >/dev/null
rm -rf "$DMG_STAGING" "$RW_DMG" "$MOUNT_DIR"

echo ""
echo "Packaging complete!"
ls -lh "$APP_BUNDLE" "$DMG_PATH"
