#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JNI_DIR="$ROOT_DIR/app/src/main/jniLibs/arm64-v8a"
ASSETS_DIR="$ROOT_DIR/app/src/main/assets/mihomo"

mkdir -p "$JNI_DIR" "$ASSETS_DIR"

MIHOMO_VERSION="v1.19.34"
MIHOMO_URL="https://github.com/MetaCubeX/mihomo/releases/download/${MIHOMO_VERSION}/mihomo-android-arm64-v8-${MIHOMO_VERSION}.gz"

echo "Downloading mihomo ${MIHOMO_VERSION} (arm64-v8a)..."
curl -fsSL "$MIHOMO_URL" | gzip -dc > "$JNI_DIR/libmihomo.so"
chmod 755 "$JNI_DIR/libmihomo.so"

echo "Downloading Country.mmdb..."
curl -fsSL "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/country-lite.mmdb" -o "$ASSETS_DIR/Country.mmdb"

echo "Downloading geoip.metadb..."
curl -fsSL "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geoip-lite.metadb" -o "$ASSETS_DIR/geoip.metadb"

echo "Done! Core binary and Geo databases are ready."
