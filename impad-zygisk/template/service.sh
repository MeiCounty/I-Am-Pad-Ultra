DEBUG=@DEBUG@

MODDIR=${0%/*}
SUPPORTED_APPS="com.tencent.mobileqq com.tencent.tim com.tencent.mm com.tencent.wework com.alibaba.android.rimet com.xingin.xhs com.xunmeng.pinduoduo com.airchina.wecompro com.zwfw.YueZhengYi com.cscec.portal cn.powerchina.pact"
DEFAULT_ENABLED_APPS=""

mkdir -p "$MODDIR/apps" "$MODDIR/sig" "$MODDIR/model"
for pkg in $SUPPORTED_APPS; do
  [ -f "$MODDIR/apps/$pkg" ] || printf 0 > "$MODDIR/apps/$pkg"
  mkdir -p "$MODDIR/sig/$pkg" "$MODDIR/model/$pkg"
  for sig in chars config density model; do
    [ -f "$MODDIR/sig/$pkg/$sig" ] || printf 0 > "$MODDIR/sig/$pkg/$sig"
  done
done
for pkg in $DEFAULT_ENABLED_APPS; do
  printf 1 > "$MODDIR/apps/$pkg"
done
chmod -R 0755 "$MODDIR/apps" "$MODDIR/sig" "$MODDIR/model" 2>/dev/null || true
find "$MODDIR/apps" "$MODDIR/sig" "$MODDIR/model" -type f -exec chmod 0644 {} \; 2>/dev/null || true
