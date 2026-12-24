#!/usr/bin/env python3
"""Writes kitejs-rhino/.../NormalizationTables.kt, the data of String.prototype.normalize (#135).

ECMAScript 2015, 21.1.3.12: the result is the normalization form of Unicode Standard Annex 15.
Common Kotlin has no normalizer, so the engine carries the one-level decompositions, the
canonical combining classes and the full composition exclusions of the UCD:

    python3 tools/unicode/generate_normalization_tables.py [folder with the files of the pinned version]
"""
import ucd

OUT = ucd.SOURCES / "NormalizationTables.kt"
PART = 40000


def main():
    decomp, ccc = [], []
    for line in ucd.text("UnicodeData.txt").splitlines():
        f = line.split(";")
        cp = int(f[0], 16)
        if f[3] != "0":
            ccc.append((cp, int(f[3])))
        d = f[5]
        if d:
            compat = d.startswith("<")
            if compat:
                d = d.split(">", 1)[1].strip()
            parts = ".".join(format(int(x, 16), "x") for x in d.split())
            decomp.append(format(cp, "x") + (":k" if compat else ":") + parts)
    excl = ucd.properties("DerivedNormalizationProps.txt")["Full_Composition_Exclusion"]

    def runs(pairs):
        # ccc in runs: start, end, class
        out = []
        for cp, c in sorted(pairs):
            if out and out[-1][1] == cp - 1 and out[-1][2] == c:
                out[-1][1] = cp
            else:
                out.append([cp, cp, c])
        return ";".join(f"{a:x}-{b:x}:{c}" for a, b, c in out)

    def ranges(cps):
        return ",".join(f"{a:x}-{b:x}" for a, b in ucd.ranges(cps))

    def parts(text, name):
        chunks = [text[i:i + PART] for i in range(0, len(text), PART)]
        consts = []
        for k, c in enumerate(chunks):
            consts.append(f"    private const val {name}_{k}: String =\n{ucd.literal(c)}\n")
        joined = " + ".join(f"{name}_{k}" for k in range(len(chunks)))
        return "".join(consts), joined

    d_consts, d_join = parts(";".join(decomp), "DECOMPOSITIONS")
    c_consts, c_join = parts(runs(ccc), "COMBINING_CLASSES")
    e_consts, e_join = parts(ranges(excl), "COMPOSITION_EXCLUSIONS")
    text = ucd.HEADER + f'''// Written by tools/unicode/generate_normalization_tables.py from the Unicode Character Database {ucd.VERSION}.

/**
 * The normalization data of the Unicode Character Database {ucd.VERSION}: each code point's one-level
 * decomposition, `k` marking a compatibility one; the canonical combining classes, as runs of
 * code points with one class; and the code points of Full_Composition_Exclusion (UAX #15; #135).
 * The values are hexadecimal. Each table is split in parts, as a class file holds no string
 * constant over 64 KB.
 */
internal object NormalizationTables {{

    val DECOMPOSITIONS: String get() = {d_join}

    val COMBINING_CLASSES: String get() = {c_join}

    val COMPOSITION_EXCLUSIONS: String get() = {e_join}

{d_consts}
{c_consts}
{e_consts}}}
'''
    OUT.write_text(text, encoding="utf-8")


if __name__ == "__main__":
    main()
