#!/usr/bin/env bash
# Prove the newest backup can be restored: decrypt each archive into memory, open every
# database with its -wal, and check it. Nothing is written to disk; the NAS is not touched.
set -euo pipefail
DEST="${JKOS_BACKUP_DEST:-/media/jag/The Forge/jkos-backups}"
WORK="$(mktemp -d -p /dev/shm jkos-restore.XXXXXX)"
trap 'rm -rf "${WORK:?}"' EXIT
found=0
for prefix in jkos-prod jkos-ssl jkos-staging; do
  newest="$(find "$DEST" -maxdepth 1 -name "$prefix-*.tar.gz.gpg" | sort | tail -1)"
  [[ -n "$newest" ]] || { echo "$prefix: no archive"; continue; }
  found=1
  mkdir "$WORK/$prefix"
  gpg --quiet --decrypt "$newest" | tar -xzf - -C "$WORK/$prefix"
  echo "$(basename "$newest"): opened"
done
(( found )) || { echo "No backup to restore."; exit 1; }
python3 -I - "$WORK" <<'PY'
import pathlib, sqlite3, sys
root, bad, seen = pathlib.Path(sys.argv[1]), 0, 0
for f in sorted(root.rglob("*.db")):
    if f.stat().st_size == 0 and not pathlib.Path(f"{f}-wal").exists():
        print(f"  -   {f.relative_to(root)}: empty file"); continue
    seen += 1
    try:
        db = sqlite3.connect(f)
        verdict = db.execute("PRAGMA integrity_check").fetchone()[0]
        tables = [r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")]
        rows = sum(db.execute(f'SELECT count(*) FROM "{t}"').fetchone()[0] for t in tables)
    except sqlite3.Error as e:
        verdict, tables, rows = str(e), [], 0
    good = verdict == "ok" and tables
    bad += not good
    print(f"  {'ok ' if good else 'BAD'} {f.relative_to(root)}: {len(tables)} tables, {rows} rows{'' if good else ' — ' + verdict}")
if not seen: sys.exit("no databases in the backup")
if bad: sys.exit(f"{bad} database(s) did not restore")
print(f"Restore works: {seen} databases checked.")
PY
