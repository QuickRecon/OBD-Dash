#!/usr/bin/env python3
"""Download Extended's private trip CSVs over authorised USB ADB into the Ranger project."""
import argparse
import csv
import fcntl
import hashlib
import io
import os
from pathlib import Path
import re
import subprocess
import tempfile

DEFAULT = Path.home() / "Nextcloud/Clients/Internal/NewCar2026/Logs"
PACKAGE = "com.obddash.extended"


def digest(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def is_prefix(prefix, whole):
    if prefix.stat().st_size >= whole.stat().st_size:
        return False
    with prefix.open("rb") as old, whole.open("rb") as new:
        while chunk := old.read(1024 * 1024):
            if new.read(len(chunk)) != chunk:
                return False
    return True


def validate(path):
    with path.open("rb") as source:
        source.seek(-1, os.SEEK_END)
        if source.read(1) != b"\n":
            raise ValueError("incomplete final CSV row")
        source.seek(0)
        rows = csv.reader(io.TextIOWrapper(source, encoding="utf-8-sig"), strict=True)
        header = next(rows, [])
        if header[:3] != ["time", "elapsed_s", "speed_kmh"]:
            raise ValueError("unexpected trip header")
        for row in rows:
            if len(row) != len(header):
                raise ValueError("incomplete CSV record")


def archive(temp, directory, name, checksum, known):
    if checksum in known:
        return "already present"
    target = directory / name
    if target.exists():
        if is_prefix(temp, target):
            return "longer copy already present"
        if is_prefix(target, temp):
            known.discard(digest(target))
        else:
            target = directory / f"{target.stem}-{checksum}.csv"
            if target.exists():
                raise ValueError("conflict path already contains different bytes")
    os.replace(temp, target)
    known.add(checksum)
    return "saved " + target.name


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dest", type=Path, default=DEFAULT)
    parser.add_argument("--serial", help="ADB device serial when multiple phones are connected")
    args = parser.parse_args()
    adb = ["adb"] + (["-s", args.serial] if args.serial else [])
    remote = adb + ["shell", "-T", "run-as", PACKAGE]
    names = subprocess.check_output(remote + ["ls", "files/trips"], text=True).splitlines()
    directory = args.dest.resolve()
    directory.mkdir(parents=True, exist_ok=True)
    fd = os.open(directory, os.O_RDONLY)
    errors = 0
    try:
        fcntl.flock(fd, fcntl.LOCK_EX)
        known = {digest(path) for path in directory.glob("*.csv")}
        for name in sorted(n for n in names if re.fullmatch(r"trip_[0-9]+\.csv", n)):
            src = "files/trips/" + name
            try:
                checksum = subprocess.check_output(remote + ["sha256sum", src], text=True).split()[0]
                if checksum in known:
                    print(name, "already present")
                    continue
                with tempfile.NamedTemporaryFile(dir=directory, prefix=".trip-", delete=False) as stage:
                    temp = Path(stage.name)
                try:
                    with temp.open("wb") as out:
                        subprocess.run(remote + ["cat", src], stdout=out, check=True)
                    if digest(temp) != checksum:
                        raise ValueError("trip changed during download; retry after recording ends")
                    validate(temp)
                    print(name, archive(temp, directory, name, checksum, known))
                finally:
                    temp.unlink(missing_ok=True)
            except (OSError, ValueError, subprocess.CalledProcessError, csv.Error) as err:
                errors += 1
                print(name, err)
    finally:
        os.close(fd)
    return int(errors > 0)


if __name__ == "__main__":
    raise SystemExit(main())
