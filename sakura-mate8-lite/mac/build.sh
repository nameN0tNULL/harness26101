#!/bin/bash
set -euo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
mkdir -p "$DIR/bin"

if ! command -v xcrun >/dev/null 2>&1; then
  echo "未找到 xcrun。请先运行: xcode-select --install"
  exit 1
fi

# Phase A.002 hotfix: prevent strict-retry prompt text from being returned as translation.
if grep -q 'sakura-v3.7-mw-phase-a-001' "$DIR/Sources/SakuraVisionBridge.swift"; then
  patch -p0 -d "$DIR" < "$DIR/retry-echo-fix.patch"
fi

xcrun --sdk macosx swiftc   -swift-version 5   -O   -parse-as-library   "$DIR/Sources/SakuraVisionBridge.swift"   -o "$DIR/bin/sakura-vision-bridge"   -framework Vision   -framework AppKit   -framework Network

chmod +x "$DIR/bin/sakura-vision-bridge"
echo "Built: $DIR/bin/sakura-vision-bridge"
