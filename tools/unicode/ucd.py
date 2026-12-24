"""What the three generators of this folder share: the pinned version of the Unicode Character
Database, its files, and their parsers.

Without an argument, a generator downloads the files it needs from unicode.org, once, to
build/ucd/<version>. With one, it reads them from that folder.
"""
import pathlib
import sys
import urllib.request

# Every table of the engine moves with this one number. ICU in the Node release that wrote
# UnicodeOracle.kt must know the same version: tools/unicode/generate-unicode-oracle.mjs checks it.
VERSION = "17.0.0"

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
SOURCES = ROOT / "kitejs-rhino/src/io/github/yuroyami/kitejs/rhino"
BASE = f"https://www.unicode.org/Public/{VERSION}/"
PLACES = {
    "emoji-data.txt": "ucd/emoji/",
    "emoji-sequences.txt": "emoji/",
    "emoji-zwj-sequences.txt": "emoji/",
}

HEADER = """/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */

package io.github.yuroyami.kitejs.rhino

// GENERATED FILE. Do not edit by hand.
"""


def _folder():
    if len(sys.argv) > 1:
        return pathlib.Path(sys.argv[1])
    return ROOT / "build/ucd" / VERSION


def text(name):
    """The text of a file of the database."""
    path = _folder() / name
    if not path.exists():
        if len(sys.argv) > 1:
            raise SystemExit(f"{path} does not exist")
        path.parent.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen(BASE + PLACES.get(name, "ucd/") + name) as answer:
            data = answer.read()
        path.write_bytes(data)
    content = path.read_text(encoding="utf-8")
    first = content.split("\n", 12)[:12]
    if name != "UnicodeData.txt" and not any(VERSION in line or VERSION[:-2] in line for line in first):
        raise SystemExit(f"{path} is not of Unicode {VERSION}")
    return content


def rows(name):
    """The fields of each line that holds data, comments removed."""
    for line in text(name).splitlines():
        line = line.split("#", 1)[0].strip()
        if line:
            yield [field.strip() for field in line.split(";")]


def span(field):
    """The first and last code point of a field such as 0041 or 0041..005A."""
    first, _, last = field.partition("..")
    return int(first, 16), int(last or first, 16)


def properties(*names):
    """Each binary property in the files, as a set of code points."""
    found = {}
    for name in names:
        for fields in rows(name):
            if len(fields) == 2:
                a, b = span(fields[0])
                found.setdefault(fields[1], set()).update(range(a, b + 1))
    return found


def ranges(points):
    """The inclusive ranges of a set of code points, in order."""
    out = []
    for cp in sorted(points):
        if out and out[-1][1] == cp - 1:
            out[-1][1] = cp
        else:
            out.append([cp, cp])
    return out


def literal(content, indent=8, width=100):
    """The text as Kotlin string literals joined with +, which the compiler folds to one constant."""
    pad = " " * indent
    return " +\n".join(f'{pad}"{content[i:i + width]}"' for i in range(0, max(len(content), 1), width))
