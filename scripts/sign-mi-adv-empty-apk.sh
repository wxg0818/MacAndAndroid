#!/usr/bin/env bash
set -euo pipefail

# 使用 android/keystore.properties 中的正式签名给小米 ADV 开发者验证空包签名
# 用法：./scripts/sign-mi-adv-empty-apk.sh /path/to/empty.apk

if [[ $# -lt 1 ]]; then
  echo "用法: $0 <小米平台下载的空包.apk>"
  exit 1
fi

INPUT_APK="$1"
if [[ ! -f "$INPUT_APK" ]]; then
  echo "ERROR: 找不到输入文件: $INPUT_APK"
  exit 1
fi

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PROPS_FILE="$REPO_ROOT/android/keystore.properties"
if [[ ! -f "$PROPS_FILE" ]]; then
  echo "ERROR: 未找到 $PROPS_FILE，请先参考 android/keystore.properties.example 配置正式签名。"
  exit 1
fi

read_prop() {
  local key="$1"
  grep -E "^${key}=" "$PROPS_FILE" | head -n 1 | cut -d'=' -f2- | tr -d '\r'
}

STORE_FILE="$(read_prop storeFile)"
STORE_PASS="$(read_prop storePassword)"
KEY_ALIAS="$(read_prop keyAlias)"
KEY_PASS="$(read_prop keyPassword)"

if [[ "$STORE_FILE" != /* ]]; then
  STORE_FILE="$REPO_ROOT/android/$STORE_FILE"
fi
if [[ ! -f "$STORE_FILE" ]]; then
  echo "ERROR: 找不到密钥库文件: $STORE_FILE"
  exit 1
fi

ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
APKSIGNER="$(find "$ANDROID_HOME/build-tools" -maxdepth 2 -name apksigner 2>/dev/null | sort -V | tail -n 1 || true)"
if [[ -z "$APKSIGNER" ]]; then
  echo "ERROR: 未在 $ANDROID_HOME/build-tools 下找到 apksigner"
  exit 1
fi

BASE_DIR="$(dirname "$INPUT_APK")"
BASE_NAME="$(basename "$INPUT_APK" .apk)"
OUT_APK="${BASE_DIR}/${BASE_NAME}-signed.apk"

"$APKSIGNER" sign \
  --ks "$STORE_FILE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:${STORE_PASS}" \
  --key-pass "pass:${KEY_PASS}" \
  --out "$OUT_APK" \
  "$INPUT_APK"

"$APKSIGNER" verify --print-certs "$OUT_APK"
echo ""
echo "签名成功！可直接上传到小米开发者平台（应用验证）："
echo "  $OUT_APK"
echo "关联包名：com.mactoandroid.companion"
