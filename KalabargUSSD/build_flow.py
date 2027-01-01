#!/usr/bin/env python3
"""Build the fixed Kalabarg USSD flow JSON (automate-flow-json/1).

Run with the toolkit from "Automate Flow AI.zip":
  python3 tool/automate_flow.py --apk Automate_1.54.0-play.apk json2flo kalabarg_flow.json out.flo
"""
import json

# ---- expression helpers -------------------------------------------------
def num(v):      return {"$": "K3.J", "X": float(v)}
def txt(v):      return {"$": "K3.W", "X": v}
def var(n):      return {"var": n}
def link(name):  return {"$link": name}          # resolved to {"stmt": id} later
def boxed(v):    return {"$box": "Integer", "v": v}
def add_tries(): return {"$": "K3.a", "X": var("tries"), "Y": num(1)}
def tries_lt(n): return {"$": "K3.x", "X": var("tries"), "Y": num(n)}

# ---- XPath constants ----------------------------------------------------
EDIT_XPATH = ('fn:reverse((.//*[fn:choose(@class,string(@class),name())='
              '"android.widget.EditText"])[1]/ancestor-or-self::*)')

def edit_text_eq(v):
    return (".//*[fn:choose(@class,string(@class),name())='android.widget.EditText'"
            f" and @android:text='{v}']")

def edit_text_ne(v):
    return (".//*[fn:choose(@class,string(@class),name())='android.widget.EditText'"
            f" and not(@android:text='{v}')]")

SEND_BROAD_XPATH = (
    "fn:reverse((.//*["
    "(fn:choose(@class,string(@class),name())='android.widget.Button'"
    " or fn:choose(@class,string(@class),name())='android.widget.TextView'"
    " or fn:choose(@class,string(@class),name())='android.widget.ImageButton')"
    " and (@android:contentDescription|@android:text[not(../@android:editable)])"
    "[fn:matches(.,'(?iu)^\\s*(send|ok|ارسال)\\s*$')]"
    "])[1]/ancestor-or-self::*)")

SEND_ORIG_XPATH = (
    'fn:reverse((.//*[fn:choose(@class,string(@class),name())="android.widget.Button"'
    ' and (@android:contentDescription|@android:text[not(../@android:editable)])'
    '[fn:glob(.,"SEND")]])[1]/ancestor-or-self::*)')

PKG_PHONE = "com.android.phone"

nodes = {}   # name -> dict(type,x,y,fields)
order = []
ycounter = [0]

def add(name, typ, fields, x=0, y=None):
    assert name not in nodes, name
    if y is None:
        ycounter[0] += 6
        y = ycounter[0]
    nodes[name] = {"type": typ, "x": x, "y": y, "fields": fields}
    order.append(name)
    return name

def L(name): return link(name)

# ---- reusable stage patterns -------------------------------------------
def retry_inc_dec(prefix, loop_target, timeout_target, budget, delay_s):
    """inc tries -> delay -> decision(tries<budget ? loop : timeout)"""
    add(f"{prefix}_inc", "VariableAssign",
        {"variable": var("tries"), "value": add_tries(), "onComplete": L(f"{prefix}_wait")}, x=6)
    add(f"{prefix}_wait", "Delay",
        {"duration": num(delay_s), "continuity": boxed(1), "onComplete": L(f"{prefix}_dec")}, x=6)
    add(f"{prefix}_dec", "ExpressionDecision",
        {"expression": tries_lt(budget), "onPositive": L(loop_target), "onNegative": L(timeout_target)}, x=6)

def poll_inspect(prefix, xpath, budget, delay_s, yes_target, timeout_target, pkg=None):
    """reset tries; loop InspectLayout(Immediately) until xpath matches or budget spent.
    Returns the reset-node name (stage entry)."""
    add(f"{prefix}_reset", "VariableAssign",
        {"variable": var("tries"), "value": num(0), "onComplete": L(f"{prefix}_poll")})
    f = {"continuity": boxed(0), "strict": num(0), "xpathExpression": txt(xpath),
         "onPositive": L(yes_target), "onNegative": L(f"{prefix}_inc")}
    if pkg: f["packageName"] = txt(pkg)
    add(f"{prefix}_poll", "InspectLayout", f)
    retry_inc_dec(prefix, f"{prefix}_poll", timeout_target, budget, delay_s)
    return f"{prefix}_reset"

def interact_retry(prefix, action, argx, xpath, budget, delay_s, yes_target, timeout_target, pkg=None):
    """reset tries; loop Interact(Immediately) CLICK/SETTEXT until YES or budget spent."""
    add(f"{prefix}_reset", "VariableAssign",
        {"variable": var("tries"), "value": num(0), "onComplete": L(f"{prefix}_act")})
    f = {"action": num(action), "continuity": boxed(0), "strict": num(0),
         "xpathExpression": txt(xpath), "onPositive": L(yes_target), "onNegative": L(f"{prefix}_inc")}
    if argx is not None: f["argX"] = argx
    if pkg: f["packageName"] = txt(pkg)
    add(f"{prefix}_act", "Interact", f)
    retry_inc_dec(prefix, f"{prefix}_act", timeout_target, budget, delay_s)
    return f"{prefix}_reset"

def delay_to(name, seconds, target, x=0):
    add(name, "Delay", {"duration": num(seconds), "continuity": boxed(1), "onComplete": L(target)}, x=x)
    return name

def timeout_node(name, message):
    """VariableAssign resultMsg=message -> restore"""
    add(name, "VariableAssign",
        {"variable": var("resultMsg"), "value": txt(message), "onComplete": L("restore")}, x=-6)
    return name

# ---- flow ----------------------------------------------------------------
add("begin", "FlowBeginning",
    {"title": "کد خرید کالابرگ (vivo fixed)", "hidden": 0, "parallel": 0,
     "varPayload": var("کدخریدکالابرگ"), "onComplete": L("net_check")})

# radio prep: copied verbatim from original (ids 12/11)
add("net_check", "MobileNetworkPreferred",
    {"continuity": boxed(0), "networkType": {"$": "K3.s", "X": 12.0},
     "varCurrentNetworkType": var("data"),
     "onPositive": L("set_ussd"), "onNegative": L("net_set")})
add("net_set", "MobileNetworkPreferredSet",
    {"networkType": {"$": "K3.s", "X": 14.0}, "onComplete": L("set_ussd")}, x=6)
add("set_ussd", "VariableAssign",
    {"variable": var("us"), "value": txt("*500*1463#"), "onComplete": L("dial")})
add("dial", "CallNumber", {"phoneNumber": var("us"), "onComplete": L("dial_wait")})
delay_to("dial_wait", 2, "s1_wait_reset")

# timeout sinks (created early; symbolic links resolve later)
timeout_node("to_s1_edit",  "Timeout: first USSD prompt did not appear.")
timeout_node("to_s1_click", "Timeout: could tap the USSD text field (step 1).")
timeout_node("to_s1_set",   "Timeout: could not enter '1' in the USSD field.")
timeout_node("to_s1_send",  "Timeout: SEND/OK button not found (step 1). Tap it manually, then rerun.")
timeout_node("to_s2_edit",  "Timeout: second USSD prompt did not appear.")
timeout_node("to_s2_click", "Timeout: could tap the USSD text field (step 2).")
timeout_node("to_s2_set",   "Timeout: could not enter the purchase code.")
timeout_node("to_s2_send",  "Timeout: SEND/OK button not found (step 2). Tap it manually, then rerun.")

# STAGE 1: enter "1"
poll_inspect("s1_wait", EDIT_XPATH, budget=25, delay_s=1, yes_target="s1_click_reset", timeout_target="to_s1_edit")
interact_retry("s1_click", 16, None, EDIT_XPATH, budget=6, delay_s=0.7, yes_target="s1_focus_delay", timeout_target="to_s1_click")
delay_to("s1_focus_delay", 0.5, "s1_set_reset")
interact_retry("s1_set", 2097152, txt("1"), EDIT_XPATH, budget=6, delay_s=0.7, yes_target="s1_postset_delay", timeout_target="to_s1_set")
delay_to("s1_postset_delay", 0.7, "s1_verify_reset")
# verify-or-proceed: inspect text=='1'; YES->send; NO retries set-text (<=3) then proceeds to send anyway
add("s1_verify_reset", "VariableAssign", {"variable": var("tries"), "value": num(0), "onComplete": L("s1_verify")})
add("s1_verify", "InspectLayout",
    {"continuity": boxed(0), "strict": num(0), "xpathExpression": txt(edit_text_eq("1")),
     "onPositive": L("s1_send_poll_reset"), "onNegative": L("s1_verify_inc")})
add("s1_verify_inc", "VariableAssign",
    {"variable": var("tries"), "value": add_tries(), "onComplete": L("s1_verify_dec")}, x=6)
add("s1_verify_dec", "ExpressionDecision",
    {"expression": tries_lt(3), "onPositive": L("s1_set_act"), "onNegative": L("s1_send_poll_reset")}, x=6)

# SEND stage 1: broad poll -> click; fallback original XPath+package -> click; else timeout
poll_inspect("s1_send_poll", SEND_BROAD_XPATH, budget=12, delay_s=0.5, yes_target="s1_send_click_reset", timeout_target="s1_send_fb_poll_reset")
interact_retry("s1_send_click", 16, None, SEND_BROAD_XPATH, budget=6, delay_s=0.5, yes_target="s2_trans_wait", timeout_target="s1_send_fb_poll_reset")
poll_inspect("s1_send_fb_poll", SEND_ORIG_XPATH, budget=8, delay_s=0.5, yes_target="s1_send_fb_click_reset", timeout_target="to_s1_send", pkg=PKG_PHONE)
interact_retry("s1_send_fb_click", 16, None, SEND_ORIG_XPATH, budget=6, delay_s=0.5, yes_target="s2_trans_wait", timeout_target="to_s1_send", pkg=PKG_PHONE)

# TRANSITION: give prompt-2 time to arrive, then wait until a prompt field exists that does NOT still contain "1"
delay_to("s2_trans_wait", 3, "s2_wait_reset")
poll_inspect("s2_wait", edit_text_ne("1"), budget=25, delay_s=1, yes_target="s2_click_reset", timeout_target="to_s2_edit")

# STAGE 2: enter the purchase code
interact_retry("s2_click", 16, None, EDIT_XPATH, budget=6, delay_s=0.7, yes_target="s2_focus_delay", timeout_target="to_s2_click")
delay_to("s2_focus_delay", 0.5, "s2_set_reset")
CODE = "0058177140"
interact_retry("s2_set", 2097152, txt(CODE), EDIT_XPATH, budget=6, delay_s=0.7, yes_target="s2_postset_delay", timeout_target="to_s2_set")
delay_to("s2_postset_delay", 0.7, "s2_verify_reset")
add("s2_verify_reset", "VariableAssign", {"variable": var("tries"), "value": num(0), "onComplete": L("s2_verify")})
add("s2_verify", "InspectLayout",
    {"continuity": boxed(0), "strict": num(0), "xpathExpression": txt(edit_text_eq(CODE)),
     "onPositive": L("s2_send_poll_reset"), "onNegative": L("s2_verify_inc")})
add("s2_verify_inc", "VariableAssign",
    {"variable": var("tries"), "value": add_tries(), "onComplete": L("s2_verify_dec")}, x=6)
add("s2_verify_dec", "ExpressionDecision",
    {"expression": tries_lt(3), "onPositive": L("s2_set_act"), "onNegative": L("s2_send_poll_reset")}, x=6)

poll_inspect("s2_send_poll", SEND_BROAD_XPATH, budget=12, delay_s=0.5, yes_target="s2_send_click_reset", timeout_target="s2_send_fb_poll_reset")
interact_retry("s2_send_click", 16, None, SEND_BROAD_XPATH, budget=6, delay_s=0.5, yes_target="success_msg", timeout_target="s2_send_fb_poll_reset")
poll_inspect("s2_send_fb_poll", SEND_ORIG_XPATH, budget=8, delay_s=0.5, yes_target="s2_send_fb_click_reset", timeout_target="to_s2_send", pkg=PKG_PHONE)
interact_retry("s2_send_fb_click", 16, None, SEND_ORIG_XPATH, budget=6, delay_s=0.5, yes_target="success_msg", timeout_target="to_s2_send", pkg=PKG_PHONE)

# success + cleanup (restore on EVERY exit path)
add("success_msg", "VariableAssign",
    {"variable": var("resultMsg"),
     "value": txt("USSD replies sent. Check the result dialog on screen."),
     "onComplete": L("success_wait")})
delay_to("success_wait", 2.5, "restore")
add("restore", "MobileNetworkPreferredSet",
    {"networkType": var("data"), "onComplete": L("final_toast")})
add("final_toast", "ToastShow",
    {"message": var("resultMsg"), "duration": num(5)})

# ---- resolve symbolic links, assign ids ----------------------------------
ids = {name: i + 1 for i, name in enumerate(order)}

def resolve(v):
    if isinstance(v, dict):
        if set(v) == {"$link"}:
            return {"stmt": ids[v["$link"]]}
        return {k: resolve(x) for k, x in v.items()}
    if isinstance(v, list):
        return [resolve(x) for x in v]
    return v

statements = []
for name in order:
    n = nodes[name]
    statements.append({"id": ids[name], "type": n["type"], "x": n["x"], "y": n["y"],
                       "fields": resolve(n["fields"])})

doc = {"format": "automate-flow-json/1", "title": "کد خرید کالابرگ (vivo fixed)",
       "statements": statements}
out = "KalabargUSSD/kalabarg_flow.json"
with open(out, "w", encoding="utf-8") as f:
    json.dump(doc, f, ensure_ascii=False, indent=1)
print(f"wrote {out}: {len(statements)} blocks")
for name in order:
    print(f'{ids[name]:3d} {name:22s} {nodes[name]["type"]}')
