#!/usr/bin/env bash
set -euo pipefail

# 一键编译双端（MacToAndroid .dmg + AndroidToMac .apk）并归档至根目录 release/
# 用法：
#   ./scripts/build-all.sh           -> macOS Release DMG + Android Debug APK（含开发日志）
#   ./scripts/build-all.sh --release -> macOS Release DMG + Android Release 正式签名 APK（关闭开发日志）

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RELEASE_DIR="$REPO_ROOT/release"
ANDROID_MODE="debug"
if [[ "${1:-}" == "--release" ]]; then
  ANDROID_MODE="release"
fi

VERSION="0.0.1"
if [[ -f "$REPO_ROOT/VERSION" ]]; then
  # shellcheck disable=SC1090
  source "$REPO_ROOT/VERSION"
fi

# 自动定位 JDK 17 与 Android SDK（不依赖外部项目路径）
if [[ -z "${JAVA_HOME:-}" ]]; then
  if JDK17="$(/usr/libexec/java_home -v 17 2>/dev/null)"; then
    export JAVA_HOME="$JDK17"
  fi
fi
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"

mkdir -p "$RELEASE_DIR"

echo "=========================================="
echo " Building MacToAndroid + AndroidToMac v$VERSION"
echo " JAVA_HOME=$JAVA_HOME"
echo " ANDROID_HOME=$ANDROID_HOME"
echo "=========================================="

echo ""
echo ">>> [1/2] Building macOS (MacToAndroid-$VERSION.dmg)..."
"$REPO_ROOT/macos/scripts/package-macos-app.sh"
cp "$REPO_ROOT/macos/dist/MacToAndroid-${VERSION}.dmg" "$RELEASE_DIR/"

echo ""
if [[ "$ANDROID_MODE" == "release" ]]; then
  if [[ ! -f "$REPO_ROOT/android/keystore.properties" ]]; then
    echo "ERROR: 未找到 android/keystore.properties，无法打正式签名 Release 包。"
    echo "请先参考 android/keystore.properties.example 创建该文件。"
    exit 1
  fi
  echo ">>> [2/2] Building Android Release (AndroidToMac-$VERSION-release.apk)..."
  (
    cd "$REPO_ROOT/android"
    ./gradlew assembleRelease
  )
  APK_OUT="$RELEASE_DIR/AndroidToMac-${VERSION}-release.apk"
  cp "$REPO_ROOT/android/app/build/outputs/apk/release/app-release.apk" "$APK_OUT"
else
  echo ">>> [2/2] Building Android Debug (AndroidToMac-$VERSION.apk)..."
  (
    cd "$REPO_ROOT/android"
    ./gradlew assembleDebug
  )
  APK_OUT="$RELEASE_DIR/AndroidToMac-${VERSION}.apk"
  cp "$REPO_ROOT/android/app/build/outputs/apk/debug/app-debug.apk" "$APK_OUT"
fi

echo ""
echo "=========================================="
echo " Release artifacts ready in $RELEASE_DIR:"
ls -lh "$RELEASE_DIR/MacToAndroid-${VERSION}.dmg" "$APK_OUT"
echo "=========================================="
