#!/usr/bin/env python3
"""Structural check for kalabarg_flow.json (no Automate APK / toolkit needed).

Verifies: unique ids, all links point at existing blocks, exactly one
FlowBeginning, every block reachable from it, the only sink (no outgoing
link) is the final ToastShow, every other block can reach the network-
restore block, no Interact/InspectLayout has an unconnected NO path,
and every XPath has balanced brackets/quotes.
Usage: python3 check_flow.py [kalabarg_flow.json]
"""
import json, sys
from collections import deque

def main(path="KalabargUSSD/kalabarg_flow.json"):
    d = json.load(open(path, encoding="utf-8"))
    stmts = d["statements"]
    by = {s["id"]: s for s in stmts}
    assert len(by) == len(stmts), "duplicate statement ids"
    def targets(s):
        return [v["stmt"] for k, v in s["fields"].items()
                if k.startswith("on") and isinstance(v, dict) and "stmt" in v]
    for s in stmts:
        for t in targets(s):
            assert t in by, f"block {s['id']} links to missing block {t}"
    starts = [s["id"] for s in stmts if s["type"] == "FlowBeginning"]
    assert len(starts) == 1, f"expected 1 FlowBeginning, got {starts}"
    seen=set(starts); dq=deque(starts)
    while dq:
        n=dq.popleft()
        for t in targets(by[n]):
            if t not in seen: seen.add(t); dq.append(t)
    assert seen == set(by), f"unreachable blocks: {sorted(set(by)-seen)}"
    sinks = [s["id"] for s in stmts if not targets(s)]
    assert sinks == [max(by)], f"expected only final-block sink, got {sinks}"
    assert by[sinks[0]]["type"] == "ToastShow"
    restore = [s["id"] for s in stmts if s["type"]=="MobileNetworkPreferredSet"
               and s["fields"].get("networkType")=={"var":"data"}]
    assert len(restore)==1
    rev={i:[] for i in by}
    for s in stmts:
        for t in targets(s): rev[t].append(s["id"])
    can=set(restore); dq=deque(restore)
    while dq:
        n=dq.popleft()
        for p in rev[n]:
            if p not in can: can.add(p); dq.append(p)
    assert can == set(by)-{sinks[0]}, f"blocks not reaching restore: {sorted(set(by)-can)}"
    for s in stmts:
        if s["type"] in ("Interact","InspectLayout"):
            assert s["fields"].get("onNegative"), f"block {s['id']} ({s['type']}) has null NO path"
    def balance(x):
        stack=[]; q=None; pair={']':'[',')':'('}
        for ch in x:
            if q:
                if ch==q: q=None
            elif ch in "'\"": q=ch
            elif ch in "[(": stack.append(ch)
            elif ch in "])":
                assert stack and stack[-1]==pair[ch], f"unbalanced XPath: {x}"
                stack.pop()
        assert not stack and not q, f"unbalanced XPath: {x}"
    for s in stmts:
        x=(s["fields"].get("xpathExpression") or {}).get("X")
        if x: balance(x)
    print(f"OK: {len(stmts)} blocks, all reachable, all paths reach restore (id {restore[0]}), "
          f"only sink is final toast (id {sinks[0]}), no null NO paths, XPaths balanced.")

if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv)>1 else "KalabargUSSD/kalabarg_flow.json")
