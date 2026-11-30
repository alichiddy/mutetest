#!/usr/bin/env python3
"""Terminal text on GitHub: the same rules as the Terminal tab of the Zip tools in A, run by a GitHub Action.

What it does (GitHub mode, no arguments):
  1. Reads every terminal/inbox/*.txt file of the repo (oldest name first). A text may have a few header lines
     BEFORE its "ZIPTERMINAL 2" line:
         RELEASE gv                  the release the zip goes to (default: input "release", else gv)
         ASSET GestureVolume.zip     the name the build workflow expects in that release (default: the NAME of the text)
         WORKFLOW gesturevolume.yml  the workflow to start (default: input "workflow", else gesturevolume.yml)
         SOURCE GestureVolumeB448.zip  patch this zip of sources/ (default: the newest zip of the same family as NAME)
         KEEP 3                      afterwards delete copy number 3 and every older copy of that zip family in sources/
         BUILD off                   only patch and save, do not start the build
  2. Patches the source zip with the text (FILE / EDIT / DELETE / MOVE blocks, checksums if the text has them).
     The blocks are operations that run one after another in the order written, each on the project as the one
     before left it, as ONE transaction: a path may come back as often as needed (DELETE then FILE recreates the
     file, FILE then EDIT edits the new text, MOVE then EDIT edits at the new path), there is no limit on the number
     of blocks, and if any block fails nothing is saved (the new zip is built in memory, checked against what the
     text says, and only then written to sources/).
  3. Saves the new full zip in sources/ (so the next text patches it), puts it into the release under ASSET
     and starts the build workflow, the same two things A does when it uploads a zip.
  4. Deletes the processed text file. A text that is refused is renamed to .rejected and the run fails.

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
                old, new = clean_path(t[1]), clean_path(t[2])
                for pth in (old, new):
                    bp = bad_path(pth)
                    if bp:
                        problems.append("line %d: %s (%s)." % (no, bp, pth))
                if len(t) > 3:
                    problems.append("line %d: the MOVE line has more than two paths (paths cannot have spaces)." % no)
                ops.append(("move", old, new))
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
    return dict(ops=ops, name=name, notes=notes, problems=problems)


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


class Slot:
    """One path of the project at the moment an operation runs: what it holds now and how it got there."""

    def __init__(self, key, in_zip, shown):
        self.key = key
        self.in_zip = in_zip
        self.shown = shown
        self.present = in_zip
        self.base = key if in_zip else None  # the zip entry whose old text the bracket check compares with
        self.reset()

    def reset(self):
        """Forgets what was done to the path so far (a whole new file, a delete or a move starts again)."""
        self.modified = False
        self.data = None
        self.text = None
        self.puts = 0
        self.edits = 0
        self.loose = 0


def listed(names, limit=60):
    names = sorted(names)
    out = ", ".join(names[:limit])
    return out + (", ...and %d more" % (len(names) - limit) if len(names) > limit else "")


def apply_ops(src_bytes, parsed):
    """Returns (new_zip_bytes or None, report_lines, problems).

    The operations run one after another in the order they were pasted, each on the project as the one before left
    it. So DELETE then FILE on one path makes the file again, FILE then EDIT edits the new text, MOVE then EDIT edits
    at the new place, and a path may come back as often as needed. There is no limit on the number of operations.
    The whole paste is ONE transaction: any problem in any operation means no zip at all, and the new zip is built
    in memory and compared with what the operations say before anyone gets to save it.
    """
    problems = list(parsed["problems"])
    zin = zipfile.ZipFile(io.BytesIO(src_bytes))
    infos = [i for i in zin.infolist()]
    names = [i.filename for i in infos]
    have = set(names)
    root = root_of(names)

    def locate(p):
        if root + p in have:
            return root + p
        return p if p in have else None

    def new_name(p):
        return p if (root and p.startswith(root)) or not root else root + p

    slots = {}

    def slot_of(p):
        key = locate(p) or new_name(p)
        s = slots.get(key)
        if s is None:
            s = slots[key] = Slot(key, key in have, p)
        return s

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
                if loose:
                    s.loose += 1
        elif kind == "delete":
            path = op[1]
            s = slot_of(path)
            if not s.present:
                problems.append("%s: %s is not in the project at this point, so it cannot be removed." % (at, path))
            else:
                s.reset()
                s.present = False
        else:  # move
            old, new = op[1], op[2]
            a, b = slot_of(old), slot_of(new)
            if a is b:
                problems.append("%s: %s is moved onto itself." % (at, old))
            elif not a.present:
                problems.append("%s: %s is not in the project at this point, so it cannot be moved." % (at, old))
            elif b.present:
                problems.append("%s: %s already exists at this point, so %s cannot be moved there (DELETE it first)." % (at, new, old))
            else:
                data = raw_bytes(a)
                if data is None:
                    problems.append("%s: %s could not be read from the zip." % (at, old))
                else:
                    b.reset()
                    b.present = True
                    b.modified = True
                    b.data = data
                    b.edits = a.edits
                    b.loose = a.loose
                    b.base = b.key if b.in_zip else a.base
                    a.reset()
                    a.present = False
                    moves.append("%s -> %s" % (a.key, b.key))

    # The project as the last operation left it, compared with the zip.
    replace, add, remove, unchanged = {}, [], set(), []
    before_of = {}
    for key, s in slots.items():
        if s.in_zip and not s.present:
            remove.add(key)
        elif s.present and s.modified:
            data = raw_bytes(s)
            if data is None:
                continue
            if not s.in_zip:
                add.append((key, data))
                before_of[key] = s.base
            else:
                e = zin.getinfo(key)
                if e.file_size == len(data) and e.CRC == (zlib.crc32(data) & 0xFFFFFFFF):
                    unchanged.append(key)
                else:
                    replace[key] = data
                    before_of[key] = key

    report = list(parsed["notes"])
    if len(parsed["ops"]) > 1:
        report.append("%d operations run in the order pasted, as one transaction: if anything fails, nothing is saved." % len(parsed["ops"]))
    if replace:
        report.append("Replaced %d file(s): %s" % (len(replace), listed(replace)))
    if add:
        report.append("Added %d file(s): %s" % (len(add), listed([a[0] for a in add])))
    if remove:
        report.append("Removed %d file(s): %s" % (len(remove), listed(remove)))
    if moves:
        report.append("Moved %d file(s): %s" % (len(moves), listed(moves)))
    if unchanged:
        report.append("Already the same, left alone (%d)." % len(unchanged))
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
    # checksum, every replaced or added file with the checksum of its new content.
    expect = {}
    for info in infos:
        if info.filename in remove:
            continue
        if info.filename in replace:
            expect[info.filename] = zlib.crc32(replace[info.filename]) & 0xFFFFFFFF
        else:
            expect[info.filename] = info.CRC
    for n, d in add:
        expect[n] = zlib.crc32(d) & 0xFFFFFFFF
    got = {}
    for info in chk.infolist():
        got[info.filename] = info.CRC
    removed_n = sum(1 for info in infos if info.filename in remove)
    if len(chk.infolist()) != len(infos) - removed_n + len(add) or got != expect:
        diff = sorted(set(got) ^ set(expect)) + sorted(k for k in got if k in expect and got[k] != expect[k])
        return None, report, ["The new zip does not match what the terminal text says (%s). Nothing was saved." % ", ".join(diff[:5])]

    def balance(b):
        t = re.sub(r"/\*.*?\*/", "", b.decode("utf-8", "replace"), flags=re.S)
        return (t.count("{") - t.count("}"), t.count("(") - t.count(")"), t.count("[") - t.count("]"))

    for n, d in list(replace.items()) + add:
        if n.endswith(".kt") and not d.strip():
            return None, report, ["%s would be empty." % n]
        if n.endswith(".kt"):
            # Compared with the old file: a changed balance of { } ( ) [ ] is shown (strings with brackets make the plain count differ from 0).
            old_key = before_of.get(n)
            before = balance(zin.read(old_key)) if old_key else (0, 0, 0)
            if balance(d) != before:
                report.append("WARNING: %s has different brackets than before: %s -> %s (check it)." % (n, before, balance(d)))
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


def newest_of_family(hub, family, hint=None):
    names = [e for e in hub.list_dir("sources") if e.get("type") == "file" and e["name"].lower().endswith(".zip")]
    if hint:
        for e in names:
            if e["name"] == hint:
                return e, names
        raise RuntimeError("sources/%s does not exist." % hint)
    same = [e for e in names if family_of(e["name"]) == family]
    if not same:
        raise RuntimeError("No zip of the same family as this NAME is in sources/ (letters '%s'). Upload the latest zip first with 'Keep a copy of every uploaded zip' on." % family)
    dated = [(hub.commit_date("sources/" + e["name"]), e["name"], e) for e in same]
    dated.sort(key=lambda x: (x[0], x[1]))
    return dated[-1][2], names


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
    src_entry, _ = newest_of_family(hub, family_of(name) if name else "", opts.get("source"))
    report.append("Source: sources/" + src_entry["name"])
    data, rep, problems = apply_ops(hub.read("sources/" + src_entry["name"]), parsed)
    report.extend(rep)
    if problems:
        raise ValueError("\n".join(problems))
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
            last = process_text(hub, raw, defaults, report)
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
