#!/usr/bin/env bash
# Set up music-analysis delivery, start to finish. Safe to run again: finished steps are skipped.
# README.md explains each step; this only runs them in the order that works.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NAS="truenas_admin@192.168.1.108"
KEY="$HOME/.ssh/jkos_music_analysis_ed25519"
DIR=/mnt/Luna/jkos-analysis
step() { printf '\n── %s\n' "$*"; }
allowed() { rsync --dry-run -e "ssh -i $KEY -o IdentitiesOnly=yes -o BatchMode=yes" "$HERE/README.md" "$NAS:" >/dev/null 2>&1; }

step "1/4  A dataset of its own on the NAS"
if [[ "$(ssh "$NAS" 'midclt call pool.dataset.query "[[\"id\",\"=\",\"Luna/jkos-analysis\"]]"')" == "[]" ]]; then
  ssh "$NAS" 'midclt call pool.dataset.create "{\"name\": \"Luna/jkos-analysis\"}"' >/dev/null
  echo "created"
else
  echo "already there"
fi
ssh "$NAS" "midclt call -j filesystem.setperm '{\"path\": \"$DIR\", \"uid\": 950, \"gid\": 950, \"mode\": \"750\"}'" >/dev/null
ssh "$NAS" "ls -ld $DIR"

step "2/4  A key that can only write there"
[[ -f "$KEY" ]] || ssh-keygen -q -t ed25519 -N '' -C "jkos-music-analysis@$(hostname)" -f "$KEY"
if allowed; then
  echo "already done"
else
  printf '\ncommand="/usr/bin/rrsync -wo -no-del %s",restrict %s\n' "$DIR" "$(cat "$KEY.pub")" \
    | ssh "$NAS" 'cat >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys'
  allowed || { echo "The NAS still refuses the key."; exit 1; }
  echo "done"
fi

step "3/4  The watcher on this PC"
"$HERE/install.sh" | sed '/On the NAS (README/,/authorized_keys.$/d'

step "4/4  The first delivery (16 GB, so give it a few minutes)"
echo "Watching the log until both files are on the NAS. Ctrl-C is safe: the watcher carries on."
for _ in $(seq 120); do
  n="$(ssh "$NAS" "ls $DIR/music-index.db $DIR/music-meshes.db 2>/dev/null | wc -l")"
  if [[ "$n" == 2 ]]; then
    ssh "$NAS" "ls -la $DIR"
    echo "Delivered. KourOS sees it after its container restarts; the next staging deploy does that."
    exit 0
  fi
  journalctl --user -u jkos-music-analyze -n 1 --no-pager -o cat || true
  sleep 15
done
echo "Not finished after 30 minutes. Look at: journalctl --user -u jkos-music-analyze -f"; exit 1
