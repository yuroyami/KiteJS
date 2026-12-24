#!/usr/bin/env python3
"""Writes kitejs-rhino/.../CaseTables.kt, the case mappings that String.prototype.toLowerCase and
toUpperCase use, from the Unicode Character Database (#136).

ECMAScript 2015, 21.1.3.22 asks for the full, locale-insensitive case mappings of the UCD,
SpecialCasing.txt included. They come from the platform otherwise, and the targets disagree, so
the engine carries its own:

    python3 tools/unicode/generate_case_tables.py [folder with the files of the pinned version]
"""
import ucd

OUT = ucd.SOURCES / "CaseTables.kt"


def main():
    lower, upper = {}, {}
    for line in ucd.text("UnicodeData.txt").splitlines():
        f = line.split(";")
        cp = int(f[0], 16)
        if f[12]:
            upper[cp] = [int(f[12], 16)]
        if f[13]:
            lower[cp] = [int(f[13], 16)]
    # Ranges of UnicodeData (First, Last) map nothing, so the plain rows are all there is.
    for f in ucd.rows("SpecialCasing.txt"):
        if len(f) > 4 and f[4]:
            continue  # Final_Sigma is in code; the others need a locale (21.1.3.22)
        cp = int(f[0], 16)
        lower[cp] = [int(x, 16) for x in f[1].split()]
        upper[cp] = [int(x, 16) for x in f[3].split()]

    def table(m):
        return [format(cp, "x") + ":" + ".".join(format(x, "x") for x in m[cp]) for cp in sorted(m) if m[cp] != [cp]]

    derived = ucd.properties("DerivedCoreProperties.txt")

    def ranges(prop):
        return ",".join(f"{a:x}-{b:x}" for a, b in ucd.ranges(derived[prop]))

    def chunks(rows, width=100):
        lines, cur = [], ""
        for r in rows:
            piece = r + ";"
            if len(cur) + len(piece) > width:
                lines.append(cur)
                cur = ""
            cur += piece
        if cur:
            lines.append(cur)
        return " +\n".join(f'        "{l}"' for l in lines)

    lo, up = table(lower), table(upper)
    text = ucd.HEADER + f'''// Written by tools/unicode/generate_case_tables.py from the Unicode Character Database {ucd.VERSION}.

/**
 * The full, locale-insensitive case mappings of the Unicode Character Database {ucd.VERSION}, its
 * SpecialCasing.txt included, and the Cased and Case_Ignorable properties that the Final_Sigma
 * condition reads (ECMAScript 2015, 21.1.3.22; Unicode, 3.13). Each row is a code point and its
 * mapping, in hexadecimal; a code point with no row maps to itself (#136).
 */
internal object CaseTables {{

    /** {len(lo)} rows. */
    const val LOWER: String =
{chunks(lo)}

    /** {len(up)} rows. */
    const val UPPER: String =
{chunks(up)}

    /** Inclusive ranges of the Cased property. */
    const val CASED: String =
{ucd.literal(ranges("Cased"))}

    /** Inclusive ranges of the Case_Ignorable property. */
    const val CASE_IGNORABLE: String =
{ucd.literal(ranges("Case_Ignorable"))}
}}
'''
    OUT.write_text(text, encoding="utf-8")


if __name__ == "__main__":
    main()
