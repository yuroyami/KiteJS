#!/usr/bin/env python3
"""Writes kitejs-rhino/.../UnicodeTables.kt, the properties that the lexer and the regular
expressions read: the general category, the scripts and their extensions, every binary property and
property of strings that ECMA-262 lists, and the simple case folding.

    python3 tools/unicode/generate_unicode_tables.py [folder with the files of the pinned version]
"""
import ucd

OUT = ucd.SOURCES / "UnicodeTables.kt"

# The numbers that java.lang.Character.getType answers, which Characters.kt names.
CATEGORIES = {
    "Cn": 0, "Lu": 1, "Ll": 2, "Lt": 3, "Lm": 4, "Lo": 5, "Mn": 6, "Me": 7, "Mc": 8, "Nd": 9, "Nl": 10,
    "No": 11, "Zs": 12, "Zl": 13, "Zp": 14, "Cc": 15, "Cf": 16, "Co": 18, "Cs": 19, "Pd": 20, "Ps": 21,
    "Pe": 22, "Pc": 23, "Po": 24, "Sm": 25, "Sc": 26, "Sk": 27, "So": 28, "Pi": 29, "Pf": 30,
}

# ECMAScript 2025, table 67, without Any, ASCII and Assigned, which UnicodeProperties.kt computes.
BINARY = """
ASCII_Hex_Digit AHex|Alphabetic Alpha|Bidi_Control Bidi_C|Bidi_Mirrored Bidi_M|Case_Ignorable CI|Cased|
Changes_When_Casefolded CWCF|Changes_When_Casemapped CWCM|Changes_When_Lowercased CWL|
Changes_When_NFKC_Casefolded CWKCF|Changes_When_Titlecased CWT|Changes_When_Uppercased CWU|Dash|
Default_Ignorable_Code_Point DI|Deprecated Dep|Diacritic Dia|Emoji|Emoji_Component EComp|
Emoji_Modifier EMod|Emoji_Modifier_Base EBase|Emoji_Presentation EPres|Extended_Pictographic ExtPict|
Extender Ext|Grapheme_Base Gr_Base|Grapheme_Extend Gr_Ext|Hex_Digit Hex|IDS_Binary_Operator IDSB|
IDS_Trinary_Operator IDST|ID_Continue IDC|ID_Start IDS|Ideographic Ideo|Join_Control Join_C|
Logical_Order_Exception LOE|Lowercase Lower|Math|Noncharacter_Code_Point NChar|Pattern_Syntax Pat_Syn|
Pattern_White_Space Pat_WS|Quotation_Mark QMark|Radical|Regional_Indicator RI|Sentence_Terminal STerm|
Soft_Dotted SD|Terminal_Punctuation Term|Unified_Ideograph UIdeo|Uppercase Upper|Variation_Selector VS|
White_Space space|XID_Continue XIDC|XID_Start XIDS
"""

# ECMAScript 2025, table 68.
STRINGS = [
    "Basic_Emoji", "Emoji_Keycap_Sequence", "RGI_Emoji_Modifier_Sequence", "RGI_Emoji_Flag_Sequence",
    "RGI_Emoji_Tag_Sequence", "RGI_Emoji_ZWJ_Sequence",
]

DIGITS = "0123456789abcdefghijklmnopqrstuvwxyz"


def base36(n):
    out = ""
    while True:
        n, digit = divmod(n, 36)
        out = DIGITS[digit] + out
        if n == 0:
            return out


def steps(numbers):
    """A rising list of numbers: the first one, then the distance from each to the next, in base 36."""
    out, last = [], 0
    for n in numbers:
        out.append(base36(n - last))
        last = n
    return ",".join(out)


def runs(values):
    """The start of each run of code points with one value, and the value."""
    starts, held = [], []
    for cp, value in enumerate(values):
        if not held or held[-1] != value:
            starts.append(cp)
            held.append(value)
    return steps(starts), ",".join(base36(v) for v in held)


def main():
    category = ["Cn"] * 0x110000
    mirrored = set()
    first = None
    for f in (line.split(";") for line in ucd.text("UnicodeData.txt").splitlines()):
        cp = int(f[0], 16)
        begin = cp
        if f[1].endswith(", First>"):
            first = cp
            continue
        if f[1].endswith(", Last>"):
            begin = first
        for each in range(begin, cp + 1):
            category[each] = f[2]
        if f[9] == "Y":
            mirrored.update(range(begin, cp + 1))
    category_starts, category_values = runs([CATEGORIES[c] for c in category])

    aliases = {}
    for f in ucd.rows("PropertyValueAliases.txt"):
        if f[0] == "sc":
            aliases[f[2]] = [f[2], f[1]] + f[3:]
    order = {name: index for index, name in enumerate(aliases)}
    short = {names[1]: name for name, names in aliases.items()}
    script = [order["Unknown"]] * 0x110000
    for f in ucd.rows("Scripts.txt"):
        a, b = ucd.span(f[0])
        for cp in range(a, b + 1):
            script[cp] = order[f[1]]
    script_starts, script_values = runs(script)
    extensions = []
    for f in ucd.rows("ScriptExtensions.txt"):
        a, b = ucd.span(f[0])
        extensions.append((a, b, sorted(order[short[s]] for s in f[1].split())))
    extensions.sort()

    binary = ucd.properties("PropList.txt", "DerivedCoreProperties.txt", "DerivedNormalizationProps.txt", "emoji-data.txt")
    binary["Bidi_Mirrored"] = mirrored
    names = [entry.split() for entry in BINARY.replace("\n", "").split("|")]

    strings = {name: [] for name in STRINGS}
    for file in ("emoji-sequences.txt", "emoji-zwj-sequences.txt"):
        for f in ucd.rows(file):
            if ".." in f[0]:
                a, b = ucd.span(f[0])
                strings[f[1]].extend([cp] for cp in range(a, b + 1))
            else:
                strings[f[1]].append([int(x, 16) for x in f[0].split()])

    folding = {int(f[0], 16): int(f[2], 16) for f in ucd.rows("CaseFolding.txt") if f[1] in ("C", "S")}
    folded = sorted(folding)

    out = [ucd.HEADER, f'''// Written by tools/unicode/generate_unicode_tables.py from the Unicode Character Database {ucd.VERSION}.

/**
 * The properties of the Unicode Character Database {ucd.VERSION} that the lexer and the regular
 * expressions read. Every target reads the same tables, so a script gets one answer everywhere.
 *
 * A number is written in base 36. A rising list holds the distance from each number to the next.
 * [UnicodeProperties][io.github.yuroyami.kitejs.rhino.regexp.UnicodeProperties] and [Characters] read
 * the tables, and [UnicodeData] decodes them.
 */
internal object UnicodeTables {{

    /** The first code point of each run with one general category, a rising list. */
    const val CATEGORY_STARTS: String =
{ucd.literal(category_starts)}

    /** The category of each run, in the numbering of [Characters.getType]. */
    const val CATEGORY_VALUES: String =
{ucd.literal(category_values)}

    /** Each script: its long name, its short name, and other names. Its place is its number. */
    const val SCRIPT_NAMES: String =
{ucd.literal(",".join(".".join(n) for n in aliases.values()))}

    /** The first code point of each run with one script, a rising list. */
    const val SCRIPT_STARTS: String =
{ucd.literal(script_starts)}

    /** The number of the script of each run. */
    const val SCRIPT_VALUES: String =
{ucd.literal(script_values)}

    /** The inclusive ranges whose Script_Extensions differ from their Script, a rising list. */
    const val EXTENSION_RANGES: String =
{ucd.literal(steps([cp for a, b, _ in extensions for cp in (a, b)]))}

    /** The numbers of the scripts of each of those ranges. */
    const val EXTENSION_VALUES: String =
{ucd.literal(",".join(".".join(base36(s) for s in scripts) for _, _, scripts in extensions))}

    /** The code points that the simple case folding changes, a rising list. */
    const val FOLDING_KEYS: String =
{ucd.literal(steps(folded))}

    /** What each of them folds to. */
    const val FOLDING_VALUES: String =
{ucd.literal(",".join(base36(folding[cp]) for cp in folded))}

    /** Each binary property: its names, and its inclusive ranges as a rising list. */
    val BINARY: Array<Pair<String, String>> get() = arrayOf(
''']
    for entry in names:
        found = binary[entry[0]]
        out.append(f'        "{".".join(entry)}" to {entry[0].upper()},\n')
    out.append('''    )

    /** Each property of strings: its name, and its strings, whose code points a dot separates. */
    val STRINGS: Array<Pair<String, String>> get() = arrayOf(
''')
    for name in STRINGS:
        out.append(f'        "{name}" to {name.upper()},\n')
    out.append("    )\n")
    for entry in names:
        content = steps([cp for pair in ucd.ranges(binary[entry[0]]) for cp in pair])
        out.append(f"\n    const val {entry[0].upper()}: String =\n{ucd.literal(content)}\n")
    for name in STRINGS:
        content = ",".join(".".join(base36(cp) for cp in s) for s in strings[name])
        out.append(f"\n    const val {name.upper()}: String =\n{ucd.literal(content)}\n")
    out.append("}\n")
    OUT.write_text("".join(out), encoding="utf-8")


if __name__ == "__main__":
    main()
