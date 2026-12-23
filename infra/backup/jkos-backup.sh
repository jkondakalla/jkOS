#!/usr/bin/env bash
# jkos-backup.sh — pull the jkOS databases off the NAS onto this workstation, encrypted.
#
# DESIGN, and why each choice is the way it is:
#
#  · PULL, never push. This machine initiates and holds the only credential. The NAS has no
#    key, no path and no permission pointing back here — so a compromised or ransomwared NAS
#    cannot reach, corrupt or delete its own backups. This is the single most important
#    property in the file.
#
#  · READ FROM A ZFS SNAPSHOT, never the live dataset. The payload is SQLite. Copying a live
#    .db without its -wal gives a torn or stale database that looks fine until you restore it.
#    A ZFS snapshot is atomic across .db + -wal + -shm together, so the copy is consistent by
#    construction rather than by luck. The hourly snapshot task (pool.snapshottask id 1)
#    produces them; this script picks the newest.
#
#  · ⚠️ EVERY APP'S DATA DIRECTORY IS ITS OWN DATASET. `Luna/Backends` is snapshotted
#    recursively, but each dataset keeps its own `.zfs/snapshot`: in the parent's snapshot a
#    child is an EMPTY, unreadable directory. Until 2026-12-22 this script read only the
#    parent's, so it could never have copied a database. It now finds each child and reads
#    that child's snapshot of the same name (a recursive task takes them all at one instant).
#
#  · A MISSING DATABASE IS A FAILURE. After each pull, every `*.db` on the live tree must be in
#    the copy, so a new dataset, a moved path or a permission change stops the run by name.
#
#  · THE KEY IS READ-ONLY AND SHELL-LESS. Its authorized_keys entry forces
#    `rrsync -ro /mnt/Luna/Backends` under `restrict`, so the key cannot get a pty, cannot
#    forward, cannot write, and cannot read one byte outside that tree.
#    It is deliberately passphrase-less: a passphrase would break unattended backup, and what
#    the key grants is already read-only access to data that leaves here encrypted.
#
#  · THE ARCHIVE IS ENCRYPTED AT REST, and this script FAILS CLOSED if it cannot encrypt.
#    The payload contains password hashes, TOTP SECRETS and the suite's TLS private key. This drive is
#    unencrypted ext4, so an unencrypted backup here would mean a stolen or discarded disk
#    hands over every user's second factor. Refusing to run beats writing that in the clear.
#    The unencrypted copy exists only in RAM (/dev/shm), for as long as the run takes.
#
#  · Asymmetric, so automation needs no secret. Encrypting uses only the public key.
#    Decrypting — a manual, rare, deliberate act — needs the passphrase.
#
# RESTORE:
#   gpg --decrypt jkos-prod-YYYYMMDD-HHMM.tar.gz.gpg | tar -xzv -C /some/empty/dir
#   Then stop the service, replace the data dir, start it. Take the .db WITH its -wal/-shm.
#
# Canonical copy lives in the repo (infra/backup/). Set up with setup.sh; selftest.sh runs this
# against a pretend NAS through the real rrsync.
set -euo pipefail

NAS_USER="${JKOS_NAS_USER:-truenas_admin}"
NAS_HOST="${JKOS_NAS_HOST:-192.168.1.108}"
SSH_KEY="${JKOS_BACKUP_KEY:-$HOME/.ssh/jkos_backup}"
DEST="${JKOS_BACKUP_DEST:-/media/jag/The Forge/jkos-backups}"
GPG_RECIPIENT="${JKOS_BACKUP_GPG:-jkos-backup@emily}"
DAILY_KEEP="${JKOS_DAILY_KEEP:-30}"
STAGING_KEEP="${JKOS_STAGING_KEEP:-7}"
INCLUDE_STAGING="${JKOS_INCLUDE_STAGING:-always}"   # always | weekly | never

STAMP="$(date +%Y%m%d-%H%M)"
LOG="$DEST/backup.log"
STATUS="$DEST/last-run.txt"

log() { printf '%s  %s\n' "$(date -Is)" "$*" | tee -a "$LOG" >&2; }
die() {
  printf '%s  FAILED: %s\n' "$(date -Is)" "$*" | tee -a "$LOG" >&2
  printf 'status=FAILED\nwhen=%s\nreason=%s\n' "$(date -Is)" "$*" > "$STATUS"
  exit 1
}

mkdir -p "$DEST"

# ── Preflight: every one of these is a silent-failure mode if unchecked ──────
[[ -r "$SSH_KEY" ]] || die "no backup ssh key at $SSH_KEY"
command -v gpg  >/dev/null || die "gpg not installed"
command -v rsync >/dev/null || die "rsync not installed"
gpg --list-keys "$GPG_RECIPIENT" >/dev/null 2>&1 \
  || die "no gpg public key for '$GPG_RECIPIENT' — refusing to write an unencrypted backup containing TOTP secrets and a TLS private key. Create it with: gpg --quick-generate-key '$GPG_RECIPIENT' default default never"

SSH_CMD="ssh -i $SSH_KEY -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=15 -o StrictHostKeyChecking=accept-new"

# ── Find the newest snapshot the NAS is offering ─────────────────────────────
# rrsync permits listing inside its root, which is how names are discovered without the
# shell access `zfs list` would need.
names() { awk '{print $1, $NF}' | awk -v t="$1" 'index($1, t) == 1 && $2 != "." {print $2}'; }
listing() { rsync --list-only -e "$SSH_CMD" "$NAS_USER@$NAS_HOST:$1" 2>/dev/null; }

log "discovering snapshots on $NAS_HOST"
SNAP="$(listing .zfs/snapshot/ | names d | grep -E '^auto-[0-9]{8}\.[0-9]{4}' | sort | tail -1)" \
  || die "could not list snapshots (is the restricted key installed on the NAS? run setup.sh)"
[[ -n "$SNAP" ]] || die "no auto-* snapshots found — is pool.snapshottask id 1 still enabled?"
log "newest snapshot: $SNAP"

# RAM, not disk: what lands here is unencrypted.
WORK="$(mktemp -d -p /dev/shm jkos-backup.XXXXXX)"
trap 'rm -rf "${WORK:?}"' EXIT

fetch() {  # fetch <remote-dir> <local-dir> [rsync options…]; prints what went wrong
  local from="$1" to="$2"; shift 2
  mkdir -p "$to"
  local out
  out="$(rsync -a --numeric-ids "$@" -e "$SSH_CMD" "$NAS_USER@$NAS_HOST:$from/" "$to/" 2>&1)" && return 0
  printf '%s: %s' "$from" "$(grep -m3 -E 'denied|failed|error' <<<"$out" | tr '\n' ' ')"
  return 1
}

WHY=""
pull() {  # pull <top-level dataset>; on failure returns 1 with the reason in WHY
  local top="$1" child skip=() list missing="" f
  WHY=""
  list="$(listing "$top/.zfs/snapshot/$SNAP/")" || { WHY="$top has no snapshot $SNAP"; return 1; }
  while IFS= read -r child; do
    [[ -n "$child" ]] || continue
    listing "$top/$child/.zfs/snapshot/$SNAP/" >/dev/null || continue   # a plain directory
    skip+=("--exclude=/$child")
    WHY="$(fetch "$top/$child/.zfs/snapshot/$SNAP" "$WORK/$top/$child")" || return 1
  done < <(names d <<<"$list")
  WHY="$(fetch "$top/.zfs/snapshot/$SNAP" "$WORK/$top" "${skip[@]}")" || return 1

  # What the live tree holds, against what was copied.
  list="$(rsync -r --list-only --exclude=.zfs --include='*/' --include='*.db' --exclude='*' \
            -e "$SSH_CMD" "$NAS_USER@$NAS_HOST:$top/" 2>/dev/null)" \
    || { WHY="could not list every folder of $top"; return 1; }
  while IFS= read -r f; do
    [[ -z "$f" || -f "$WORK/$top/$f" ]] || missing+=" $top/$f"
  done < <(names - <<<"$list")
  [[ -z "$missing" ]] || { WHY="live databases missing from the copy:$missing"; return 1; }
}

seal() {  # seal <local-dir> <archive-prefix>
  local dir="$1" prefix="$2"
  local out="$DEST/$prefix-$STAMP.tar.gz.gpg"
  tar -czf - -C "$WORK" "$dir" \
    | gpg --batch --yes --encrypt --recipient "$GPG_RECIPIENT" --output "$out" \
    || die "encrypt failed for $prefix"
  # An archive nobody can open is not a backup: prove it is real, well-formed
  # OpenPGP addressed to the right key. (Full decrypt needs the passphrase, so
  # that is the documented manual restore drill, not something to run here.)
  gpg --list-packets < "$out" >/dev/null 2>&1 || die "$out is not readable OpenPGP"
  local bytes; bytes="$(stat -c %s "$out")"
  (( bytes > 512 )) || die "$out is suspiciously small ($bytes bytes)"
  log "wrote $(basename "$out") ($bytes bytes)"
  printf '%s' "$out"
}

rotate() {  # rotate <prefix> <keep>
  local prefix="$1" keep="$2" n=0
  while IFS= read -r f; do
    n=$((n+1)); (( n > keep )) || continue
    rm -f -- "$f" && log "rotated out $(basename "$f")"
  done < <(ls -1t "$DEST/$prefix"-*.tar.gz.gpg 2>/dev/null)
}

# ── Production first: the irreplaceable half. Without it there is no backup. ─
log "pulling Production"
pull "Production" || die "$WHY"
# An empty backup that "succeeded" is the worst outcome available.
find "$WORK/Production" -name '*.db' | grep -q . \
  || die "no .db files under Production — wrong path, or the datasets are empty"
seal "Production" "jkos-prod" >/dev/null
rotate "jkos-prod" "$DAILY_KEEP"

# ── The rest. One failing must not cost the others, but the run still FAILS. ─
problems=""
also() {  # also <top-level dataset> <archive-prefix> <keep>
  log "pulling $1"
  if pull "$1"; then
    seal "$1" "$2" >/dev/null
    rotate "$2" "$3"
  else
    log "NOT saved: $WHY"
    problems+=" [$WHY]"
  fi
}
also "ssl" "jkos-ssl" "$DAILY_KEEP"
case "$INCLUDE_STAGING" in
  always) also "Staging" "jkos-staging" "$STAGING_KEEP" ;;
  weekly) if [[ "$(date +%u)" == 7 ]]; then also "Staging" "jkos-staging" "$STAGING_KEEP"; fi ;;
  never)  ;;
  *) problems+=" [JKOS_INCLUDE_STAGING must be always, weekly or never]" ;;
esac
[[ -z "$problems" ]] || die "Production was saved, but not everything:$problems"

DISK_FREE="$(df -h --output=avail "$DEST" | tail -1 | tr -d ' ')"
log "OK — snapshot $SNAP, dest free $DISK_FREE"
printf 'status=OK\nwhen=%s\nsnapshot=%s\ndest_free=%s\n' "$(date -Is)" "$SNAP" "$DISK_FREE" > "$STATUS"
