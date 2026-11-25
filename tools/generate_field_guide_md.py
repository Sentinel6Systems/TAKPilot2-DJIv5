#!/usr/bin/env python3
"""
Generate the printable Field Guide markdown from the in-app guide.

A handout kept by hand drifts from the app: it ends up showing a Pre-Flight order or a battery
band the app no longer uses. This script re-prints the guide from the source of truth,
FieldGuideActivity.kt, so the two cannot disagree.

Usage:
    python3 tools/generate_field_guide_md.py [output.md]

Default output is FieldGuide.md at the repository root. The header of the handout names the
version and the branch it was made from, and the script says so when it replaces a handout
from a different branch.

The guide is a set of tabs. `buildTab` in the activity maps each GuideTab to one `tab…`
function. This script prints those functions in the order of the rail (FieldGuideTabs.kt),
each under the name of its tab, with a contents list at the top.

The parser reads the builder calls (title/lede/sub/body/bullet/steps/table/note/warn/entry)
in source order. It is deliberately strict: an unknown string template or an unparsable argument
raises instead of writing a plausible-looking file with a hole in it. A silent hole is how the
old copy became wrong.
"""

import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
GUIDE = os.path.join(REPO, "app/src/main/java/com/dji/sdk/sample/takpilot2/FieldGuideActivity.kt")
TABS = os.path.join(REPO, "app/src/main/java/com/dji/sdk/sample/takpilot2/FieldGuideTabs.kt")
TAK_PKG = os.path.join(REPO, "app/src/main/java/com/dji/sdk/sample/tak")
BUILD_GRADLE = os.path.join(REPO, "app/build.gradle")

CALLS = ("title", "lede", "sub", "body", "bullet", "steps", "table", "note", "warn", "entry",
         "divider")

# The cells of one table row are divided by this, in the guide's source and here.
CELL = " | "


def tab_labels(src):
    """(NAME, label) of each GuideTab, in rail order: `NAME("Label", GROUP)` in FieldGuideTabs.kt."""
    body = src[src.index("enum class GuideTab"):]
    body = body[:body.index("\n}")]
    return re.findall(r'(?m)^\s+([A-Z_]+)\("([^"]+)",', body)


def tab_funs(src):
    """The `tab…` function of each tab, by the NAME of its GuideTab: the branches of
    `buildTab`'s `when`.

    ⚠ BY NAME, NOT BY POSITION. The `when` compiles in any order, so a branch that is moved
    must not put one tab's text under the heading of a different tab.

    ⚠ A tab function that `buildTab` does not name is not in the application and not in the
    handout. A branch that does not fit the pattern is an error here, not a missing tab.
    """
    body = extract_fun(src, "buildTab")
    pairs = re.findall(r"GuideTab\.(\w+)\s*->\s*(tab\w+)\(\)", body)
    funs = dict(pairs)
    if len(pairs) != body.count("->") or len(funs) != len(pairs):
        raise ValueError("buildTab has a branch that is not `GuideTab.X -> tabY()`, "
                         "or two branches for one tab")
    return funs


def extract_fun(src, name):
    """The body of `private fun name(...) { ... }`, by brace matching."""
    m = re.search(r"\bfun %s\(" % re.escape(name), src)
    if not m:
        raise ValueError("no function %s" % name)
    open_brace = src.index("{", balanced(src, src.index("(", m.start())) - 1)
    depth, i = 0, open_brace
    while i < len(src):
        j = skip_comment(src, i)
        if j != i:
            i = j
            continue
        c = src[i]
        if c == '"':
            i = skip_string(src, i)
            continue
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return src[open_brace + 1:i]
        i += 1
    raise ValueError("unbalanced braces in %s" % name)


def scan_constants():
    """`const val NAME = "value"` across the tak package, for resolving ${...} templates."""
    consts = {}
    for name in os.listdir(TAK_PKG):
        if not name.endswith(".kt"):
            continue
        with open(os.path.join(TAK_PKG, name), encoding="utf-8") as fh:
            for m in re.finditer(r'const val (\w+)\s*=\s*"([^"]*)"', fh.read()):
                consts[m.group(1)] = m.group(2)
    return consts


def skip_comment(src, i):
    """If src[i:] starts a `//` or `/* */` comment, the index just past it; else `i` unchanged.

    Every scanning loop below used to check only for `"` — a `"` inside a `// comment` (this
    file is full of prose-heavy inline comments, and a quoted word or example string in one is
    natural writing) was read as the start of a real string literal. The scanner then hunted
    for a closing `"` wherever the next one happened to be, silently corrupting brace/paren
    depth tracking and literal extraction for everything after it. Comments must be skipped
    BEFORE the string check, not treated as ordinary source text.
    """
    if src[i:i + 2] == "//":
        end = src.find("\n", i)
        return len(src) if end == -1 else end + 1
    if src[i:i + 2] == "/*":
        end = src.find("*/", i + 2)
        if end == -1:
            raise ValueError("unterminated block comment")
        return end + 2
    return i


def skip_string(src, i):
    """Index just past the string literal starting at src[i] == '"'."""
    i += 1
    while i < len(src):
        if src[i] == "\\":
            i += 2
            continue
        if src[i] == '"':
            return i + 1
        i += 1
    raise ValueError("unterminated string literal")


def balanced(src, open_idx):
    """Index just past the ')' matching the '(' at open_idx, ignoring parens inside strings."""
    depth = 0
    i = open_idx
    while i < len(src):
        j = skip_comment(src, i)
        if j != i:
            i = j
            continue
        c = src[i]
        if c == '"':
            i = skip_string(src, i)
            continue
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    raise ValueError("unbalanced parentheses")


def split_args(src):
    """Split an argument list on top-level commas, respecting strings and nesting."""
    args, depth, start, i = [], 0, 0, 0
    while i < len(src):
        j = skip_comment(src, i)
        if j != i:
            i = j
            continue
        c = src[i]
        if c == '"':
            i = skip_string(src, i)
            continue
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        elif c == "," and depth == 0:
            args.append(src[start:i])
            start = i + 1
        i += 1
    tail = src[start:]
    if tail.strip():
        args.append(tail)
    return args


def literals(src):
    """Every string literal in source order, unescaped."""
    out, i = [], 0
    while i < len(src):
        j = skip_comment(src, i)
        if j != i:
            i = j
            continue
        if src[i] == '"':
            end = skip_string(src, i)
            out.append(src[i + 1:end - 1])
            i = end
            continue
        i += 1
    return out


def unescape(text, consts):
    text = text.replace("\\n", "\n").replace('\\"', '"').replace("\\\\", "\\")
    # ${a.b.CONST} -> its value. Unknown templates are a hard error on purpose.
    def sub(m):
        key = m.group(1).split(".")[-1]
        if key not in consts:
            raise ValueError("cannot resolve template ${%s}" % m.group(1))
        return consts[key]
    return re.sub(r"\$\{([\w.]+)\}", sub, text)


def joined(arg, consts):
    """A Kotlin "a" + "b" concatenation, flattened, and safe to print as Markdown.

    ⚠ `<` IS ESCAPED. A placeholder such as <CALLSIGN> is an HTML tag to a Markdown viewer,
    which then shows nothing where the word was.
    """
    return unescape("".join(literals(arg)), consts).replace("<", "\\<")


def caption_side(pair_src):
    """The right-hand side of a top-level `icon(...) to "Caption"` infix pair — respecting
    strings/comments/nesting, so a string literal inside the icon-constructor call's own
    arguments (e.g. `zoomPill("1X") to "Normal"`) is never mistaken for part of the caption.
    Falls back to the whole expression if no top-level ` to ` is found (defensive; every entry
    icon list is a `to` pair in practice)."""
    depth, i = 0, 0
    while i < len(pair_src):
        j = skip_comment(pair_src, i)
        if j != i:
            i = j
            continue
        c = pair_src[i]
        if c == '"':
            i = skip_string(pair_src, i)
            continue
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
        elif depth == 0 and pair_src[i:i + 4] == " to ":
            return pair_src[i + 4:]
        i += 1
    return pair_src


def parse(src, consts, full=None):
    """The builder calls from `src`, in source order, as (kind, payload)."""
    full = src if full is None else full
    items, i = [], 0
    pattern = re.compile(r"\b(%s)\(" % "|".join(CALLS))
    while i < len(src):
        m = pattern.search(src, i)
        if not m:
            break
        # Skip the declarations themselves ("private fun body(") and KDoc references.
        line_start = src.rfind("\n", 0, m.start()) + 1
        line = src[line_start:m.start()]
        if "fun " in line or line.strip().startswith("*"):
            i = m.end()
            continue
        open_idx = m.end() - 1
        end = balanced(src, open_idx)
        inner = src[open_idx + 1:end - 1]
        kind = m.group(1)
        if kind == "divider":
            items.append((kind, ""))
        elif kind == "entry":
            args = split_args(inner)
            if len(args) < 3:
                raise ValueError("entry() with %d args near: %s" % (len(args), inner[:60]))
            # Only the RHS of the `icon(...) to "Caption"` pair — literals(a)[-1] used to grab
            # just the last string literal in the WHOLE pair expression, which happened to work
            # when the icon constructor took no string args, but silently dropped an earlier
            # piece of a genuinely concatenated caption (e.g. "Off (" + SOME_CONST + ")"). Using
            # joined() on the raw pair (not shown) would have gone too far the other way and
            # pulled in string args from the icon constructor itself (e.g. `zoomPill("1X")`).
            # caption_side() isolates just the caption half first.
            captions = [
                joined(caption_side(a), consts)
                for a in split_args(_strip_list(args[0]))
                if literals(caption_side(a))
            ]
            caveats = [joined(a, consts) for a in split_args(_strip_list(args[3]))] if len(args) > 3 else []
            items.append((kind, {
                "captions": captions,   # already unescaped by joined() above
                "name": joined(args[1], consts),
                "what": joined(args[2], consts),
                "caveats": [c for c in caveats if c],
            }))
        elif kind in ("steps", "table"):
            rows = [joined(a, consts) for a in split_args(inner)]
            if not rows or not all(rows):
                raise ValueError("%s() with an empty argument near: %s" % (kind, inner[:60]))
            if kind == "table":
                rows = [[c.strip() for c in r.split(CELL)] for r in rows]
                if len(rows) < 2 or len({len(r) for r in rows}) != 1:
                    raise ValueError("table() rows differ in length near: %s" % inner[:60])
            items.append((kind, rows))
        else:
            items.append((kind, joined(inner, consts)))
        i = end
    return items


def strip_leading(src):
    """Strip leading whitespace AND leading `//`/`/* */` comments — repeatedly, since a
    comment can be followed by more whitespace and another comment."""
    i = 0
    while True:
        while i < len(src) and src[i].isspace():
            i += 1
        j = skip_comment(src, i)
        if j == i:
            return src[i:]
        i = j


def _strip_list(arg):
    """`listOf( ... )` -> its contents; `emptyList()` -> empty."""
    # strip_leading(), not arg.strip() — an explanatory `// comment` placed before `listOf(`
    # inside the entry() call (this file's own doc style, used liberally elsewhere) used to
    # defeat this regex silently: it's anchored at the start of the string, a leading comment
    # is not whitespace, so `listOf` never matched and the icon list vanished with no error.
    # Found via a field report of a Field Guide entry rendering with no icon at all.
    arg = strip_leading(arg).rstrip()
    if arg.startswith("emptyList"):
        return ""
    m = re.match(r"listOf\s*\(", arg)
    if not m:
        return ""
    return arg[m.end():arg.rindex(")")]


def render_prose(text):
    """Paragraphs on blank lines; single newlines kept as hard breaks; '- ' lines as lists."""
    out = []
    for block in text.split("\n\n"):
        lines = [ln for ln in block.split("\n") if ln.strip()]
        if not lines:
            continue
        rendered, in_list = [], False
        for ln in lines:
            is_item = ln.lstrip().startswith("- ")
            if is_item and not in_list:
                if rendered:
                    # A hard break before a blank line does nothing — drop the trailing spaces.
                    rendered[-1] = rendered[-1].rstrip()
                    rendered.append("")       # markdown needs a blank line before a list
                in_list = True
            elif not is_item and in_list:
                rendered.append("")
                in_list = False
            rendered.append(ln if is_item else ln + "  ")
        # Trailing hard-break spaces on the last line of a paragraph are noise.
        while rendered and not rendered[-1].strip():
            rendered.pop()
        if rendered:
            rendered[-1] = rendered[-1].rstrip()
        out.append("\n".join(rendered))
    return "\n\n".join(out)


SOURCE_LINE = "Made from: "


def source_id():
    """What the handout describes: the version name and the git branch.

    ⚠ THE BRANCH IS PART OF IT. The version name does not change between branches, so without
    the branch a handout from a different branch reads as the released guide. No build number and no date:
    the same guide text must give the same file.
    """
    with open(BUILD_GRADLE, encoding="utf-8") as fh:
        name = re.search(r'versionName\s+"([^"]+)"', fh.read())
    try:
        branch = subprocess.run(
            ["git", "-C", REPO, "rev-parse", "--abbrev-ref", "HEAD"],
            capture_output=True, text=True, check=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        branch = ""
    return "version %s, branch %s" % (name.group(1) if name else "unknown", branch or "unknown")


def source_of(path):
    """The `Made from:` text of a handout that is on disk, or None."""
    try:
        with open(path, encoding="utf-8") as fh:
            head = fh.read(2000)
    except OSError:
        return None
    m = re.search(r"(?m)^%s(.*)$" % re.escape(SOURCE_LINE), head)
    return m.group(1).strip() if m else None


def main():
    dest = sys.argv[1] if len(sys.argv) > 1 else os.path.join(REPO, "FieldGuide.md")
    with open(GUIDE, encoding="utf-8") as fh:
        src = fh.read()

    with open(TABS, encoding="utf-8") as fh:
        tabs = tab_labels(fh.read())
    labels = [label for _, label in tabs]
    funs = tab_funs(src)
    if not tabs or {name for name, _ in tabs} != set(funs):
        raise SystemExit("the tabs of FieldGuideTabs.kt are not the branches of buildTab: %s" %
                         sorted({name for name, _ in tabs} ^ set(funs)))

    consts = scan_constants()
    items = []
    for name, label in tabs:
        fun = funs[name]
        tab = parse(extract_fun(src, fun), consts, src)
        if not tab:
            raise SystemExit("tab %s (%s) has no text" % (label, fun))
        # The first tab opens with the guide's title; every other tab with its own name.
        if tab[0][0] != "title":
            items.append(("section", label))
        items += tab
    if not any(k == "entry" for k, _ in items):
        raise SystemExit("parsed no control entries — the guide's structure changed")

    source = source_id()
    before = source_of(dest)
    if before and before.rsplit("branch ", 1)[-1] != source.rsplit("branch ", 1)[-1]:
        print("NOTE: this replaces a handout made from a different branch (%s)." % before)

    md = [
        "<!--",
        "Verbatim copy of the in-app Pilot Field Guide (Home > FIELD GUIDE).",
        "",
        "GENERATED FROM SOURCE - do not edit this file by hand. The source of truth is",
        "app/src/main/java/com/dji/sdk/sample/takpilot2/FieldGuideActivity.kt.",
        "",
        "Regenerate with:",
        "    python3 tools/generate_field_guide_md.py",
        "",
        "The guide text is written in ASD-STE100 Simplified Technical English. See the",
        "KDoc on FieldGuideActivity for the rule set to hold edits to.",
        "",
        SOURCE_LINE + source,
        "-->",
        "",
    ]

    for kind, payload in items:
        if kind == "title":
            md += ["# %s" % payload, ""]
        elif kind == "lede":
            md += ["*%s*" % payload, ""]
            md += ["**Contents:** " + " · ".join(labels), ""]
        elif kind == "section":
            md += ["## %s" % payload, ""]
        elif kind == "sub":
            md += ["### %s" % payload, ""]
        elif kind == "divider":
            md += ["---", ""]
        elif kind == "body":
            md += [render_prose(payload), ""]
        elif kind == "bullet":
            md += ["- %s" % payload, ""]
        elif kind == "steps":
            md += ["%d. %s" % (n, line) for n, line in enumerate(payload, 1)] + [""]
        elif kind == "table":
            md += ["| %s |" % " | ".join(payload[0]),
                   "|%s|" % "|".join(["---"] * len(payload[0]))]
            md += ["| %s |" % " | ".join(row) for row in payload[1:]]
            md += [""]
        elif kind == "note":
            md += ["> **NOTE** — %s" % payload.replace("\n", " "), ""]
        elif kind == "warn":
            md += ["> **⚠ WARNING** — %s" % payload.replace("\n", " "), ""]
        elif kind == "entry":
            md += ["#### %s" % payload["name"], ""]
            if payload["captions"]:
                md += ["*Icon states shown: %s*" % " · ".join(payload["captions"]), ""]
            md += [render_prose(payload["what"]), ""]
            for c in payload["caveats"]:
                md += ["> **!** %s" % c.replace("\n", " "), ""]

    # Collapse the runs of blank lines that consecutive bullets leave behind.
    text = re.sub(r"\n{3,}", "\n\n", "\n".join(md)).rstrip() + "\n"
    text = re.sub(r"(?m)^- (.*)\n\n(?=- )", r"- \1\n", text)

    with open(dest, "w", encoding="utf-8") as fh:
        fh.write(text)
    print("wrote %s (%d bytes, %d tabs, %d entries)" % (
        dest, len(text), len(labels), sum(1 for k, _ in items if k == "entry")))


if __name__ == "__main__":
    main()
