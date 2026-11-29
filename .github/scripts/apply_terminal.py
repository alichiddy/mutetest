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
  2. Patches the source zip with the text (FILE / EDIT / DELETE blocks, checksums if the text has them).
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


def apply_ops(src_bytes, parsed):
    """Returns (new_zip_bytes or None, report_lines, problems)."""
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

    kinds, twice = {}, set()
    for op in parsed["ops"]:
        kind = {"put": "file", "edit": "edit", "delete": "delete"}[op[0]]
        before = kinds.get(op[1])
        if before is not None and not (before == "edit" and kind == "edit"):
            if op[1] not in twice:
                twice.add(op[1])
                problems.append("%s is in the terminal text twice (as %s and as %s)." % (op[1], before, kind))
        kinds[op[1]] = kind

    replace, add, remove, unchanged = {}, [], set(), []
    edited, edit_count, notes = {}, {}, []
    for op in parsed["ops"]:
        if op[1] in twice:
            continue
        existing = locate(op[1])
        if op[0] == "put":
            data = op[2]
            if existing is None:
                new_name = op[1] if (root and op[1].startswith(root)) or not root else root + op[1]
                add.append((new_name, data))
            else:
                e = zin.getinfo(existing)
                if e.file_size == len(data) and e.CRC == (zlib.crc32(data) & 0xFFFFFFFF):
                    unchanged.append(existing)
                else:
                    replace[existing] = data
        elif op[0] == "edit":
            find, rep = op[2], op[3]
            if existing is None:
                problems.append("%s is not in the zip, so it cannot be edited." % op[1])
                continue
            if existing in edited:
                cur = edited[existing]
            else:
                raw = zin.read(existing)
                try:
                    cur = raw.decode("utf-8")
                except UnicodeDecodeError:
                    problems.append("%s is not plain UTF-8 text, so it cannot be edited." % op[1])
                    continue
            crlf = "\r\n" in cur
            f2 = find.replace("\n", "\r\n") if crlf else find
            r2 = rep.replace("\n", "\r\n") if crlf else rep
            first = cur.find(f2)
            last = first + len(f2)
            n = edit_count.get(existing, 0) + 1
            loose = False
            if first < 0:
                hits = loose_hits(cur, find)
                if len(hits) == 1:
                    first, last = hits[0]
                    loose = True
                elif len(hits) > 1:
                    problems.append("%s: the text for edit %d was found more than once (ignoring spaces at line ends)." % (op[1], n))
                    continue
            if first < 0:
                problems.append("%s: the text for edit %d was not found in the file." % (op[1], n))
            elif not loose and cur.find(f2, first + 1) >= 0:
                problems.append("%s: the text for edit %d was found more than once." % (op[1], n))
            else:
                edited[existing] = cur[:first] + r2 + cur[last:]
                edit_count[existing] = n
        else:
            if existing is None:
                problems.append("%s is not in the zip, so it cannot be removed." % op[1])
            else:
                remove.add(existing)
    for target, text in edited.items():
        data = text.encode("utf-8")
        e = zin.getinfo(target)
        if e.file_size == len(data) and e.CRC == (zlib.crc32(data) & 0xFFFFFFFF):
            unchanged.append(target)
        else:
            replace[target] = data
    report = list(parsed["notes"])
    if replace:
        report.append("Replaced %d file(s): %s" % (len(replace), ", ".join(sorted(replace))))
    if add:
        report.append("Added %d file(s): %s" % (len(add), ", ".join(sorted(a[0] for a in add))))
    if remove:
        report.append("Removed %d file(s): %s" % (len(remove), ", ".join(sorted(remove))))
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
    def balance(b):
        t = re.sub(r"/\*.*?\*/", "", b.decode("utf-8", "replace"), flags=re.S)
        return (t.count("{") - t.count("}"), t.count("(") - t.count(")"), t.count("[") - t.count("]"))

    for n, d in list(replace.items()) + add:
        if n.endswith(".kt") and not d.strip():
            return None, report, ["%s would be empty." % n]
        if n.endswith(".kt"):
            # Compared with the old file: a changed balance of { } ( ) [ ] is shown (strings with brackets make the plain count differ from 0).
            before = balance(zin.read(n)) if n in replace else (0, 0, 0)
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
