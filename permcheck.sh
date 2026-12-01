#!/usr/bin/env bash
# What each phone actually grants the pet — Android 12 vs GrapheneOS, side by side.
# Run: ./permcheck.sh
set -uo pipefail
PKG=ai.nousresearch.hermes.va
# Point these at your own phones: DEVICES="192.168.1.50:5555 192.168.1.51:5555"
[ -n "${ADB_SERVER_SOCKET:-}" ] && export ADB_SERVER_SOCKET
DEVICES=${DEVICES:-}
[ -n "$DEVICES" ] || { echo "usage: DEVICES=\"<ip:port> <ip:port>\" ./permcheck.sh"; exit 64; }

for d in $DEVICES; do
  model=$(adb -s "$d" shell getprop ro.product.model 2>/dev/null | tr -d '\r')
  rel=$(adb -s "$d" shell getprop ro.build.version.release 2>/dev/null | tr -d '\r')
  sdk=$(adb -s "$d" shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
  printf '\n%s  (%s, Android %s / SDK %s)\n' "$d" "${model:-unknown}" "${rel:-?}" "${sdk:-?}"
  [ -z "${model:-}" ] && { echo "  offline — adb connect $d"; continue; }

  adb -s "$d" shell dumpsys package $PKG 2>/dev/null | tr -d '\r' > /tmp/pc_$$.txt
  grep -q "Package \[$PKG\]" /tmp/pc_$$.txt || { echo "  not installed"; continue; }

  printf '  %-26s %s\n' "version" "$(grep -m1 -oE 'versionName=[^ ]+' /tmp/pc_$$.txt | cut -d= -f2)"
  for p in SYSTEM_ALERT_WINDOW RECORD_AUDIO POST_NOTIFICATIONS ACCESS_LOCAL_NETWORK; do
    line=$(grep -m1 -A1 "android.permission.$p: granted" /tmp/pc_$$.txt | head -2 | tr '\n' ' ')
    if [ -n "$line" ]; then
      val=$(echo "$line" | grep -oE 'granted=(true|false)' | head -1 | cut -d= -f2)
      flags=$(echo "$line" | grep -oE 'flags=\[[^]]*\]' | head -1)
      printf '  %-26s %-6s %s\n' "$p" "${val:-?}" "$flags"
    else
      printf '  %-26s %s\n' "$p" "not requested / not granted"
    fi
  done
  ft=$(adb -s "$d" shell dumpsys activity services $PKG 2>/dev/null | tr -d '\r' | grep -oE 'types=0x[0-9a-f]+' | head -1)
  fg=$(adb -s "$d" shell dumpsys activity services $PKG 2>/dev/null | tr -d '\r' | grep -c 'isForeground=true')
  printf '  %-26s %s\n' "foreground service" "$([ "$fg" -gt 0 ] && echo running || echo stopped) ${ft:-(no declared type — normal pre-Android 14)}"
  rm -f /tmp/pc_$$.txt
done
