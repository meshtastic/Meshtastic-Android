"""How much of a translated docs page is still its English source.

english_share() is the share of a page's prose characters whose segment also
appears, verbatim, in the English page. A segment is a sentence or a table
cell, compared after emphasis markers, table padding and runs of whitespace are
normalized away, so Crowdin's reformatting of an untranslated page still counts
as English. Front matter and fenced code blocks are not prose and are skipped.

A page is translated when its share is under GATE. The in-app bundle
(scripts/spike-sync-docs-resources.sh) and the site's search index and language
switcher (scripts/docs/sync-locale-front-matter.py) both use is_translated().
"""

from __future__ import annotations

import re

GATE = 0.5

FENCE = re.compile(r"^\s*(```|~~~)")
BLOCK_START = re.compile(r"^(#{1,6}\s|[-*+]\s|\d+[.)]\s|>|\||<|\{[%{])")
MARKER = re.compile(r"^(#{1,6}\s+|>\s*|[-*+]\s+|\d+[.)]\s+)+")
SENTENCE_END = re.compile(r"(?<=[.!?。！？])\s+")
EMPHASIS = re.compile(r"\*+|(?<!\w)_+|_+(?!\w)")
SPACE = re.compile(r"\s+")


def body(text: str) -> list[str]:
    """The page's lines without front matter or fenced code."""
    lines = text.replace("\r\n", "\n").split("\n")
    if lines and lines[0].rstrip() == "---":
        close = next((i for i in range(1, len(lines)) if lines[i].rstrip() in ("---", "...")), None)
        if close is not None:
            lines = lines[close + 1 :]
    out, fenced = [], False
    for line in lines:
        if FENCE.match(line):
            fenced = not fenced
        elif not fenced:
            out.append(line)
    return out


def blocks(lines: list[str]) -> list[str]:
    """Paragraphs, list items, headings and table rows, each joined onto one line."""
    out: list[str] = []
    joinable = False
    for line in lines:
        stripped = line.strip()
        if not stripped:
            joinable = False
        elif joinable and not BLOCK_START.match(stripped):
            out[-1] += " " + stripped
        else:
            out.append(stripped)
            joinable = not stripped.startswith(("|", "#", "<", "{%", "{{"))
    return out


def normalize(segment: str) -> str:
    return SPACE.sub(" ", EMPHASIS.sub("", segment)).strip()


def segments(text: str) -> list[str]:
    out = []
    for block in blocks(body(text)):
        if block.startswith("|"):
            parts = block.strip("|").split("|")
        else:
            parts = SENTENCE_END.split(MARKER.sub("", block))
        out.extend(s for s in (normalize(p) for p in parts) if any(c.isalpha() for c in s))
    return out


def english_share(translated: str, english: str) -> float:
    """0.0 when no prose segment matches English, 1.0 when all do or the page has no prose."""
    source = set(segments(english))
    segs = segments(translated)
    total = sum(len(s) for s in segs)
    return 1.0 if total == 0 else sum(len(s) for s in segs if s in source) / total


def is_translated(translated: str, english: str | None) -> bool:
    """A page with no English twin has nothing to be a copy of, so it counts as translated."""
    return english is None or english_share(translated, english) < GATE
