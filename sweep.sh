#!/usr/bin/env bash
# Pre-publish sweep: nothing personal, no secrets, no machine-specific paths.
#   ./sweep.sh              check the tracked tree
#   ./sweep.sh --history    also scan every past commit
# Exit 1 if anything needs fixing, so it can gate a publish.
set -uo pipefail
cd "$(dirname "$0")"
fail=0

scan() {  # scan <label> <pattern>
  local label=$1 pat=$2 hits
  hits=$(git grep -nIi -E -- "$pat" 2>/dev/null \
        | grep -v '^sweep.sh:' \
        | grep -vE ':[0-9]+: *#' \
        | grep -viE 'noreply@users\.noreply\.github\.com' \
        | head -8)
  [ -z "$hits" ] && return 0
  printf '\nFOUND %s\n%s\n' "$label" "$hits"
  fail=1
}

echo "== tracked files: $(git ls-files | wc -l)"

echo "== secrets"
scan "private key block"    'BEGIN [A-Z ]*PRIVATE KEY'
scan "github token"         'gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}'
scan "cloud key id"         '(AKIA|ASIA)[0-9A-Z]{16}'
scan "auth header"          'Bearer [A-Za-z0-9._-]{20,}'
scan "password literal"     '(passw(or)?d|secret|api[_-]?key)[[:space:]]*[:=][[:space:]]*[^[:space:]]{4,}'

echo "== personal identifiers"
scan "email address"        '[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}'
scan "private/tailnet IPv4" '\b(10\.[0-9]{1,3}|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.|100\.(6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7]))\.[0-9]{1,3}\.[0-9]{1,3}\b'
scan "absolute home path"   '/home/[a-z][a-z0-9_-]+'
[ -n "${SWEEP_NAMES:-}" ] && scan "your name/handle" "$SWEEP_NAMES"
[ -n "${SWEEP_SERIALS:-}" ] && scan "device serial" "$SWEEP_SERIALS"

echo "== artifacts that must not ship"
bad=$(git ls-files | grep -Ei '\.(apk|jks|keystore|p12|pfx)$|\.keystore\.pass$|\.publish-grant$|local\.properties$' || true)
if [ -n "$bad" ]; then printf '\nFOUND build/signing/local-only files\n%s\n' "$bad"; fail=1; fi

if [ "${1:-}" = "--history" ]; then
  echo "== history"
  h=$(git log -p --all 2>/dev/null \
      | grep -nE 'BEGIN [A-Z ]*PRIVATE KEY|gh[pousr]_[A-Za-z0-9]{20,}|/home/[a-z][a-z0-9_-]+|100\.[6-9][0-9]\.[0-9]+\.[0-9]+' \
      | head -6)
  if [ -n "$h" ]; then printf '\nFOUND in history\n%s\n' "$h"; fail=1; fi
  a=$(git log --format='%ae' --all | sort -u \
      | grep -viE 'noreply@users\.noreply\.github\.com' | head -5)
  if [ -n "$a" ]; then
    printf '\nNOTE author emails present in this history (public releases are pushed as a\nclean single-parent commit under a noreply identity, so they never ship)\n%s\n' "$a"
  fi
fi

echo
if [ "$fail" -eq 0 ]; then echo "SWEEP CLEAN"; else echo "SWEEP FAILED — fix the items above before publishing"; fi
exit "$fail"
