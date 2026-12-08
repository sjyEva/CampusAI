"""Back up CampusAI's PostgreSQL schema or restore it into an unused schema."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("backup", "restore"))
    parser.add_argument("directory", type=Path, help="New directory for backup, existing directory for restore")
    args = parser.parse_args()
    for key in ("PGHOST", "PGDATABASE", "PGUSER"):
        if not os.environ.get(key):
            parser.error(f"Set {key} explicitly for the intended connection")
    archive = args.directory / "campusai.dump"
    manifest = args.directory / "manifest.json"
    if args.action == "backup":
        args.directory.mkdir(mode=0o700, parents=False, exist_ok=False)
        with archive.open("xb") as dest:
            subprocess.run(["pg_dump", "-w", "--format=custom", "--schema=campusai",
                            "--no-owner", "--no-acl"], stdout=dest, check=True)
        subprocess.run(["pg_restore", "--list", str(archive)], stdout=subprocess.DEVNULL, check=True)
        manifest.write_text(json.dumps({"schema": "campusai", "sha256": digest(archive),
                                        "bytes": archive.stat().st_size}, indent=2) + "\n", encoding="utf8")
    else:
        info = json.loads(manifest.read_text(encoding="utf8"))
        if (info["schema"] != "campusai" or archive.stat().st_size != info["bytes"]
                or digest(archive) != info["sha256"]):
            raise ValueError("Archive does not match the backup manifest")
        check = subprocess.check_output(["psql", "-X", "-w", "-Atq", "-v", "ON_ERROR_STOP=1", "-c",
                                         "SELECT to_regnamespace('campusai') IS NULL"], text=True)
        if check.strip() != "t":
            raise ValueError("Target already has a campusai schema. Choose a fresh restore database.")
        subprocess.run(["pg_restore", "-w", "--single-transaction", "--exit-on-error", "--no-owner",
                        "--no-acl", "--dbname", os.environ["PGDATABASE"], str(archive)], check=True)
    print(f"{args.action} completed: {archive.name}")


if __name__ == "__main__":
    main()
