#!/usr/bin/env python3
"""Point a checkout of flathub/org.meshtastic.MeshtasticDesktop at one Meshtastic-Android commit.

Usage: stamp.py <flathub checkout> <sources dir> <git url> <commit> <tag or ""> <label> <version code>

Writes meshtastic-desktop.yaml there from this directory's template, and copies flatpak-sources.json and
flatpak-sources.env.sh from <sources dir>. The main manifest lists the module by file name; a manifest that still
carries the Gradle-era inline module, as its last module, has it replaced by that line, and the files only the
Gradle build read are removed. Anything else fails rather than guessing, and the manifest is then edited by hand.
An empty tag leaves the tag out, for a local file:// url.
"""

import os
import re
import shutil
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
MANIFEST = "org.meshtastic.MeshtasticDesktop.yaml"
MODULE = "meshtastic-desktop.yaml"
INCLUDE = f"  - {MODULE}\n"
INLINE = re.compile(r"^  - name: meshtastic-desktop\n(?:(?:    .*| *|#.*)\n)*\Z", re.MULTILINE)
GRADLE_ONLY = ["gradle-wrapper.properties", "patches/gradle-remove_JvmVendorSpec.patch"]
SOURCES = ["flatpak-sources.json", "flatpak-sources.env.sh"]


def main() -> None:
    if len(sys.argv) != 8:
        sys.exit(__doc__)
    flathub, sources, url, commit, tag, label, code = sys.argv[1:]
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        sys.exit(f"'{commit}' is not a full commit sha")
    if tag and not re.fullmatch(r"v\d+\.\d+\.\d+", tag):
        sys.exit(f"'{tag}' is not a production tag (vX.Y.Z)")
    if not re.fullmatch(r"\d+", code):
        sys.exit(f"'{code}' is not a version code")

    with open(os.path.join(HERE, MODULE), encoding="utf-8") as f:
        module = f.read()
    if not tag:
        module = re.sub(r"^ *tag: '@TAG@'\n", "", module, flags=re.MULTILINE)
    for key, value in {"URL": url, "TAG": tag, "COMMIT": commit, "LABEL": label, "CODE": code}.items():
        module = module.replace(f"@{key}@", value)
    if re.search(r"@[A-Z]+@", module):
        sys.exit(f"{MODULE}: a placeholder is left unfilled")
    with open(os.path.join(flathub, MODULE), "w", encoding="utf-8") as f:
        f.write(module)

    path = os.path.join(flathub, MANIFEST)
    with open(path, encoding="utf-8") as f:
        text = f.read()
    if INCLUDE not in text:
        text, count = INLINE.subn(INCLUDE, text)
        if count != 1:
            sys.exit(f"{MANIFEST}: lists no '{MODULE}' and has no inline meshtastic-desktop module last to replace")
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
        for name in GRADLE_ONLY:
            gone = os.path.join(flathub, name)
            if os.path.exists(gone):
                os.remove(gone)
        patches = os.path.join(flathub, "patches")
        if os.path.isdir(patches) and not os.listdir(patches):
            os.rmdir(patches)

    for name in SOURCES:
        shutil.copyfile(os.path.join(sources, name), os.path.join(flathub, name))
    print(f"{flathub}: {MODULE} at {tag or url} {commit}, {label} ({code})")


if __name__ == "__main__":
    main()
