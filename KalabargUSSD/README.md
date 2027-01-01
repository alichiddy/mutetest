# کد خرید کالابرگ — vivo Y21 fix

Fixed version of `کد خرید کالابرگORGNL.flo` (dial `*500*1463#`, answer `1`,
then answer the purchase code `0058177140`). The original works on a
Realme 7 5G but on a vivo Y21 it types `1`, never taps SEND/OK (you have to
tap it yourself), never fills the second prompt, and sometimes the `1`
lands in the wrong (second) USSD dialog.

**Import `کد خرید کالابرگ-vivo-fixed.flo` in Automate and run it as-is.**
This is a new flow; the original is untouched. It was built and round-trip
verified with the toolkit from `Automate Flow AI.zip` against Automate
1.54.0 (format 115 — the same version that exported the original), but it
has **not** been run on a physical vivo/Realme here, so do the first run
watching the phone.

## Why the original fails on the vivo (decoded original: `original_flow.json`)

The original (16 blocks) is:

```
FlowBeginning → save network type → (maybe) set preferred network →
b="1,0058177140" → us="*500*1463#" → CallNumber → ForEach over Split(b,","):
   pop first value into i → Interact CLICK EditText (block 4)
   → Interact SET TEXT i (block 5) → Interact CLICK Button "SEND" (block 6)
   → loop → Delay 2.5s → ShortcutStart "Copy Mode" → restore network type
```

Diagnosis:

1. **The SEND tap never waits — this is the main bug.** Blocks 4 and 5
   (`Interact` on the `EditText`) have Proceed = *When UI element appeared*
   (`continuity = 1`), but the SEND block (6) has Proceed = *Immediately*
   (`continuity = 0`). With *Immediately*, Automate looks at the screen
   once, right now: if the element isn't visible at that instant the NO
   path is taken. Block 6's NO path is **unconnected**, so the fiber simply
   ends — silently. On the fast Realme the SEND button is already in the
   accessibility tree when block 6 runs, so it works. On the slower vivo
   (window animation, layout still incomplete) block 6 fires too early,
   finds nothing, and dies. From then on nobody is left to fill the second
   prompt — exactly what you see. The Automate docs for `Interact` say the
   NO path is executed "when the UI element isn't visible on screen when
   using proceed *Immediately*", and that "a delay between sequential
   interactions may be needed to ensure the UI has been fully loaded".
2. **Every failure is fatal and loses data.** All `Interact` blocks have
   `onNegative = null`, and the `ForEach`/`ArrayRemove` pops the next value
   *before* interacting with the screen. One missed tap kills the flow and
   that queued value (`1` or the code) is gone — no retry is possible.
3. **No synchronisation between the two prompts.** After SEND there is no
   wait for the first dialog to close / the second to appear, and no check
   that the text actually landed in the field that was just sent from. The
   loop just pops the next value and types into whatever `EditText` is last
   in the tree at that moment. On a slow device that race is decided by
   timing, which is how a value ends up in the "other" dialog. On the
   Realme the whole sequence is fast enough that the race never shows.
4. **Over-specific UI matching, recorded on the Realme.**
   - Package is hardcoded to `com.android.phone` on all three interacts.
     If vivo's USSD window belongs to another package (vendor telephony /
     SystemUI), a *When appeared* block waits forever and an *Immediately*
     block fails instantly.
   - The SEND XPath requires class exactly `android.widget.Button` and
     text/glob exactly `SEND` (case-sensitive). A vivo button labelled
     `Send`, `OK`, `ارسال`, or implemented as `TextView`/`ImageButton`
     will never match.
   - `strict = true` on all interacts: incomplete layouts are rejected.
     During vivo window animations the layout is often incomplete, which
     makes the one-shot SEND block fail even when the button is visible.
5. **Stray block on the success path:** `ShortcutStart` labelled
   "Copy Mode" with a null intent sits between the final delay and the
   network restore. It does nothing useful here (its intent is empty) and
   is removed in the fix.
6. **Network type is only restored on the success path.** If the flow died
   at block 6 (the usual vivo case), the restore block never ran. Note the
   vivo Y21 is 4G-only while the flow forces preferred type `14` copied
   from the 5G Realme setup — that didn't stop the `1` from being typed
   sometimes, so it isn't the primary fault, but see Troubleshooting.

## What the fixed flow does differently (101 blocks)

Same beginning and same values — radio prep (blocks 1–3, copied verbatim),
dial `*500*1463#` (4–5) — then an explicit, per-prompt state machine
instead of the pop-from-queue loop. No value is consumed until its prompt
succeeded.

For **each** prompt (stage 1 = `1`, blocks 15–55; stage 2 = purchase code,
blocks 62–97):

- **Poll-wait** (`InspectLayout`, *Immediately*, `strict = false`, any
  package) until the `EditText` actually exists — bounded (25 s for the
  first prompt), then a timeout message instead of hanging forever.
- **Click** the field, retrying up to 6 times with 0.7 s gaps, short delay.
- **Set text** (`ACTION_SET_TEXT`, 2097152, as in the original), same
  bounded retry, short delay.
- **Verify-or-proceed:** poll until the field's text equals the value just
  typed; retry the set-text up to 3 times, then proceed to SEND anyway
  (verification is advisory, so a device that doesn't expose the field
  text still gets its SEND attempt).
- **SEND stage:** poll for a broadened SEND button — `Button`/`TextView`/
  `ImageButton` whose text/content-description matches
  `(?iu)^\s*(send|ok|ارسال)\s*$` (`fn:matches` is case-insensitive with the
  `(?iu)` prefix), any package, `strict = false` — then click it with
  retries. If that budget runs out, a **fallback** stage repeats the poll
  and click with the original exact XPath + `com.android.phone` package.
  Either success continues the flow; total failure ends with an explanation
  toast rather than silence. Previously the SEND block was a single
  *Immediately* one-shot with `strict = true` and `onNegative = null`.

Between stage 1 and stage 2 there is an explicit **transition wait**
(blocks 56–61): 3 s for the network round-trip, then poll until a prompt
field exists that does **not** still contain `1`. Only then is the code
typed — this is what stops values landing in the wrong dialog.

Every exit path — success and all eight timeouts (blocks 7–14) — converges
on the same cleanup: restore the saved preferred network type (100), then
one toast with the result (101). Nothing in the fixed flow has an
unconnected NO path; `check_flow.py` enforces that, full reachability,
and that every block can reach the restore block.

Net changes vs. the original, in one line each: SEND waits/polls instead
of one-shot immediate · `strict` off · package unrestricted (original
package kept as fallback) · case-insensitive, wider SEND matching · bounded
retries per step, values not popped on failure · verify typed text ·
explicit dialog-change wait between prompts · restore + report on all
paths · stray "Copy Mode" shortcut block removed.

## Files

| file | what |
|---|---|
| `کد خرید کالابرگ-vivo-fixed.flo` | **the fixed flow — import this** (title comes from the file name) |
| `کد خرید کالابرگORGNL.flo` | your original, unchanged |
| `kalabarg_flow.json` | fixed flow as editable JSON (source of the `.flo`) |
| `original_flow.json` | original flow decoded to JSON for reference/diff |
| `build_flow.py` | regenerates `kalabarg_flow.json` (all XPaths/budgets in one place) |
| `check_flow.py` | structural checker (no APK needed) |

## Test on the vivo Y21

1. Import the fixed `.flo` in Automate on the vivo (keep the original flow
   as well — import creates a separate flow). Make sure Automate's
   accessibility service is enabled.
2. On Funtouch OS also exempt Automate from battery killing
   (Settings → Apps → Automate → Battery → don't restrict / allow
   autostart), otherwise the OS may kill the paused fiber while the USSD
   dialog is up.
3. Run the flow and watch one full run. Expected: prompt 1 appears → `1`
   is typed and SEND taps by itself → prompt 2 appears → code is typed and
   SEND taps by itself → result dialog → toast "USSD replies sent…".
4. Run it 3–4 times. If you get a timeout toast, note its exact text —
   it names the stage that failed — and see Troubleshooting.

Automate references: [Interact block](https://llamalab.com/automate/doc/block/interact.html)
(proceed modes, NO-path behaviour, delay advice) ·
[Inspect layout](https://llamalab.com/automate/doc/block/inspect_layout.html) ·
[XPath functions](https://llamalab.com/automate/doc/appendix.html#xpath)
(`fn:matches`, `fn:glob`, `fn:reverse`, `fn:choose`).

## Troubleshooting (in the editor, or tell me the toast text)

- *"SEND/OK button not found"* — the vivo button differs from both XPaths.
  Use Automate's *Inspect user interface* on the vivo while a USSD prompt
  is open, note the button's class/package/text, and either edit the XPath
  in the SEND blocks (ids 37/42 broad, 47/52 and 89/94 fallback for stage 2)
  or change `SEND_BROAD_XPATH` in `build_flow.py` and rebuild.
- *"first/second USSD prompt did not appear"* — increase that stage's poll
  budget (the `tries < N` decision after the poll) or check the USSD
  package on vivo; also try bypassing the radio-prep blocks 2–3 (the Y21
  has no 5G, so forcing preferred type 14 is suspect on this model) to see
  if the dialog timing improves.
- *Code appears in the first prompt* — the network round-trip took longer
  than the transition wait: raise block 56's delay from 3 s to 6 s.
- *Flow stops/dies mid-run with no toast* — Funtouch battery killing;
  see step 2 above. "Cannot import, newer format" — update Automate on
  that phone (this file is format 115 / Automate 1.54, like your original).

## Rebuilding

From the repo root, with the toolkit and APK from `Automate Flow AI.zip`
extracted somewhere:

```bash
python3 KalabargUSSD/build_flow.py
python3 KalabargUSSD/check_flow.py
python3 tool/automate_flow.py --apk Automate_1.54.0-play.apk json2flo \
    KalabargUSSD/kalabarg_flow.json "KalabargUSSD/کد خرید کالابرگ-vivo-fixed.flo"
python3 tool/automate_flow.py --apk Automate_1.54.0-play.apk flo2json \
    "KalabargUSSD/کد خرید کالابرگ-vivo-fixed.flo" roundtrip.json  # sanity: graph must match
```

Note: like the original, this flow contains the purchase code in plain
text — treat the `.flo`/`.json` as private.
