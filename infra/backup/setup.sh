#!/usr/bin/env bash
# Set up the jkOS backup, start to finish. Safe to run again: finished steps are skipped.
#
#   1. authorise this PC's read-only backup key on the NAS
#   2. let the NAS login the key uses read the few files it can't
#   3. create the encryption key (you choose the passphrase)
#   4. install the daily timer
#   5. take the first backup
#   6. restore it into memory and check every database
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NAS="${JKOS_NAS_USER:-truenas_admin}@${JKOS_NAS_HOST:-192.168.1.108}"
KEY="${JKOS_BACKUP_KEY:-$HOME/.ssh/jkos_backup}"
GPG="${JKOS_BACKUP_GPG:-jkos-backup@emily}"
ROOT=/mnt/Luna/Backends
step() { printf '\n── %s\n' "$*"; }

step "1/6  The NAS lets this PC read the backups, and nothing else"
[[ -f "$KEY" ]] || ssh-keygen -q -t ed25519 -N '' -C "jkos-backup@$(hostname)" -f "$KEY"
if rsync --list-only -e "ssh -i $KEY -o IdentitiesOnly=yes -o BatchMode=yes" "$NAS:.zfs/snapshot/" >/dev/null 2>&1; then
  echo "already done"
else
  # A new line of its own, even if the file doesn't end in one.
  printf '\ncommand="/usr/bin/rrsync -ro %s",restrict %s\n' "$ROOT" "$(cat "$KEY.pub")" \
    | ssh "$NAS" 'cat >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys'
  rsync --list-only -e "ssh -i $KEY -o IdentitiesOnly=yes -o BatchMode=yes" "$NAS:.zfs/snapshot/" >/dev/null \
    || { echo "The NAS still refuses the key."; exit 1; }
  echo "done"
fi

step "2/6  Files the backup can't read yet"
blocked="find $ROOT/ssl $ROOT/Production $ROOT/Staging ! -readable 2>/dev/null"
if [[ -z "$(ssh "$NAS" "$blocked" || true)" ]]; then
  echo "none"
else
  ssh "$NAS" "$blocked" | sed 's/^/  /' || true
  echo "Giving the NAS login read access to them. Its password (sudo) may be asked for."
  # Read only. The default entry (-d) covers files the apps create later.
  ssh -t "$NAS" "sudo sh -c '
    setfacl -R -m u:truenas_admin:rX $ROOT/ssl $ROOT/Production $ROOT/Staging &&
    find $ROOT/ssl $ROOT/Production $ROOT/Staging -type d -exec setfacl -d -m u:truenas_admin:rX {} +'"
  left="$(ssh "$NAS" "$blocked" || true)"
  [[ -z "$left" ]] || { printf 'Still unreadable:\n%s\n' "$left"; exit 1; }
  echo "done; taking a fresh snapshot, because the old ones keep the old permissions"
  ssh "$NAS" 'midclt call pool.snapshottask.run 1' >/dev/null
  sleep 20
fi

step "3/6  The encryption key"
if gpg --list-keys "$GPG" >/dev/null 2>&1; then
  echo "already there"
else
  echo "Choose a passphrase and put it in your password manager: without it, no backup can be opened."
  gpg --quick-generate-key "$GPG" default default never
fi

step "4/6  The daily timer"
"$HERE/install.sh"

step "5/6  The first backup"
"$HERE/jkos-backup.sh"

step "6/6  Can it be restored?"
"$HERE/restore-drill.sh"

cat <<EOF

The backup works. One thing is left: the encryption key itself exists only on this PC, and if
this PC dies the backups can't be opened. Export it and keep it somewhere else:

  gpg --armor --export-secret-keys $GPG > jkos-backup-key.asc
EOF
