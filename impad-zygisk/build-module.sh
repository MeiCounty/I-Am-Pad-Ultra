#!/usr/bin/env bash
# I'm Pad Ultra — Zygisk 模块打包脚本
#
# 输入：
#   - native 已编译产物: impad-zygisk/native/target/<abi>/release/libimpad_zygisk.so
#   - payload APK:        <apk-release>（assemble 出的 app.apk，含 Zygisk 嵌入 Kotlin 代码）
#   - template/          模块模板（customize.sh 等占位符）
#
# 输出：
#   impad-zygisk/release/<name>-<version>.zip （可直接安装到 Magisk/KernelSU）

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ZDIR="$ROOT/impad-zygisk"
TEMPLATE="$ZDIR/template"

SONAME=impad_zygisk
MODULE_ID=impad_ultra_zygisk
MODULE_NAME="I'm Pad Ultra (Zygisk)"
VERSION_CODE="${VERSION_CODE:-$(grep -E 'versionCode\s*=' "$ROOT/app/build.gradle.kts" | head -1 | sed -E 's/[^0-9]//g')}"
VERSION_CODE="${VERSION_CODE:-$(git -C "$ROOT" rev-list --count HEAD 2>/dev/null || echo 1)}"
DEFAULT_VER=$(grep -E 'versionName\s*=' "$ROOT/app/build.gradle.kts" | head -1 | sed -E 's/.*"([^"]+)".*/\1/')
VERSION_NAME="${VERSION_NAME:-${DEFAULT_VER:-1.5.5}}"

SO_ARM64="$ZDIR/native/target/aarch64-linux-android/release/libimpad_zygisk.so"
SO_ARM="$ZDIR/native/target/armv7-linux-androideabi/release/libimpad_zygisk.so"

if [ -n "${1:-}" ]; then
  PAYLOAD_APK="$1"
else
  REL_APK=$(ls "$ROOT"/app/build/outputs/apk/release/*.apk 2>/dev/null | head -n 1 || true)
  if [ -n "$REL_APK" ]; then
    PAYLOAD_APK="$REL_APK"
  else
    PAYLOAD_APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
  fi
fi

SUPPORTED_ABIS="arm64"
if [ -f "$SO_ARM" ]; then
  SUPPORTED_ABIS="arm arm64"
fi

if [ ! -f "$SO_ARM64" ]; then
  echo "ERROR: missing ARM64 native library: $SO_ARM64" >&2
  exit 1
fi
if [ ! -f "$PAYLOAD_APK" ]; then
  echo "ERROR: payload APK not found: $PAYLOAD_APK" >&2
  exit 1
fi

verify_payload_apk() {
  local apk="$1"
  local expected_pkg="io.github.ezta23x.impadultra"
  local aapt2=""
  if command -v aapt2 >/dev/null 2>&1; then
    aapt2=$(command -v aapt2)
  else
    local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [ -n "$sdk" ] && [ -d "$sdk/build-tools" ]; then
      aapt2=$(ls -1 "$sdk"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -n 1 || true)
    fi
  fi

  local apk_pkg="" apk_code="" apk_name=""
  if [ -n "$aapt2" ]; then
    local badging
    badging=$("$aapt2" dump badging "$apk" 2>/dev/null | head -n 1 || true)
    apk_pkg=$(printf '%s' "$badging" | sed -nE "s/.*package: name='([^']+)'.*/\1/p")
    apk_code=$(printf '%s' "$badging" | sed -nE "s/.*versionCode='([^']+)'.*/\1/p")
    apk_name=$(printf '%s' "$badging" | sed -nE "s/.*versionName='([^']+)'.*/\1/p")
  else
    local meta_file
    meta_file="$(dirname "$apk")/output-metadata.json"
    if [ -f "$meta_file" ] && command -v python3 >/dev/null 2>&1; then
      read -r apk_pkg apk_code apk_name < <(
        python3 - "$meta_file" "$(basename "$apk")" <<'PY'
import json, sys
meta = json.load(open(sys.argv[1], encoding="utf-8"))
target = sys.argv[2]
for el in meta.get("elements", []):
    if el.get("outputFile") == target:
        print(meta.get("applicationId", ""), el.get("versionCode", ""), el.get("versionName", ""))
        break
PY
      ) || true
    fi
  fi

  if [ -z "$apk_pkg" ] || [ -z "$apk_code" ] || [ -z "$apk_name" ]; then
    echo "ERROR: unable to inspect payload APK metadata (install aapt2 or pass a valid Gradle APK): $apk" >&2
    exit 1
  fi
  if [ "$apk_pkg" != "$expected_pkg" ] || [ "$apk_code" != "$VERSION_CODE" ] || [ "$apk_name" != "$VERSION_NAME" ]; then
    echo "ERROR: payload APK metadata mismatch for $apk" >&2
    echo "  expected: pkg=$expected_pkg versionName=$VERSION_NAME versionCode=$VERSION_CODE" >&2
    echo "  actual:   pkg=$apk_pkg versionName=$apk_name versionCode=$apk_code" >&2
    exit 1
  fi

  local apk_listing
  apk_listing=$(unzip -Z1 "$apk" 2>/dev/null || unzip -l "$apk" | awk '{print $NF}')
  if ! printf '%s\n' "$apk_listing" | grep -qx 'assets/xposed_api.dex'; then
    echo "ERROR: payload APK is missing assets/xposed_api.dex: $apk" >&2
    exit 1
  fi
  if ! printf '%s\n' "$apk_listing" | grep -qx 'lib/arm64-v8a/libdexkit.so'; then
    echo "ERROR: payload APK is missing lib/arm64-v8a/libdexkit.so: $apk" >&2
    exit 1
  fi
  echo "Verified payload APK: $apk ($apk_pkg $apk_name/$apk_code)"
}

verify_arm64_16k_alignment() {
  local so="$1"
  local readelf_bin=""
  if command -v llvm-readelf >/dev/null 2>&1; then
    readelf_bin=$(command -v llvm-readelf)
  elif command -v readelf >/dev/null 2>&1; then
    readelf_bin=$(command -v readelf)
  else
    local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [ -n "$sdk" ] && [ -d "$sdk/ndk" ]; then
      readelf_bin=$(ls -1 "$sdk"/ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-readelf 2>/dev/null | sort -V | tail -n 1 || true)
    fi
  fi
  if [ -z "$readelf_bin" ] || ! command -v python3 >/dev/null 2>&1; then
    echo "WARN: readelf/llvm-readelf unavailable; skipping local 16 KiB ELF alignment check" >&2
    return 0
  fi
  "$readelf_bin" -lW "$so" | python3 -c '
import sys
so = sys.argv[1]
loads = []
for raw in sys.stdin:
    parts = raw.split()
    if len(parts) >= 7 and parts[0] == "LOAD":
        offset = int(parts[1], 16)
        vaddr = int(parts[2], 16)
        align = int(parts[-1], 16)
        loads.append((offset, vaddr, align))
if not loads:
    sys.stderr.write(f"ERROR: no PT_LOAD segments found in {so}\n")
    sys.exit(1)
for offset, vaddr, align in loads:
    if align < 16384 or (offset % 16384) != (vaddr % 16384):
        sys.stderr.write(
            f"ERROR: {so} PT_LOAD segment is not 16 KiB aligned "
            f"(offset=0x{offset:x}, vaddr=0x{vaddr:x}, align=0x{align:x})\n"
        )
        sys.exit(1)
print(f"Verified 16 KiB ELF alignment ({len(loads)} PT_LOAD segments): {so}")
' "$so"
}

verify_payload_apk "$PAYLOAD_APK"
verify_arm64_16k_alignment "$SO_ARM64"

sha256_hex() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

work="$ZDIR/output/module"
rm -rf "$work"
mkdir -p "$work"

echo "[1/7] 拷贝 template -> $work"
cp -r "$TEMPLATE"/. "$work"/

echo "[2/7] 解析 module.prop 占位符"
MODULE_ID="$MODULE_ID" MODULE_NAME="$MODULE_NAME" VERSION_NAME="$VERSION_NAME" VERSION_CODE="$VERSION_CODE" \
  perl -pi -e 's/\$\{moduleId\}/$ENV{MODULE_ID}/g; s/\$\{moduleName\}/$ENV{MODULE_NAME}/g; s/\$\{versionName\}/$ENV{VERSION_NAME}/g; s/\$\{versionCode\}/$ENV{VERSION_CODE}/g;' \
  "$work/module.prop"

echo "[3/7] 替换脚本占位符 (@DEBUG@/@SONAME@/@SUPPORTED_ABIS@)"
SONAME="$SONAME" SUPPORTED_ABIS="$SUPPORTED_ABIS" perl -pi -e 's/\@DEBUG\@/false/g; s/\@SONAME\@/$ENV{SONAME}/g; s/\@SUPPORTED_ABIS\@/$ENV{SUPPORTED_ABIS}/g;' \
  "$work/customize.sh"

echo "[4/7] 复制 native .so"
mkdir -p "$work/lib/arm64-v8a" "$work/lib/armeabi-v7a"
cp "$SO_ARM64" "$work/lib/arm64-v8a/lib$SONAME.so"
if [ -f "$SO_ARM" ]; then
  cp "$SO_ARM" "$work/lib/armeabi-v7a/lib$SONAME.so"
fi

echo "[5/7] 复制 payload APK"
mkdir -p "$work/payload"
cp "$PAYLOAD_APK" "$work/payload/impad.apk"

echo "[6/7] 生成 SHA-256 校验文件"
while IFS= read -r -d '' file; do
  sha256_hex "$file" > "$file.sha256"
done < <(find "$work" -type f ! -name '*.sha256' -print0)

echo "[7/7] 打包 ZIP"
REL="$ZDIR/release"
mkdir -p "$REL"
ZIP="$REL/ImPad-Ultra-v${VERSION_NAME}-zygisk.zip"
rm -f "$ZIP"
(
  cd "$work"
  zip -rq9 "$ZIP" .
)
echo "产出: $ZIP"
