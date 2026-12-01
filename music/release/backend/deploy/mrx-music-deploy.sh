#!/usr/bin/env bash
# Pulls main and rebuilds. The GitHub deploy key is pinned to this script
# (forced command), so a leaked key can do nothing but redeploy main.
set -euo pipefail
SRC=/opt/mrx-music-src
if [ ! -d "$SRC/.git" ]; then
  git clone --depth 1 --branch main https://github.com/idzamshah79-gif/mrx.git "$SRC"
fi
git -C "$SRC" fetch --depth 1 origin main
git -C "$SRC" reset --hard FETCH_HEAD
echo "deploying $(git -C "$SRC" log -1 --format='%h %s')"
DOMAIN="$(cat /etc/mrx-music-domain)" bash "$SRC/music/release/backend/deploy/setup.sh"
