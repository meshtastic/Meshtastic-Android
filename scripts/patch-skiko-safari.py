#!/usr/bin/env python3
"""Keep a built web distribution from rendering a blank page in Safari 27.2 (WebKit bug 329421).

skiko.mjs exports each Skia call as a JavaScript tail call into Wasm, and that WebKit can corrupt the float arguments of
such a call. A call inside `try` is never a tail call, so each wrapper is rewritten to make its call there. Fails when
skiko.mjs no longer has the wrappers it knows, or has some it would miss. Running it twice changes nothing. Drop it when
Skiko or the supported Safari versions no longer need it: https://youtrack.jetbrains.com/issue/CMP-10986

    scripts/patch-skiko-safari.py <distribution dir>
"""
import pathlib
import re
import sys

WRAPPER = re.compile(r'\(\.\.\.a\) => \((\w+) = loadedWasm\._\["\1"\]\)\(\.\.\.a\)')
PATCHED = re.compile(r'\(\.\.\.a\) => \{ try \{ return \((\w+) = loadedWasm\._\["\1"\]\)\(\.\.\.a\) \} catch')
EXPORT = re.compile(r'loadedWasm\._\["\w+"\]')


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    skiko = pathlib.Path(sys.argv[1]) / "skiko.mjs"
    text = WRAPPER.sub(
        lambda m: f'(...a) => {{ try {{ return ({m[1]} = loadedWasm._["{m[1]}"])(...a) }} catch (e) {{ throw e }} }}',
        skiko.read_text(),
    )
    patched, exports = len(PATCHED.findall(text)), len(EXPORT.findall(text))
    if patched == 0 or patched != exports:
        print(f"{skiko}: {patched} of {exports} Wasm calls match the known wrapper; its format changed", file=sys.stderr)
        return 1
    skiko.write_text(text)
    print(f"skiko.mjs: {patched} Wasm calls kept out of tail position")
    return 0


if __name__ == "__main__":
    sys.exit(main())
