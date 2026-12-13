#!/system/bin/sh

# I'm Pad Ultra Zygisk 模块卸载清理。
safe_clean_code_cache() {
  uid="$1"
  pkg="$2"
  udir="/data/user/${uid}"
  adir="${udir}/${pkg}"
  cdir="${adir}/code_cache"
  [ -d "$udir" ] && [ ! -L "$udir" ] || return 0
  [ -d "$adir" ] && [ ! -L "$adir" ] || return 0
  [ -d "$cdir" ] && [ ! -L "$cdir" ] || return 0
  for f in "$cdir/.oat_profile_meta" "$cdir/.oat_profile_meta.lock" "$cdir/.oat_profile_log" "$cdir/.oat_profile_log.lock"; do
    [ -f "$f" ] && [ ! -L "$f" ] && rm -f "$f"
  done
}

SCOPE_CONF="/data/adb/impad_ultra_scope.conf"
if [ -f "$SCOPE_CONF" ] && [ ! -L "$SCOPE_CONF" ]; then
  while IFS= read -r raw_line || [ -n "$raw_line" ]; do
    line=$(printf "%s" "$raw_line" | tr -d "\r" | sed "s/#.*//;s/^[[:space:]]*//;s/[[:space:]]*$//")
    [ -n "$line" ] || continue
    target=$(printf "%s" "${line%%=*}" | sed "s/[[:space:]]*$//")
    case "$target" in
      *@*) pkg="${target%@*}"; uid_spec="${target#*@}" ;;
      *) pkg="$target"; uid_spec="all" ;;
    esac
    case "$pkg" in
      ""|*/*|*..*|*[[:space:]]*) continue ;;
    esac
    if [ "$uid_spec" = "all" ] || [ "$uid_spec" = "ALL" ]; then
      for udir in /data/user/[0-9]*; do
        [ -d "$udir" ] && [ ! -L "$udir" ] || continue
        uid="${udir##*/}"
        case "$uid" in ""|*[!0-9]*) continue ;; esac
        safe_clean_code_cache "$uid" "$pkg"
      done
    else
      case "$uid_spec" in
        ""|*[!0-9]*) continue ;;
      esac
      safe_clean_code_cache "$uid_spec" "$pkg"
    fi
  done < "$SCOPE_CONF"
fi
[ ! -L "$SCOPE_CONF" ] && rm -f "$SCOPE_CONF"
exit 0