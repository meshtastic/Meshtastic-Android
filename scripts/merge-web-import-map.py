#!/usr/bin/env python3
"""Merge webApp/import-map.json into the import map the Toolchain generates for a built web distribution.

The Toolchain writes one import map for its npm packages, inside import-map-loader.js. The scripts the app also needs
(MapLibre's engine, which a klib embeds and scripts/unpack-web-map-engine.sh puts in the site) are named in
webApp/import-map.json, and their entries join that same map here, so index.html carries a single import map that browsers before Chrome 133, Safari 18.4
and Firefox 135 accept. Running it twice changes nothing.

    scripts/merge-web-import-map.py <distribution dir>
"""
import json
import pathlib
import re
import sys

PATTERN = re.compile(r"(JSON\.stringify\()(\{.*\})(\);)", re.DOTALL)


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    root = pathlib.Path(__file__).resolve().parent.parent
    extra = json.loads((root / "webApp" / "import-map.json").read_text())["imports"]
    loader = pathlib.Path(sys.argv[1]) / "import-map-loader.js"
    text = loader.read_text()
    match = PATTERN.search(text)
    if match is None:
        print(f"{loader}: no import map found in the Toolchain's loader; its format changed", file=sys.stderr)
        return 1
    generated = json.loads(match.group(2))
    imports = generated.setdefault("imports", {})
    for key, value in extra.items():
        if imports.get(key, value) != value:
            print(f"{key} is already mapped to {imports[key]} by the Toolchain", file=sys.stderr)
            return 1
        imports[key] = value
    loader.write_text(text[: match.start(2)] + json.dumps(generated, indent=4) + text[match.end(2) :])
    print(f"import map: {len(imports)} entries ({len(extra)} from webApp/import-map.json)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
