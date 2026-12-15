#!/usr/bin/env python3
# Gives build inputs an mtime derived from their content, so a build/ restored from another run sees unchanged inputs
# as unchanged: the Toolchain's up-to-date check compares size, mtime and permissions, and a checkout resets mtimes.
# Tracked files take theirs from the git blob id. In the Toolchain's shared cache, released Maven artifacts and the
# content-addressed extract and transformed-metadata dirs are immutable at their path, so they take it from the path.
# Usage: scripts/ci-stable-mtimes.py [shared-cache-dir]
import hashlib
import os
import subprocess
import sys

BASE = 946684800  # 2000-01-01, far from any real mtime
IMMUTABLE_BY_PATH = (".m2.cache", "extract.cache", "kotlin/kotlinTransformedMetadataLibraries")


def stamp(path, digest_hex):
    t = BASE + int(digest_hex[:7], 16)
    os.utime(path, (t, t))


listing = subprocess.run(
    ["git", "-c", "core.quotePath=false", "ls-files", "-s", "-z"], check=True, capture_output=True
).stdout
tracked = 0
for entry in listing.split(b"\0"):
    if not entry:
        continue
    meta, path = entry.split(b"\t", 1)
    mode, blob, _ = meta.split()
    if mode in (b"120000", b"160000") or not os.path.isfile(path):
        continue
    stamp(path, blob.decode())
    tracked += 1

cached = 0
shared = sys.argv[1] if len(sys.argv) > 1 else ""
for sub in IMMUTABLE_BY_PATH:
    root = os.path.join(shared, sub)
    if not shared or not os.path.isdir(root):
        continue
    for dirpath, _, files in os.walk(root):
        # Kotlin Archive extractions check their own files' mtimes, so restamping would re-extract them every run.
        if "SNAPSHOT" in dirpath or "extracted-files.txt" in files:
            continue
        for name in files:
            path = os.path.join(dirpath, name)
            if name.endswith(".kar") or os.path.islink(path):
                continue
            stamp(path, hashlib.sha1(os.path.relpath(path, shared).encode()).hexdigest())
            cached += 1

print(f"stable mtimes: {tracked} tracked files, {cached} shared-cache files")
