#!/usr/bin/env python3
"""Generate one replay transaction, only from an authenticated operator's verified journal.

Input is encrypted. No raw fields or SQL from the CSV are executed.
"""
import csv
import datetime as dt
import io
import subprocess
import sys
import uuid


def transaction(data):
    reader = csv.reader(io.StringIO(data))
    if next(reader, None) != ["account_identity", "account_id", "event_id", "deleted_at"]:
        raise ValueError("Invalid deletion journal header")
    identities, events = set(), set()
    rows = []
    for row in reader:
        if len(row) != 4:
            raise ValueError("Invalid deletion journal record")
        identity, account, event, deleted = row
        identity, event = str(uuid.UUID(identity)), str(uuid.UUID(event))
        if not account.isascii() or not account.isdecimal():
            raise ValueError("Invalid account identifier")
        account = int(account)
        if not 0 < account <= 9223372036854775807:
            raise ValueError("Invalid account identifier")
        deleted = dt.datetime.fromisoformat(deleted)
        if deleted.tzinfo is None:
            raise ValueError("Missing timezone")
        deleted = deleted.astimezone(dt.timezone.utc).isoformat(timespec="microseconds")
        if identity in identities or event in events:
            raise ValueError("Duplicate deletion event")
        identities.add(identity)
        events.add(event)
        rows.append(f"('{identity}'::uuid,{account},'{event}'::uuid,'{deleted}'::timestamptz)")
    result = [
        "BEGIN;",
        "SET LOCAL lock_timeout='2s';",
        "CREATE TEMP TABLE replay_journal (LIKE account_deletion_journal INCLUDING ALL) ON COMMIT DROP;",
    ]
    for row in rows:
        result.append("INSERT INTO replay_journal VALUES" + row + ";")
    # Reject journals not containing events already recorded in the backup.
    result.append("""DO $$ BEGIN
      IF EXISTS(SELECT * FROM account_deletion_journal EXCEPT SELECT * FROM replay_journal)
      THEN RAISE EXCEPTION 'Deletion journal is older than restored snapshot or conflicts'; END IF;
    END $$;""")
    result.append("""SELECT erase_account(account_identity,account_id,event_id,deleted_at,true)
         FROM replay_journal ORDER BY deleted_at,event_id;""")
    # Do not reuse IDs of accounts created and removed after the restored snapshot.
    result.append("""SELECT setval(pg_get_serial_sequence('users','id'),
      greatest((SELECT last_value FROM users_id_seq),
        coalesce((SELECT max(id) FROM users),1),
        coalesce((SELECT max(account_id) FROM account_deletion_journal),1)), true);""")
    result.append("COMMIT;")
    return "\n".join(result) + "\n"


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("Usage: account-erasure-replay.py FILE.csv.gpg")
    # Check GPG integrity/exit status before emitting any SQL. The operator separately
    # verifies the expected checksum through a trusted channel and chooses the latest journal.
    try:
        plaintext = subprocess.run(["gpg", "--no-tty", "--decrypt", "--", sys.argv[1]],
                                   check=True, stdout=subprocess.PIPE).stdout.decode("utf-8")
        output = transaction(plaintext)
    except (ValueError, UnicodeError, subprocess.CalledProcessError, csv.Error):
        sys.exit("Invalid or unreadable deletion journal")
    sys.stdout.write(output)
