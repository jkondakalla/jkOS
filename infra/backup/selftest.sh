#!/usr/bin/env bash
# The backup, end to end, against a pretend NAS: the real script, the real rrsync enforcing the
# real restriction, a throwaway encryption key, and the NAS's own dataset layout (a child
# dataset is an empty, unreadable directory in its parent's snapshot). Touches nothing real.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
T="$(mktemp -d)"
trap 'chmod -R u+rwx "${T:?}"; GNUPGHOME="$T/gpg" gpgconf --kill all 2>/dev/null; rm -rf "${T:?}"' EXIT
S=auto-20260101.0900-30d; OLD=auto-20260101.0800-30d; N="$T/nas"
pass=0; fail=0
ok() { if eval "$2"; then pass=$((pass+1)); else fail=$((fail+1)); echo "✗ $1"; fi; }

mkdb() { python3 -I -c 'import sqlite3,sys; d=sqlite3.connect(sys.argv[1]); d.execute("create table t(x)"); d.execute("insert into t values(randomblob(4000))"); d.commit()' "$1"; }
dataset() {  # dataset <path> <child names…>
  local d="$N/$1"; shift; mkdir -p "$d/.zfs/snapshot/$S" "$d/.zfs/snapshot/$OLD"
  for c in "$@"; do mkdir -p "$d/$c" "$d/.zfs/snapshot/$S/$c"; chmod 000 "$d/.zfs/snapshot/$S/$c"; done
}
put() { mkdb "$N/$1/$2"; cp "$N/$1/$2" "$N/$1/.zfs/snapshot/$S/$2"; }
dataset . Production ssl Staging
dataset Production auth-data bb-data; dataset Production/auth-data; dataset Production/bb-data
put Production/auth-data auth.db; put Production/bb-data bb.db
dataset ssl; head -c 2000 /dev/urandom > "$N/ssl/key.pem"; cp "$N/ssl/key.pem" "$N/ssl/.zfs/snapshot/$S/"
dataset Staging auth-data; dataset Staging/auth-data; put Staging/auth-data auth.db
mkdir "$N/Staging/plain-data" "$N/Staging/.zfs/snapshot/$S/plain-data"
mkdb "$N/Staging/plain-data/k.db"; cp "$N/Staging/plain-data/k.db" "$N/Staging/.zfs/snapshot/$S/plain-data/"

# `ssh` as the NAS would answer it: whatever is asked, the forced command runs.
mkdir "$T/bin"; cat > "$T/bin/ssh" <<EOF
#!/usr/bin/env bash
while [[ "\$1" != rsync ]]; do shift; done
SSH_ORIGINAL_COMMAND="\$*" exec rrsync -ro "$N"
EOF
chmod +x "$T/bin/ssh"; touch "$T/key"
export GNUPGHOME="$T/gpg"; mkdir -m 700 "$GNUPGHOME"
gpg --batch --quiet --passphrase '' --quick-generate-key selftest@jkos default default never 2>/dev/null
export JKOS_BACKUP_KEY="$T/key" JKOS_BACKUP_DEST="$T/out" JKOS_BACKUP_GPG=selftest@jkos
run() { rm -rf "$T/out"; PATH="$T/bin:$PATH" "$HERE/jkos-backup.sh" >"$T/log" 2>&1; }
has() { gpg --quiet --decrypt "$T"/out/"$1"-*.gpg 2>/dev/null | tar -tzf - | grep -qx "$2"; }
said() { grep -q "$1" "$T/out/last-run.txt"; }

ok "a healthy NAS backs up" run
ok "…and says so" "said status=OK"
ok "the archive holds a child dataset's database" "has jkos-prod Production/auth-data/auth.db"
ok "…and a plain folder's" "has jkos-staging Staging/plain-data/k.db"
ok "…and the TLS key" "has jkos-ssl ssl/key.pem"
ok "it restores" "\"$HERE/restore-drill.sh\" >\"$T/drill\" 2>&1 && grep -q '4 databases checked' \"$T/drill\""
ok "nothing unencrypted is left behind" "! compgen -G '/dev/shm/jkos-*'"

mkdir "$N/Production/new-data"; mkdb "$N/Production/new-data/new.db"
ok "a live database the snapshot doesn't hold fails the run" "! run"
ok "…by name" "said Production/new-data/new.db"
rm -r "$N/Production/new-data"

chmod 000 "$N/ssl/.zfs/snapshot/$S/key.pem"
ok "an unreadable file fails the run" "! run"
ok "…says which part" "said 'Production was saved, but not everything: \[ssl'"
ok "…and production and staging are still saved" "has jkos-prod Production/bb-data/bb.db && has jkos-staging Staging/auth-data/auth.db"
chmod 600 "$N/ssl/.zfs/snapshot/$S/key.pem"

ok "the key can't write" "! PATH=\"$T/bin:$PATH\" rsync \"$T/key\" x@nas:Production/ 2>/dev/null"
ok "the key can't read outside its folder" "! PATH=\"$T/bin:$PATH\" rsync x@nas:../key \"$T/stolen\" 2>/dev/null"
echo "backup selftest: $pass passed, $fail failed"
(( fail == 0 )) || { cat "$T/log"; exit 1; }
