# shellcheck disable=SC2034
SKIPUNZIP=1

# Ask root managers that implement the hot-install protocol to activate this
# update immediately. Managers that do not recognize it ignore the request.
export MODULE_HOT_INSTALL_REQUEST=true

DEBUG=@DEBUG@
SONAME=@SONAME@
SUPPORTED_ABIS="@SUPPORTED_ABIS@"

if [ "$BOOTMODE" ] && [ "$KSU" ]; then
  ui_print "- Installing from KernelSU app"
  ui_print "- KernelSU version: $KSU_KERNEL_VER_CODE (kernel) + $KSU_VER_CODE (ksud)"
elif [ "$BOOTMODE" ] && [ "$MAGISK_VER_CODE" ]; then
  ui_print "- Installing from Magisk app"
else
  ui_print "*********************************************************"
  ui_print "! Install from recovery is not supported"
  ui_print "! Please install from KernelSU or Magisk app"
  abort    "*********************************************************"
fi

VERSION=$(grep_prop version "${TMPDIR}/module.prop")
ui_print "- Installing $SONAME $VERSION"

# check architecture
support=false
for abi in $SUPPORTED_ABIS
do
  if [ "$ARCH" == "$abi" ]; then
    support=true
  fi
done
if [ "$support" == "false" ]; then
  abort "! Unsupported platform: $ARCH"
else
  ui_print "- Device platform: $ARCH"
fi

ui_print "- Extracting verify.sh"
unzip -o "$ZIPFILE" 'verify.sh' -d "$TMPDIR" >&2
if [ ! -f "$TMPDIR/verify.sh" ]; then
  ui_print "*********************************************************"
  ui_print "! Unable to extract verify.sh!"
  ui_print "! This zip may be corrupted, please try downloading again"
  abort    "*********************************************************"
fi
. "$TMPDIR/verify.sh"
extract "$ZIPFILE" 'customize.sh'  "$TMPDIR/.vunzip"
extract "$ZIPFILE" 'verify.sh'     "$TMPDIR/.vunzip"
extract "$ZIPFILE" 'sepolicy.rule' "$TMPDIR"

ui_print "- Extracting module files"
extract "$ZIPFILE" 'module.prop'     "$MODPATH"
extract "$ZIPFILE" 'post-fs-data.sh' "$MODPATH"
extract "$ZIPFILE" 'service.sh'      "$MODPATH"
extract "$ZIPFILE" 'uninstall.sh'    "$MODPATH"
mv "$TMPDIR/sepolicy.rule" "$MODPATH"

HAS32BIT=false
if [ -n "$(getprop ro.product.cpu.abilist32)" ] || [ -n "$(getprop ro.system.product.cpu.abilist32)" ]; then
  HAS32BIT=true
fi

mkdir "$MODPATH/zygisk"

if [ "$ARCH" = "arm64" ]; then
  if [ "$HAS32BIT" = true ]; then
    extract "$ZIPFILE" "lib/armeabi-v7a/lib$SONAME.so" "$MODPATH/zygisk" true
    mv "$MODPATH/zygisk/lib$SONAME.so" "$MODPATH/zygisk/armeabi-v7a.so"
  fi

  ui_print "- Extracting arm64 libraries"
  extract "$ZIPFILE" "lib/arm64-v8a/lib$SONAME.so" "$MODPATH/zygisk" true
  mv "$MODPATH/zygisk/lib$SONAME.so" "$MODPATH/zygisk/arm64-v8a.so"
elif [ "$ARCH" = "arm" ]; then
  ui_print "- Extracting arm libraries"
  extract "$ZIPFILE" "lib/armeabi-v7a/lib$SONAME.so" "$MODPATH/zygisk" true
  mv "$MODPATH/zygisk/lib$SONAME.so" "$MODPATH/zygisk/armeabi-v7a.so"
else
  abort "! Unsupported platform: $ARCH"
fi

# Extract each APK, then derive the DEX payload required by the
# InMemoryDexClassLoader bootstrap. Keeping DEX only inside the APK avoids
# storing the same bytes twice in the module ZIP.
extract_payload_dex() {
  payload_apk=$1
  installed_payload_dir=$2

  # A hot update may replace an APK with fewer DEX files. Remove all derived
  # files first so a stale classesN.dex cannot remain loadable.
  rm -f "$installed_payload_dir"/classes*.dex "$installed_payload_dir/dex.list"
  unzip -o "$payload_apk" 'classes*.dex' -d "$installed_payload_dir" >&2 ||
    abort "! Unable to extract DEX payload from $payload_apk"

  dex_max=0
  for dex_path in "$installed_payload_dir"/classes*.dex
  do
    [ -f "$dex_path" ] || continue
    dex_name=${dex_path##*/}
    case "$dex_name" in
      classes.dex)
        dex_number=1
        ;;
      classes[0-9]*.dex)
        dex_number=${dex_name#classes}
        dex_number=${dex_number%.dex}
        case "$dex_number" in
          ''|*[!0-9]*|0*|1) abort "! Invalid DEX payload entry: $dex_name" ;;
        esac
        ;;
      *)
        abort "! Invalid DEX payload entry: $dex_name"
        ;;
    esac
    if [ "$dex_number" -gt "$dex_max" ]; then
      dex_max=$dex_number
    fi
  done

  [ "$dex_max" -ge 1 ] || abort "! APK does not contain classes.dex: $payload_apk"
  : > "$installed_payload_dir/dex.list" ||
    abort "! Unable to create DEX list for $payload_apk"
  dex_number=1
  while [ "$dex_number" -le "$dex_max" ]
  do
    if [ "$dex_number" -eq 1 ]; then
      dex_name=classes.dex
    else
      dex_name="classes$dex_number.dex"
    fi
    [ -f "$installed_payload_dir/$dex_name" ] ||
      abort "! APK has a non-contiguous classes*.dex sequence: $payload_apk"
    printf '%s\n' "$dex_name" >> "$installed_payload_dir/dex.list" ||
      abort "! Unable to write DEX list for $payload_apk"
    dex_number=$((dex_number + 1))
  done
}

ui_print "- Extracting impad payload"
mkdir -p "$MODPATH/payload"
extract "$ZIPFILE" "payload/impad.apk" "$MODPATH"
extract_payload_dex "$MODPATH/payload/impad.apk" "$MODPATH/payload"
ui_print "  impad payload installed to $MODPATH/payload"

ui_print "- Extracting WebUI"
mkdir -p "$MODPATH/webroot"
extract "$ZIPFILE" "webroot/index.html" "$MODPATH"

ui_print "- Preparing WebUI configuration"
SUPPORTED_APPS="com.tencent.mobileqq com.tencent.tim com.tencent.mm com.tencent.wework com.alibaba.android.rimet com.xingin.xhs com.xunmeng.pinduoduo com.airchina.wecompro com.zwfw.YueZhengYi com.cscec.portal cn.powerchina.pact"
DEFAULT_ENABLED_APPS=""

for pkg in $SUPPORTED_APPS; do
  for cdir in /data/user/*/"$pkg"/code_cache; do
    [ -d "$cdir" ] && rm -f "$cdir"/.oat_rt_* "$cdir"/.oat_profile_meta
  done
done
mkdir -p "$MODPATH/apps" "$MODPATH/sig" "$MODPATH/model"
for pkg in $SUPPORTED_APPS; do
  [ -f "$MODPATH/apps/$pkg" ] || printf 0 > "$MODPATH/apps/$pkg"
  mkdir -p "$MODPATH/sig/$pkg" "$MODPATH/model/$pkg"
  for sig in chars config density model; do
    [ -f "$MODPATH/sig/$pkg/$sig" ] || printf 0 > "$MODPATH/sig/$pkg/$sig"
  done
done
for pkg in $DEFAULT_ENABLED_APPS; do
  printf 1 > "$MODPATH/apps/$pkg"
done

ui_print "- Setting permissions"
set_perm_recursive "$MODPATH/zygisk" 0 0 0755 0644
set_perm_recursive "$MODPATH/payload" 0 0 0755 0644
set_perm_recursive "$MODPATH/apps" 0 0 0755 0644
set_perm_recursive "$MODPATH/sig" 0 0 0755 0644
set_perm_recursive "$MODPATH/model" 0 0 0755 0644
set_perm "$MODPATH/module.prop" 0 0 0644
set_perm "$MODPATH/post-fs-data.sh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755

# KernelSU assigns the WebUI directory's mode and SELinux context itself.
# Do not include $MODPATH/webroot in a recursive set_perm call.
