#!/usr/bin/env python3
"""Terminal text on GitHub: the same rules as the Terminal tab of the Zip tools in A (B456 rules), run by a GitHub Action.

What it does (GitHub mode, no arguments):
  1. Reads every terminal/inbox/*.txt file of the repo (oldest name first). A text may have a few header lines
     BEFORE its "ZIPTERMINAL 2" line:
         RELEASE gv                  the release the zip goes to (default: input "release", else gv)
         ASSET GestureVolume.zip     the name the build workflow expects in that release (default: the NAME of the text)
         WORKFLOW gesturevolume.yml  the workflow to start (default: input "workflow", else gesturevolume.yml)
         SOURCE GestureVolumeB448.zip  patch this zip of sources/ (default: the newest zip of the same family as NAME)
         KEEP 3                      afterwards delete copy number 3 and every older copy of that zip family in sources/
         BUILD off                   only patch and save, do not start the build
  2. Patches the source zip with the text: FILE / EDIT / DELETE / MOVE blocks (also @@RENAME), checksums if the text has
     them. The blocks run one after another in the order written, each on the project as the one before left it, as ONE
     transaction: a path may come back as often as needed (DELETE then FILE, FILE then EDIT, MOVE then EDIT) and if any
     block fails nothing is saved. The same code checks as the Terminal run on every new or changed file.
  3. Saves the new full zip in sources/ (so the next text patches it), puts it into the release under ASSET
     and starts the build workflow, the same two things A does when it uploads a zip.
  4. Deletes the processed text file. A text that is refused is renamed to .rejected and the run fails.

Script version 2.1 = the B456 rules plus: the CodeChecks of the Zip tools (empty file, placeholder line = refusal, brackets =
warning), a stop when a newer zip with a similar name (GestureVolumeB455_Merge.zip) would be skipped, a quiet no-op for a text
that changes nothing, and a final check of the written zip against the operations.

Test on any computer, nothing is sent to GitHub:
  python3 apply_terminal.py --local SOURCE.zip TEXT.txt OUTDIR
"""
import base64
import io
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import zipfile
import zlib

HEADER_LINE = re.compile(r"^ZIPTERMINAL(\s+\d+)?$", re.I)
CRC_TOKEN = re.compile(r"^[0-9a-fA-F]{8}$")


# ----------------------------------------------------------------------------------------------- the text
def crc_hex(b):
    return "%08x" % (zlib.crc32(b) & 0xFFFFFFFF)


def crc_of(s):
    return crc_hex(s.encode("utf-8"))


def clean_path(p):
    s = p.strip().strip("`\"'")
    while s.startswith("./"):
        s = s[2:]
    return s


def is_fence(line):
    s = line.strip()
    return len(s) >= 3 and set(s) == {"`"}


def bad_path(p):
    if not p:
        return "the path is empty"
    if p.startswith("/") or "\\" in p:
        return "the path is not safe"
    if any(x in ("", "..") for x in p.split("/")):
        return "the path is not safe"
    return None


def read_until(lines, start, stop):
    j = start
    while j < len(lines):
        if lines[j].rstrip().lower() == stop.lower():
            return lines[start:j], j
        j += 1
    return None


def parse(raw):
    """Same rules as TerminalScript.parse in A. Returns dict: ops, name, notes, problems."""
    problems, ops, notes = [], [], []
    name = None
    unchecked = 0
    lines = raw.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    i = 0
    while i < len(lines) and not HEADER_LINE.match(lines[i].strip()):
        i += 1
    if i >= len(lines):
        return dict(ops=[], name=None, notes=[], problems=["This is not terminal text. It must have the line ZIPTERMINAL 2."])
    i += 1
    while i < len(lines) and not lines[i].startswith("@@"):
        l = lines[i].strip()
        if l.upper().startswith("NAME "):
            name = l[5:].strip()
        elif l.upper().startswith("NOTE "):
            notes.append(l[5:].strip())
        elif l:
            problems.append('line %d: unknown line "%s".' % (i + 1, l[:60]))
        i += 1
    done, declared, stop = False, None, False
    while i < len(lines) and not stop:
        line = lines[i]
        if not line.strip():
            i += 1
            continue
        no = i + 1
        t = line.strip().split()
        key = t[0].upper()
        if key == "@@FILE":
            if len(t) < 2:
                problems.append("line %d: the FILE line has no path." % no)
                stop = True
                continue
            path = clean_path(t[1])
            nonl, crc, count, odd = False, None, None, None
            for x in t[2:]:
                if x.lower() == "nonl":
                    nonl = True
                elif x == "-":
                    pass
                elif crc is None and CRC_TOKEN.match(x):
                    crc = x.lower()
                elif count is None and re.fullmatch(r"[+-]?\d+", x):
                    count = int(x)
                else:
                    odd = x
            if odd is not None:
                problems.append('line %d: %s: "%s" is not understood on the FILE line.' % (no, path, odd))
            blk = read_until(lines, i + 1, "@@END")
            if blk is None:
                problems.append("%s is cut short: there is no @@END after it." % path)
                stop = True
                continue
            body, end = blk
            bp = bad_path(path)
            if bp:
                problems.append("line %d: %s (%s)." % (no, bp, path))
            text = "" if not body else "\n".join(body) + ("" if nonl else "\n")
            data = text.encode("utf-8")
            if count is not None and count != len(body):
                problems.append("%s: should have %d lines, the paste has %d." % (path, count, len(body)))
            elif crc is not None and crc_hex(data) != crc:
                problems.append("%s: changed on the way (the checksum is different)." % path)
            if crc is None:
                unchecked += 1
            ops.append(("put", path, data))
            i = end + 1
        elif key == "@@EDIT":
            fi = i + 1
            while fi < len(lines) and not lines[fi].strip():
                fi += 1
            if len(t) < 2:
                problems.append("line %d: the EDIT line has no path." % no)
                stop = True
            elif not (fi < len(lines) and lines[fi].rstrip().lower() == "@@find"):
                problems.append("line %d: %s: the line after EDIT must be @@FIND." % (no, t[1]))
                stop = True
            else:
                path = clean_path(t[1])
                sums, odd = [], None
                for x in t[2:]:
                    if x == "-":
                        sums.append(None)
                    elif CRC_TOKEN.match(x):
                        sums.append(x.lower())
                    else:
                        odd = x
                if odd is not None:
                    problems.append('line %d: %s: "%s" is not understood on the EDIT line.' % (no, path, odd))
                fb = read_until(lines, fi + 1, "@@WITH")
                wb = read_until(lines, fb[1] + 1, "@@END") if fb else None
                if fb is None or wb is None:
                    problems.append("%s is cut short: its EDIT block is not finished." % path)
                    stop = True
                else:
                    bp = bad_path(path)
                    if bp:
                        problems.append("line %d: %s (%s)." % (no, bp, path))
                    find, rep = "\n".join(fb[0]), "\n".join(wb[0])
                    if not find:
                        problems.append("%s: the text to find is empty." % path)
                    elif (len(sums) > 0 and sums[0] is not None and sums[0] != crc_of(find)) or \
                         (len(sums) > 1 and sums[1] is not None and sums[1] != crc_of(rep)):
                        problems.append("%s: an edit changed on the way (the checksum is different)." % path)
                    if not any(x is not None for x in sums):
                        unchecked += 1
                    ops.append(("edit", path, find, rep))
                    i = wb[1] + 1
        elif key == "@@DELETE":
            if len(t) < 2:
                problems.append("line %d: the DELETE line has no path." % no)
                stop = True
            else:
                path = clean_path(t[1])
                bp = bad_path(path)
                if bp:
                    problems.append("line %d: %s (%s)." % (no, bp, path))
                ops.append(("delete", path))
                i += 1
        elif key in ("@@MOVE", "@@RENAME"):
            if len(t) < 3:
                problems.append("line %d: the MOVE line needs two paths: the old one and the new one." % no)
                stop = True
            else:
                src_p, dst_p = clean_path(t[1]), clean_path(t[2])
                for pth in (src_p, dst_p):
                    bp = bad_path(pth)
                    if bp:
                        problems.append("line %d: %s (%s)." % (no, bp, pth))
                if len(t) > 3:
                    problems.append("line %d: the MOVE line has more than two paths (paths cannot have spaces)." % no)
                ops.append(("move", src_p, dst_p))
                i += 1
        elif key == "@@DONE":
            if len(t) > 1:
                declared = int(t[1]) if re.fullmatch(r"\d+", t[1]) else -1
            done, stop = True, True
            i += 1
        else:
            problems.append('line %d: unexpected text "%s".' % (no, line.strip()[:60]))
            stop = True
    if done:
        for j in range(i, len(lines)):
            if lines[j].strip() and not is_fence(lines[j]):
                problems.append("line %d: there is text after the last line (@@DONE)." % (j + 1))
                break
        if declared is not None and declared != len(ops):
            problems.append("The paste has %d change(s) but says %d." % (len(ops), declared))
    elif not problems:
        problems.append("The paste looks cut short: the last line (@@DONE) is missing.")
    if not ops and not problems:
        problems.append("The terminal text has no changes in it.")
    return dict(ops=ops, name=name, notes=notes, problems=problems, unchecked=unchecked)


def header_options(raw):
    """RELEASE / ASSET / WORKFLOW / SOURCE / KEEP / BUILD lines that stand before ZIPTERMINAL."""
    opts = {}
    for l in raw.replace("\r\n", "\n").split("\n"):
        s = l.strip()
        if HEADER_LINE.match(s):
            break
        m = re.match(r"^(RELEASE|ASSET|WORKFLOW|SOURCE|KEEP|BUILD)\s+(.+)$", s, re.I)
        if m:
            opts[m.group(1).lower()] = m.group(2).strip()
    return opts


# ----------------------------------------------------------------------------------------------- the zip
def root_of(names):
    files = [n for n in names if not n.endswith("/")]
    if not files:
        return ""
    first = files[0].split("/", 1)[0] if "/" in files[0] else ""
    return first + "/" if first and all(n.startswith(first + "/") for n in files) else ""


def loose_hits(cur, find):
    """Where the lines of find sit in cur when spaces at the end of each line are ignored (start, end)."""
    want = [x.rstrip() for x in find.split("\n")]
    with_break = len(want) > 1 and want[-1] == ""
    if with_break:
        want = want[:-1]
    if all(x == "" for x in want):
        return []
    have, starts, ends = [], [], []
    pos = 0
    while True:
        nl = cur.find("\n", pos)
        end = len(cur) if nl < 0 else nl
        if end > pos and cur[end - 1] == "\r":
            end -= 1
        have.append(cur[pos:end].rstrip())
        starts.append(pos)
        ends.append(end)
        if nl < 0:
            break
        pos = nl + 1
    hits = []
    for k in range(0, len(have) - len(want) + 1):
        if have[k:k + len(want)] == want:
            stop = ends[k + len(want) - 1]
            if with_break:
                if stop < len(cur) and cur[stop] == "\r":
                    stop += 1
                if stop < len(cur) and cur[stop] == "\n":
                    stop += 1
            hits.append((starts[k], stop))
    return hits


PLACEHOLDERS = [
    re.compile(r"\[(KEEP|REST OF|EXISTING|UNCHANGED|SAME AS|YOUR CODE|INSERT|PLACE)[A-Z0-9,._'/-]* [A-Z0-9 ,._'/-]*\]"),
    re.compile(r"(?i)(//|/\*)\s*\.\.\.\s*((\*/)?\s*$|(existing|rest|more|other|previous|remaining|unchanged|same|omitted|code)\b)"),
    re.compile(r"(?i)(//|/\*).*(existing\s+(code|logic|implementation)\s+(here|unchanged|remains|stays|goes)|omitted\s+for\s+brevity|keep\s+existing|rest\s+of\s+(the\s+)?(file|code|class|function|method|logic)\s+(here|unchanged|remains|stays|as\s+is|as\s+before|goes))"),
]
TEXT_EXT = {"kt", "java", "xml", "kts", "gradle"}


def placeholder_hit(text):
    """The first line that looks like a placeholder instead of real code: (line number, line) or None (CodeChecks)."""
    for n, l in enumerate(text.split("\n"), 1):
        if len(l) > 400:
            continue
        for rx in PLACEHOLDERS:
            if rx.search(l):
                return n, l.strip()[:90]
    return None


def bracket_note(t):
    """None when every bracket closes; strings, characters and comments are skipped (CodeChecks.bracketNote)."""
    st, n, i, mode = [], len(t), 0, 0
    while i < n:
        c = t[i]
        if mode == 1:
            if c == "\\":
                i += 2
            elif c == '"':
                mode = 0
                i += 1
            elif c == "$" and i + 1 < n and t[i + 1] == "{":
                st.append("T")
                mode = 0
                i += 2
            else:
                i += 1
            continue
        if mode == 2:
            if t.startswith('"""', i):
                i += 3
                while i < n and t[i] == '"':
                    i += 1
                mode = 0
            elif c == "$" and i + 1 < n and t[i + 1] == "{":
                st.append("R")
                mode = 0
                i += 2
            else:
                i += 1
            continue
        if t.startswith("//", i):
            while i < n and t[i] != "\n":
                i += 1
        elif t.startswith("/*", i):
            depth = 1
            i += 2
            while i < n and depth > 0:
                if t.startswith("/*", i):
                    depth += 1
                    i += 2
                elif t.startswith("*/", i):
                    depth -= 1
                    i += 2
                else:
                    i += 1
        elif t.startswith('"""', i):
            mode = 2
            i += 3
        elif c == '"':
            mode = 1
            i += 1
        elif c == "`":
            i += 1
            while i < n and t[i] != "`":
                i += 1
            i += 1
        elif c == "'":
            i += 1
            while i < n and t[i] != "'":
                if t[i] == "\\":
                    i += 1
                i += 1
            i += 1
        elif c in "([{":
            st.append(c)
            i += 1
        elif c in ")]}":
            top = st[-1] if st else " "
            if c == "}" and top in ("T", "R"):
                st.pop()
                mode = 1 if top == "T" else 2
            elif (c == ")" and top == "(") or (c == "]" and top == "[") or (c == "}" and top == "{"):
                st.pop()
            else:
                return "line %d: unexpected %s" % (t[:min(i, n)].count("\n") + 1, c)
            i += 1
        else:
            i += 1
    return None if not st and mode == 0 else "ends with %d bracket(s) still open" % len(st)


class Slot:
    """One path of the project at the moment an operation runs: what it holds now and how it got there."""

    def __init__(self, key, in_zip, shown):
        self.key, self.in_zip, self.shown = key, in_zip, shown
        self.present = in_zip
        self.reset()

    def reset(self):
        self.modified = False
        self.data = None
        self.text = None
        self.puts = 0
        self.edits = 0
        self.loose = 0
        self.frm = None
        self.to = None
        self.notes = []


def listed(names, limit=60):
    names = sorted(names)
    out = ", ".join(names[:limit])
    return out + (", ...and %d more" % (len(names) - limit) if len(names) > limit else "")


def snippet(find):
    for l in find.split("\n"):
        if l.strip():
            return l.strip()[:80]
    return "(whitespace only)"


def apply_ops(src_bytes, parsed):
    """The operations run in the order written, each on the project as the one before left it, as ONE transaction
    (the same as TerminalAction.plan in A). Returns (new_zip_bytes or None, report_lines, problems)."""
    problems = list(parsed["problems"])
    zin = zipfile.ZipFile(io.BytesIO(src_bytes))
    infos = list(zin.infolist())
    names = [i.filename for i in infos]
    have = set(names)
    root = root_of(names)
    slots = {}

    def locate(p):
        if root + p in have:
            return root + p
        return p if p in have else None

    def new_path(p):
        return root + p if root and not p.startswith(root) else p

    def slot_of(p):
        key = locate(p) or new_path(p)
        if key not in slots:
            slots[key] = Slot(key, key in have, p)
        return slots[key]

    def raw_bytes(s):
        if s.data is not None:
            return s.data
        if s.text is not None:
            return s.text.encode("utf-8")
        if not s.in_zip or s.modified:
            return None
        return zin.read(s.key)

    def current_text(s):
        if s.text is not None:
            return s.text
        b = raw_bytes(s)
        if b is None:
            return None
        try:
            return b.decode("utf-8")
        except UnicodeDecodeError:
            return None

    moves = []
    for idx, op in enumerate(parsed["ops"]):
        at = "block %d" % (idx + 1)
        kind = op[0]
        if kind == "put":
            s = slot_of(op[1])
            s.reset()
            s.present = True
            s.modified = True
            s.data = op[2]
            s.puts = 1
        elif kind == "edit":
            path, find, rep = op[1], op[2], op[3]
            s = slot_of(path)
            if not s.present:
                problems.append("%s: %s is not in the project at this point, so it cannot be edited." % (at, path))
                continue
            cur = current_text(s)
            if cur is None:
                problems.append("%s: %s is not plain UTF-8 text, so it cannot be edited." % (at, path))
                continue
            crlf = "\r\n" in cur
            f2 = find.replace("\n", "\r\n") if crlf else find
            r2 = rep.replace("\n", "\r\n") if crlf else rep
            first = cur.find(f2)
            last = first + len(f2)
            loose = False
            if first < 0:
                hits = loose_hits(cur, find)
                if len(hits) == 1:
                    first, last = hits[0]
                    loose = True
                elif len(hits) > 1:
                    problems.append("%s: %s: the text to find was found more than once (ignoring spaces at line ends)." % (at, path))
                    continue
            if first < 0:
                problems.append("%s: %s: the text to find was not found in the file at this point." % (at, path))
            elif not loose and cur.find(f2, first + 1) >= 0:
                problems.append("%s: %s: the text to find was found more than once." % (at, path))
            else:
                s.text = cur[:first] + r2 + cur[last:]
                s.data = None
                s.modified = True
                s.edits += 1
                s.notes.append(snippet(find))
                if loose:
                    s.loose += 1
        elif kind == "delete":
            s = slot_of(op[1])
            if not s.present:
                problems.append("%s: %s is not in the project at this point, so it cannot be removed." % (at, op[1]))
            else:
                s.reset()
                s.present = False
        else:  # move
            a = slot_of(op[1])
            b = slot_of(op[2])
            if a is b:
                problems.append("%s: %s is moved onto itself." % (at, op[1]))
            elif not a.present:
                problems.append("%s: %s is not in the project at this point, so it cannot be moved." % (at, op[1]))
            elif b.present:
                problems.append("%s: %s already exists at this point, so %s cannot be moved there (DELETE it first)." % (at, op[2], op[1]))
            else:
                data = raw_bytes(a)
                if data is None:
                    problems.append("%s: %s could not be read from the zip." % (at, op[1]))
                else:
                    b.reset()
                    b.present = True
                    b.modified = True
                    b.data = data
                    b.frm = a.shown
                    b.edits = a.edits
                    b.loose = a.loose
                    b.notes.extend(a.notes)
                    a.reset()
                    a.present = False
                    a.to = b.shown
                    moves.append("%s -> %s" % (a.shown, b.shown))

    # The project as the last operation left it, compared with the zip.
    replace, add, remove, unchanged = {}, [], set(), []
    for key, s in slots.items():
        if s.in_zip and not s.present:
            remove.add(key)
        elif s.present and s.modified:
            b = raw_bytes(s)
            if b is None:
                continue
            if not s.in_zip:
                add.append((key, b))
            else:
                e = zin.getinfo(key)
                if e.file_size == len(b) and e.CRC == (zlib.crc32(b) & 0xFFFFFFFF):
                    unchanged.append(key)
                else:
                    replace[key] = b

    # The code checks of the Zip tools on every new or changed file: empty, placeholder lines (problems), brackets (warning).
    warnings = []
    for n, d in list(replace.items()) + add:
        leaf = n.rsplit("/", 1)[-1]
        ext = leaf.rsplit(".", 1)[-1].lower() if "." in leaf else ""
        if not d:
            problems.append("%s: the new file is empty." % leaf)
        elif ext in TEXT_EXT:
            text = d.decode("utf-8", "replace")
            hit = placeholder_hit(text)
            if hit:
                problems.append("%s line %d: %s" % (leaf, hit[0], hit[1]))
            elif ext in ("kt", "java"):
                note = bracket_note(text)
                if note:
                    warnings.append("%s: %s" % (leaf, note))

    report = list(parsed["notes"])
    if len(parsed["ops"]) > 1:
        report.append("%d operations run in the order pasted, as one transaction: if anything fails, nothing is saved." % len(parsed["ops"]))
    if replace:
        report.append("Will replace %d file(s): %s" % (len(replace), listed(replace)))
    if add:
        report.append("Will ADD %d file(s): %s" % (len(add), listed([a[0] for a in add])))
    if remove:
        report.append("Will REMOVE %d file(s): %s" % (len(remove), listed(remove)))
    if moves:
        report.append("Moves (%d): %s" % (len(moves), listed(moves)))
    if unchanged:
        report.append("Already the same, left alone (%d)." % len(unchanged))
    if parsed.get("unchecked"):
        report.append("WARNING: %d file/edit block(s) have no checksum." % parsed["unchecked"])
    report.extend("WARNING: " + w for w in warnings)
    if problems:
        return None, report, problems
    if not replace and not add and not remove:
        report.append("Nothing to change: the source zip already has all of this.")
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zout:
        for info in infos:
            if info.filename in remove:
                continue
            if info.filename in replace:
                ni = zipfile.ZipInfo(info.filename, info.date_time)
                ni.external_attr = info.external_attr
                ni.compress_type = zipfile.ZIP_DEFLATED
                zout.writestr(ni, replace[info.filename])
            elif info.is_dir():
                zout.writestr(info, b"")
            else:
                zout.writestr(info, zin.read(info.filename), compress_type=zipfile.ZIP_DEFLATED)
        for n, data in add:
            zout.writestr(zipfile.ZipInfo(n, (2026, 1, 1, 0, 0, 0)), data, compress_type=zipfile.ZIP_DEFLATED)
    data = out.getvalue()
    chk = zipfile.ZipFile(io.BytesIO(data))
    bad = chk.testzip()
    if bad:
        return None, report, ["The new zip is damaged at %s." % bad]
    # The new zip must hold exactly what the operations say: the same files, every untouched file with its old
    # checksum, every replaced or added file with the checksum of its new content (like ZipIo.verify in A).
    expect = {}
    for info in infos:
        if info.filename in remove:
            continue
        expect[info.filename] = (zlib.crc32(replace[info.filename]) & 0xFFFFFFFF) if info.filename in replace else info.CRC
    for n, d in add:
        expect[n] = zlib.crc32(d) & 0xFFFFFFFF
    got = {info.filename: info.CRC for info in chk.infolist()}
    removed_n = sum(1 for info in infos if info.filename in remove)
    if len(chk.infolist()) != len(infos) - removed_n + len(add) or got != expect:
        diff = sorted(set(got) ^ set(expect)) + sorted(k for k in got if k in expect and got[k] != expect[k])
        return None, report, ["The new zip does not match what the terminal text says (%s). Nothing was saved." % ", ".join(diff[:5])]
    return data, report, []


def clean_name(s, fallback):
    n = re.sub(r'[\\/:*?"<>|]', "_", (s or "").strip()) or fallback
    return n if n.lower().endswith(".zip") else n + ".zip"


def family_of(file_name):
    stem = file_name.rsplit(".", 1)[0] if "." in file_name else file_name
    return "".join(c for c in stem.lower() if c.isalpha())


# ----------------------------------------------------------------------------------------------- GitHub
class Hub:
    def __init__(self, token, repo):
        self.token, self.repo = token, repo
        self.api = "https://api.github.com/repos/" + repo

    def call(self, method, path, body=None, accept="application/vnd.github+json", raw=False):
        url = path if path.startswith("http") else self.api + path
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(url, data=data, method=method)
        req.add_header("Authorization", "Bearer " + self.token)
        req.add_header("Accept", accept)
        req.add_header("X-GitHub-Api-Version", "2022-11-28")
        req.add_header("User-Agent", "terminal-on-github")
        if data is not None:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=120) as r:
                out = r.read()
        except urllib.error.HTTPError as e:
            raise RuntimeError("GitHub %s %s answered %d: %s" % (method, path, e.code, e.read()[:300].decode("utf-8", "replace")))
        if raw:
            return out
        return json.loads(out) if out else {}

    def list_dir(self, d):
        try:
            return self.call("GET", "/contents/" + urllib.parse.quote(d))
        except RuntimeError as e:
            if " 404:" in str(e):
                return []
            raise

    def read(self, path):
        return self.call("GET", "/contents/" + urllib.parse.quote(path), accept="application/vnd.github.raw", raw=True)

    def put(self, path, data, message):
        sha = None
        try:
            sha = self.call("GET", "/contents/" + urllib.parse.quote(path)).get("sha")
        except RuntimeError as e:
            if " 404:" not in str(e):
                raise
        body = {"message": message, "content": base64.b64encode(data).decode()}
        if sha:
            body["sha"] = sha
        self.call("PUT", "/contents/" + urllib.parse.quote(path), body)

    def delete(self, path, sha, message):
        self.call("DELETE", "/contents/" + urllib.parse.quote(path), {"message": message, "sha": sha})

    def commit_date(self, path):
        arr = self.call("GET", "/commits?per_page=1&path=" + urllib.parse.quote(path))
        return arr[0]["commit"]["committer"]["date"] if arr else ""


def gh(*args):
    r = subprocess.run(["gh", *args], capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError("gh %s failed: %s" % (" ".join(args[:3]), (r.stderr or r.stdout).strip()[:300]))
    return r.stdout


def prefix_of(file_name):
    """The letters before the first digit of the name: GestureVolumeB448_Merge.zip and GestureVolumeB456.zip share one."""
    stem = file_name.rsplit(".", 1)[0] if "." in file_name else file_name
    head = re.match(r"^[^0-9]*", stem).group(0)
    return "".join(c for c in head.lower() if c.isalpha())


def newest_of_family(hub, name, hint=None):
    """The zip in sources/ to patch: SOURCE if given, else the newest zip of the same family as NAME.
    A newer zip with a similar name but another family (GestureVolumeB455_Merge.zip next to GestureVolumeB448.zip) is
    refused with an explanation, so an old source is never patched by mistake."""
    names = [e for e in hub.list_dir("sources") if e.get("type") == "file" and e["name"].lower().endswith(".zip")]
    if hint:
        for e in names:
            if e["name"] == hint:
                return e, names
        raise RuntimeError("sources/%s does not exist." % hint)
    family = family_of(name)
    same = [e for e in names if family_of(e["name"]) == family]
    near = [e for e in names if family_of(e["name"]) != family and prefix_of(e["name"]) == prefix_of(name)]
    if not same:
        extra = (" Zips with a similar name: %s. Put the line SOURCE <one of them> above ZIPTERMINAL 2, "
                 "or give NAME the same ending as that zip." % ", ".join(e["name"] for e in near[:6])) if near else ""
        raise RuntimeError("No zip of the same family as %s is in sources/ (letters '%s'). Upload the latest zip first "
                           "with 'Keep a copy of every uploaded zip' on.%s" % (name, family, extra))
    dated = sorted(((hub.commit_date("sources/" + e["name"]), e["name"], e) for e in same), key=lambda x: (x[0], x[1]))
    best = dated[-1]
    if near:
        newer = [(d, n) for d, n in ((hub.commit_date("sources/" + e["name"]), e["name"]) for e in near[:12]) if d and d > best[0]]
        if newer:
            newer.sort()
            raise RuntimeError(
                "A newer zip with a similar name is in sources/: %s. This text (NAME %s) would patch %s, which is older. "
                "Nothing was changed. If %s is the right source, give NAME the same ending as it (for example "
                "NAME GestureVolumeB456_Merge.zip), or put the line SOURCE %s above ZIPTERMINAL 2. If %s is the right source, "
                "put SOURCE %s there." % (newer[-1][1], name, best[1], newer[-1][1], newer[-1][1], best[1], best[1])
            )
    return best[2], names


def trim_sources(hub, just_saved, from_n, report):
    keep_others = max(from_n - 2, 0)
    fam = family_of(just_saved)
    others = [e for e in hub.list_dir("sources")
              if e.get("type") == "file" and e["name"] != just_saved and family_of(e["name"]) == fam]
    if len(others) <= keep_others:
        report.append("sources/: nothing to delete (%d copies of this zip)." % (len(others) + 1))
        return
    dated = [(hub.commit_date("sources/" + e["name"]), e["name"], e) for e in others]
    if any(not d[0] for d in dated):
        report.append("sources/: dates could not be read, nothing was deleted.")
        return
    dated.sort(key=lambda x: (x[0], x[1]), reverse=True)
    gone = 0
    for _, _, e in dated[keep_others:]:
        try:
            hub.delete("sources/" + e["name"], e["sha"], "Delete old copy " + e["name"])
            gone += 1
        except RuntimeError as err:
            report.append("Could not delete %s: %s" % (e["name"], err))
    report.append("sources/: deleted %d older copies, %d stay." % (gone, len(others) + 1 - gone))


def process_text(hub, raw, defaults, report):
    """One text file: patch, save in sources/, put in the release. Returns (asset_zip_path, release, workflow, build)."""
    opts = header_options(raw)
    parsed = parse(raw)
    if parsed["problems"]:
        raise ValueError("\n".join(parsed["problems"]))
    name = parsed["name"]
    if not name and not opts.get("source"):
        raise ValueError("The text has no NAME line and no SOURCE line, so it is not known which zip to patch or what to call the result.")
    src_entry, _ = newest_of_family(hub, name or "", opts.get("source"))
    report.append("Source: sources/" + src_entry["name"])
    data, rep, problems = apply_ops(hub.read("sources/" + src_entry["name"]), parsed)
    report.extend(rep)
    if problems:
        raise ValueError("\n".join(problems))
    if any(r.startswith("Nothing to change") for r in rep):
        return None  # pasting the same text twice is safe: nothing is saved and no build is started
    out_name = clean_name(name, os.path.splitext(src_entry["name"])[0] + "_patched.zip")
    hub.put("sources/" + out_name, data, "Source copy of " + out_name)
    report.append("Saved sources/%s (%d KB)." % (out_name, len(data) // 1024))
    if opts.get("keep", "").isdigit() and int(opts["keep"]) >= 2:
        trim_sources(hub, out_name, int(opts["keep"]), report)
    release = opts.get("release") or defaults["release"]
    asset = opts.get("asset") or out_name
    workflow = opts.get("workflow") or defaults["workflow"]
    build = opts.get("build", "on").lower() not in ("off", "no", "false", "0")
    return out_name, data, release, asset, workflow, build


def main_github():
    token, repo = os.environ["GH_TOKEN"], os.environ["GITHUB_REPOSITORY"]
    defaults = {"release": os.environ.get("INPUT_RELEASE") or "gv", "workflow": os.environ.get("INPUT_WORKFLOW") or "gesturevolume.yml"}
    hub = Hub(token, repo)
    summary = []
    todo = []
    typed = os.environ.get("INPUT_TEXT", "")
    if typed.strip():
        todo.append((None, typed, None))
    for e in sorted(hub.list_dir("terminal/inbox"), key=lambda e: e["name"]):
        if e.get("type") == "file" and e["name"].lower().endswith(".txt"):
            todo.append((e["name"], hub.read("terminal/inbox/" + e["name"]).decode("utf-8", "replace"), e["sha"]))
    if not todo:
        print("Nothing to do: terminal/inbox has no .txt file.")
        return 0
    last = None
    failed = 0
    for fname, raw, sha in todo:
        report = []
        try:
            res = process_text(hub, raw, defaults, report)
            if res is not None:
                last = res
            summary.append("### " + (fname or "text from the Run workflow box") + "\n" + "\n".join("- " + r for r in report))
            if fname:
                hub.delete("terminal/inbox/" + fname, sha, "Terminal text %s done" % fname)
        except (ValueError, RuntimeError) as err:
            failed += 1
            summary.append("### " + (fname or "text from the Run workflow box") + " REFUSED\n" + "\n".join("- " + r for r in report) + "\n\n" + str(err))
            print("REFUSED:", err)
            if fname:
                hub.put("terminal/inbox/" + fname + ".rejected", raw.encode("utf-8"), "Terminal text %s refused" % fname)
                hub.delete("terminal/inbox/" + fname, sha, "Terminal text %s refused" % fname)
    if last and not failed:
        out_name, data, release, asset, workflow, build = last
        if build:
            tmp = os.path.join(os.getcwd(), "terminal_out")
            os.makedirs(tmp, exist_ok=True)
            path = os.path.join(tmp, asset)
            open(path, "wb").write(data)
            try:
                gh("release", "view", release, "-R", repo)
            except RuntimeError:
                gh("release", "create", release, "-R", repo, "--prerelease", "--title", release, "--notes", "")
            names = json.loads(gh("release", "view", release, "-R", repo, "--json", "assets"))["assets"]
            for a in names:
                if a["name"] == asset or a["name"].lower().endswith(".apk"):
                    gh("release", "delete-asset", release, a["name"], "-R", repo, "-y")
            gh("release", "upload", release, path, "-R", repo, "--clobber")
            branch = hub.call("GET", "")["default_branch"]
            gh("workflow", "run", workflow, "-R", repo, "--ref", branch)
            summary.append("### Build\n- Uploaded %s to release %s and started %s on %s." % (asset, release, workflow, branch))
        else:
            summary.append("### Build\n- BUILD off: the new zip is only saved in sources/.")
    text = "\n\n".join(summary)
    print(text)
    sm = os.environ.get("GITHUB_STEP_SUMMARY")
    if sm:
        open(sm, "a", encoding="utf-8").write(text + "\n")
    return 1 if failed else 0


def main_local(src, txt, outdir):
    raw = open(txt, encoding="utf-8").read()
    parsed = parse(raw)
    if parsed["problems"]:
        print("REFUSED:\n" + "\n".join(parsed["problems"]))
        return 1
    data, rep, problems = apply_ops(open(src, "rb").read(), parsed)
    print("\n".join(rep))
    if problems:
        print("REFUSED:\n" + "\n".join(problems))
        return 1
    os.makedirs(outdir, exist_ok=True)
    out = os.path.join(outdir, clean_name(parsed["name"], "patched.zip"))
    open(out, "wb").write(data)
    print("Wrote", out)
    return 0


if __name__ == "__main__":
    if len(sys.argv) == 5 and sys.argv[1] == "--local":
        sys.exit(main_local(sys.argv[2], sys.argv[3], sys.argv[4]))
    sys.exit(main_github())
