#!/usr/bin/env bash
# Checkpoint, test, publish — the only sanctioned way to move this repo around.
#
#   ./checkpoint.sh save "what changed"   commit everything (private flow, always allowed)
#   ./checkpoint.sh dev                   push to the private repo (experimental checkpoint)
#   ./checkpoint.sh phone                 build the APK and install it on the Fold
#   ./checkpoint.sh public                push to the public repo — needs a grant, see below
#
# A grant is a one-line file written by the human, never by the agent:
#
#   <git-sha-of-HEAD> <unix-expiry-seconds>
#
# e.g.  echo "71ab1a6 1764650000" > .publish-grant
#
# It is deleted the moment it is used, so one grant publishes once. No grant, no push.
set -euo pipefail
cd "$(dirname "$0")"

GRANT=.publish-grant
PUBLIC_REMOTE=${PUBLIC_REMOTE:-public}
PRIVATE_REMOTE=${PRIVATE_REMOTE:-origin}
# Your own targets — nothing here is baked in.
ADB_SERVER_SOCKET=${ADB_SERVER_SOCKET:-}          # e.g. tcp:192.168.1.10:5037 (remote adb server)
DEVICE=${DEVICE:-}                                # e.g. 192.168.1.50:5555 (wireless debugging)
ANDROID_USER=${ANDROID_USER:-0}                   # GrapheneOS owner profile is usually 10
PUBLIC_REPO=${PUBLIC_REPO:-}                      # e.g. yourname/botdex
[ -n "$ADB_SERVER_SOCKET" ] && export ADB_SERVER_SOCKET

die() { printf 'refused: %s\n' "$*" >&2; exit 1; }
say() { printf '%s\n' "$*"; }

cmd=${1:-}
case "$cmd" in
  save)
    msg=${2:-"checkpoint $(date '+%Y-%m-%d %H:%M')"}
    git add -A
    if git diff --cached --quiet; then say "nothing to commit"; exit 0; fi
    git commit -qm "$msg"
    say "committed $(git log -1 --stat --oneline | head -1)"
    ;;

  dev)
    branch=$(git rev-parse --abbrev-ref HEAD)
    git push -q "$PRIVATE_REMOTE" "$branch"
    say "pushed $branch -> $PRIVATE_REMOTE (private experimental)"
    ;;

  phone)
    [ -n "$DEVICE" ] || die "set DEVICE=<ip>:5555 (adb connect it first, or set ADB_SERVER_SOCKET)"
    bash build-app.sh >/tmp/checkpoint-build.log 2>&1 || { tail -20 /tmp/checkpoint-build.log; die "build failed"; }
    apk=HermesVA.apk
    sha=$(sha256sum "$apk" | cut -c1-16)
    adb -s "$DEVICE" install -r -g "$apk" >/dev/null
    adb -s "$DEVICE" shell pm install-existing --user "$ANDROID_USER" ai.nousresearch.hermes.va >/dev/null 2>&1 || true
    adb -s "$DEVICE" shell appops set ai.nousresearch.hermes.va SYSTEM_ALERT_WINDOW allow
    say "installed $(stat -c%s "$apk") bytes, sha256:${sha}… on $DEVICE"
    say "now use it — the public push waits for you to say it is good"
    ;;

  public)
    [ -f "$GRANT" ] || die "no .publish-grant — publishing needs a fresh, single-use permission from the user"
    read -r gsha gexp < "$GRANT"
    head=$(git rev-parse --short HEAD)
    full=$(git rev-parse HEAD)
    now=$(date +%s)
    case "$gsha" in "$head"|"$full") ;; *) die "grant is for $gsha, HEAD is $head — ask again";; esac
    [ "$now" -lt "$gexp" ] || die "grant expired $(date -d "@$gexp" '+%H:%M:%S') — ask again"
    branch=$(git rev-parse --abbrev-ref HEAD)
    # the public repo is created only at the moment a grant is actually spent
    [ -n "$PUBLIC_REPO" ] || die "set PUBLIC_REPO=owner/name for the public mirror"
    git remote get-url "$PUBLIC_REMOTE" >/dev/null 2>&1 \
      || git remote add "$PUBLIC_REMOTE" "https://github.com/$PUBLIC_REPO.git"
    gh repo view "$PUBLIC_REPO" >/dev/null 2>&1 \
      || { gh repo create "$PUBLIC_REPO" --public \
             --description "BotDex — the mobile Hermes pet, for Android and GrapheneOS" >/dev/null \
           && say "created public repo"; }
    # Publish a clean release commit, not this history: the private log carries a
    # personal author email, and none of that belongs in a public mirror.
    export GIT_AUTHOR_NAME="Hermes Pet" GIT_AUTHOR_EMAIL="noreply@users.noreply.github.com"
    export GIT_COMMITTER_NAME="$GIT_AUTHOR_NAME" GIT_COMMITTER_EMAIL="$GIT_AUTHOR_EMAIL"
    if git rev-parse -q --verify refs/heads/public-release >/dev/null; then
      pub=$(git commit-tree "$full^{tree}" -p "$(git rev-parse public-release)" -m "release $head")
    else
      pub=$(git commit-tree "$full^{tree}" -m "release $head")
    fi
    git update-ref refs/heads/public-release "$pub"
    git push -q --force "$PUBLIC_REMOTE" public-release:refs/heads/main
    rm -f "$GRANT"
    say "published $head as $(git rev-parse --short "$pub") on $PUBLIC_REPO; grant consumed"
    ;;

  sweep)
    bash sweep.sh
    ;;

  *)
    sed -n '2,16p' "$0" | sed 's/^# \{0,1\}//'
    exit 64
    ;;
esac
