package a.b;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * PC test for LastChat.Run (Step 10). No Android needed: FakeWeb models what a WebView does with its back list
 * (a Back is "pending" at once, the address changes only when it commits, progress rises until the page is loaded, a New chat page
 * with the same address replaces the entry, forward entries are cut by a new load, redirects, a chat that Claude no longer has).
 * Run it with run.sh. It checks the hand-made scenarios and then a few thousand random histories against an oracle that does
 * what Ali does by hand (new chat page, Back once, Back again if it stayed on a New chat page).
 */
public class LastChatTest {
    static int checks = 0, fails = 0;

    static void check(boolean ok, String what) {
        checks++;
        if (!ok) { fails++; System.out.println("  FAIL: " + what); }
    }

    static final String X = "https://claude.ai/chat/11111111-aaaa-4bbb-8ccc-000000000001";
    static final String Y = "https://claude.ai/chat/22222222-aaaa-4bbb-8ccc-000000000002";
    static final String D = "https://claude.ai/chat/dddddddd-aaaa-4bbb-8ccc-00000000000d";
    static final String NEW = "https://claude.ai/new";
    static final String SET = "https://claude.ai/settings/profile";
    static final String LOGIN = "https://claude.ai/login?returnTo=%2Fnew";

    // ------------------------------------------------------------------ the fake WebView

    static final class Fake implements LastChat.Page {
        final List<String> items = new ArrayList<>();
        int idx = -1;
        String url = null;                  // committed address
        int prog = 100;
        long now;
        int tickNo;
        int pendKind = 0, pendIdx = -1;     // 1 = the New chat load, 2 = a Back
        long commitAt, doneAt;
        boolean committed;
        // knobs
        long commitMs = 400, loadMs = 1500, probeMs = 600, lateMs = 800;
        boolean backWorks = true, hideItems = false, neverCommit = false, stuckLoading = false;
        boolean pendingUrlVisible = false;  // getUrl() already shows the page a Back / load is going to (the other possible WebView behaviour)
        int staleProgress = 0;              // after a Back, progress() still says 100 for this many ticks
        int stale = 0;                      // the first N ticks show the old restored New chat page as if it were loaded
        int backTick = -1000;
        final Map<String, String> shown = new HashMap<>();      // entry -> what the page shows once loaded (a redirect)
        final Map<String, String> probes = new HashMap<>();     // chat -> ok | missing | unknown | never
        final Map<String, String> late = new HashMap<>();       // page -> what the page turns into a little after loading
        // what the test wants to know
        int backCalls = 0, backSteps = 0, overlaps = 0;
        long firstBackAt = -1;
        long probeStart = -1;

        void loadNew(long t, List<String> saved, int savedIdx) {
            items.clear();
            items.addAll(saved);
            idx = savedIdx;
            url = null;
            prog = 10;
            pendKind = 1;
            pendIdx = -1;
            commitAt = t + commitMs;
            doneAt = commitAt + (stuckLoading ? 1_000_000 : loadMs);
            committed = false;
        }

        void advance(long t) {
            now = t;
            tickNo++;
            if (pendKind == 0) {
                String l = url == null ? null : late.get(url);
                if (l != null && t >= doneAt + lateMs) { items.set(idx, l); url = l; }
                return;
            }
            if (!committed && !neverCommit && t >= commitAt) {
                committed = true;
                if (pendKind == 1) {
                    while (items.size() > idx + 1) items.remove(items.size() - 1);   // forward entries are cut
                    String s = shown.getOrDefault(NEW, NEW);
                    if (idx >= 0 && NEW.equals(items.get(idx))) items.set(idx, s);   // same address: the entry is replaced
                    else { items.add(s); idx = items.size() - 1; }
                    url = s;
                } else {
                    idx = pendIdx;
                    String s = shown.getOrDefault(items.get(idx), items.get(idx));
                    items.set(idx, s);
                    url = s;
                }
                prog = 40;
            }
            if (committed) {
                if (t >= doneAt) { prog = 100; pendKind = 0; pendIdx = -1; }
                else prog = 40 + (int) (59 * (t - commitAt) / Math.max(1, doneAt - commitAt));
            }
        }

        private boolean staleNow() { return pendKind == 1 && !committed && tickNo <= stale; }

        @Override public String url() {
            if (staleNow()) return NEW;
            if (pendingUrlVisible && pendKind != 0 && !committed) return pendKind == 1 ? shown.getOrDefault(NEW, NEW) : shown.getOrDefault(items.get(pendIdx), items.get(pendIdx));
            return url;
        }
        @Override public int progress() {
            if (staleNow()) return 100;
            if (pendKind == 2 && tickNo - backTick <= staleProgress) return 100;
            return prog;
        }
        @Override public int index() { return staleNow() ? items.size() - 1 : pendKind == 2 ? pendIdx : idx; }
        @Override public int size() { return items.size(); }
        @Override public String itemUrl(int i) { return hideItems || i < 0 || i >= items.size() ? "" : items.get(i); }

        @Override public void back(int steps) {
            backCalls++;
            backSteps += steps;
            if (firstBackAt < 0) firstBackAt = now;
            if (pendKind != 0) overlaps++;
            if (!backWorks) return;
            int from = pendKind == 2 ? pendIdx : idx;
            int to = from - steps;
            if (to < 0) return;
            pendKind = 2;
            pendIdx = to;
            backTick = tickNo;
            commitAt = now + commitMs;
            doneAt = commitAt + (stuckLoading ? 1_000_000 : loadMs);
            committed = false;
            prog = 10;
        }

        @Override public String probe() {
            String c = LastChat.chatOf(url);   // the loaded document, not the pending one
            if (c.isEmpty()) return "";        // the JS answers "nochat" there, and the app keeps asking
            if (probeStart < 0) { probeStart = now; return ""; }
            String v = probes.getOrDefault(c, "ok");
            if (v.equals("never")) return "";
            return now - probeStart >= probeMs ? v : "";
        }
    }

    // ------------------------------------------------------------------ driving one search

    static final class Out {
        LastChat.Run run;
        Fake f;
        long took, backTook;
        final List<String> log = new ArrayList<>();
        boolean timedOut;
        String text() { return String.join(" | ", log); }
    }

    static Out drive(Fake f, List<String> saved, int savedIdx) {
        Out o = new Out();
        o.f = f;
        long start = 1_000;
        f.loadNew(start, saved, savedIdx);
        LastChat.Run r = new LastChat.Run(f, start, o.log::add);
        o.run = r;
        long now = start + 400;
        while (now - start < 200_000) {
            f.advance(now);
            if (r.tick(now) == LastChat.Run.DONE) {
                o.took = now - start;
                o.backTook = f.firstBackAt < 0 ? 0 : now - f.firstBackAt;
                return o;
            }
            now += 300;
        }
        o.timedOut = true;
        return o;
    }

    static List<String> list(String... s) {
        List<String> l = new ArrayList<>();
        for (String x : s) l.add(x);
        return l;
    }

    static Out go(Fake f, String... saved) { return drive(f, list(saved), saved.length - 1); }

    static boolean has(Out o, String part) { return o.text().contains(part); }

    // ------------------------------------------------------------------ scenarios

    static void scenarios() {
        Out o;

        System.out.println("S1  last page was a chat: first Back shows it");
        o = go(new Fake(), SET, X);
        check(!o.timedOut, "S1 finished");
        check(o.run.chat.equals(X), "S1 chat is X, got " + o.run.chat);
        check(o.f.backCalls == 1 && o.f.backSteps == 1, "S1 one Back");
        check(has(o, "/new loaded, back 1 -> chat 11111111 (history 3)"), "S1 log line: " + o.text());
        check(o.f.overlaps == 0, "S1 no Back in flight");

        System.out.println("S2  last page was /new itself (same address, the entry is replaced): first Back is the chat");
        o = go(new Fake(), X, NEW);
        check(o.run.chat.equals(X) && o.f.backSteps == 1, "S2 X with one Back, got " + o.run.chat + " steps " + o.f.backSteps);

        System.out.println("S3  the page before is a New chat page too: both Backs at once");
        o = go(new Fake(), X, NEW, NEW);
        check(o.run.chat.equals(X), "S3 X, got " + o.run.chat);
        check(o.f.backCalls == 1 && o.f.backSteps == 2, "S3 one call of 2 steps");
        check(has(o, "back 2 at once -> chat 11111111"), "S3 log line: " + o.text());

        System.out.println("S4  same history, but the list cannot be read: first Back stays on /new, second Back finds the chat");
        Fake f4 = new Fake();
        f4.hideItems = true;
        o = go(f4, X, NEW, NEW);
        check(o.run.chat.equals(X), "S4 X, got " + o.run.chat);
        check(o.f.backCalls == 2 && o.f.backSteps == 2, "S4 two Backs of 1 step");
        check(has(o, "still /new, back 2 -> chat 11111111"), "S4 log line: " + o.text());
        check(o.f.overlaps == 0, "S4 second Back only after the first arrived");

        System.out.println("S5  no history: nothing to go back to");
        o = go(new Fake());
        check(o.run.chat.isEmpty() && o.f.backCalls == 0, "S5 none, no Back");
        check(has(o, "no history to go back in"), "S5 reason: " + o.text());

        System.out.println("S6  Back lands on a settings page: no chat");
        o = go(new Fake(), X, SET);
        check(o.run.chat.isEmpty() && o.f.backSteps == 1, "S6 none after one Back");
        check(has(o, "Back reached /settings/profile"), "S6 reason: " + o.text());

        System.out.println("S7  /new turns into the login page: no Back at all");
        Fake f7 = new Fake();
        f7.shown.put(NEW, LOGIN);
        o = go(f7, X);
        check(o.run.chat.isEmpty() && o.f.backCalls == 0, "S7 none, no Back, got " + o.run.chat + " backs " + o.f.backCalls);
        check(has(o, "did not open"), "S7 reason: " + o.text());

        System.out.println("S8  the chat Back reaches was deleted (Claude says 404): no chat");
        Fake f8 = new Fake();
        f8.probes.put(D, "missing");
        o = go(f8, X, D);
        check(o.run.chat.isEmpty(), "S8 none, got " + o.run.chat);
        check(has(o, "chat dddddddd is gone from Claude"), "S8 reason: " + o.text());
        check(o.run.gone.equals(D), "S8 the gone chat is reported, got " + o.run.gone);

        System.out.println("S9  a deleted chat that Claude redirects to /new: the second Back reaches the real last chat");
        Fake f9 = new Fake();
        f9.shown.put(D, NEW);
        o = go(f9, X, D);
        check(o.run.chat.equals(X), "S9 X, got " + o.run.chat + " : " + o.text());
        check(o.f.backSteps == 2, "S9 two Backs");

        System.out.println("S10 the New chat page commits but never finishes loading: goes on after 45 s");
        Fake f10 = new Fake();
        f10.stuckLoading = true;
        o = go(f10, X);
        check(!o.timedOut && o.took >= 45_000, "S10 waited the 45 s first, took " + o.took);

        System.out.println("S11 the New chat page never opens");
        Fake f11 = new Fake();
        f11.neverCommit = true;
        o = go(f11, X);
        check(o.run.chat.isEmpty() && o.f.backCalls == 0, "S11 none, no Back");
        check(has(o, "did not load in 45 s"), "S11 reason: " + o.text());

        System.out.println("S12 Back does nothing (the WebView refuses)");
        Fake f12 = new Fake();
        f12.backWorks = false;
        o = go(f12, X);
        check(o.run.chat.isEmpty() && o.backTook <= 9_000, "S12 none within 9 s, took " + o.backTook);
        check(has(o, "Back did not finish"), "S12 reason: " + o.text());

        System.out.println("S13 Claude cannot be asked (Cloudflare, network): the chat is used");
        Fake f13 = new Fake();
        f13.probes.put(X, "unknown");
        o = go(f13, SET, X);
        check(o.run.chat.equals(X), "S13 X");
        check(has(o, "could not ask Claude"), "S13 log: " + o.text());

        System.out.println("S14 the question never gets an answer: the chat is used after 6 s");
        Fake f14 = new Fake();
        f14.probes.put(X, "never");
        o = go(f14, SET, X);
        check(o.run.chat.equals(X) && o.backTook <= 20_000, "S14 X within the 20 s, took " + o.backTook);

        System.out.println("S15 the chat page turns into /new while it is checked: no chat");
        Fake f15 = new Fake();
        f15.late.put(X, NEW);
        f15.probeMs = 3_000;
        o = go(f15, SET, X);
        check(o.run.chat.isEmpty(), "S15 none, got " + o.run.chat + " : " + o.text());
        check(has(o, "the page left chat 11111111 for /new"), "S15 reason: " + o.text());

        System.out.println("S16 a half-built /new from the restored history is on screen for 1 tick: not taken for the new page");
        Fake f16 = new Fake();
        f16.commitMs = 1_200;
        f16.stale = 1;
        o = go(f16, X, NEW);
        check(o.run.chat.equals(X) && o.f.overlaps == 0, "S16 X, got " + o.run.chat);

        System.out.println("S22 the New chat load is still pending while getUrl() already shows /new and progress is stale: the old last entry (a chat) is not taken for it");
        Fake f22 = new Fake();
        f22.commitMs = 2_500;
        f22.pendingUrlVisible = true;
        f22.stale = 4;
        o = go(f22, Y, X);
        check(o.run.chat.equals(X) && o.f.overlaps == 0, "S22 X without a Back during the load, got " + o.run.chat + " overlaps " + o.f.overlaps);

        System.out.println("S17 saved page was not the last entry (user pressed Back before leaving): forward entries are cut");
        o = drive(new Fake(), list(Y, X, SET), 1);
        check(o.run.chat.equals(X), "S17 X, got " + o.run.chat);

        System.out.println("S18 only a New chat page and nothing else before it");
        o = go(new Fake(), NEW, NEW);
        check(o.run.chat.isEmpty(), "S18 none, got " + o.run.chat);

        System.out.println("S19 three New chat pages in a row before the chat: never more than two Backs");
        o = go(new Fake(), X, NEW, NEW, NEW);
        check(o.run.chat.isEmpty() && o.f.backSteps <= 2, "S19 none, steps " + o.f.backSteps);

        System.out.println("S20 slow pages: the whole search stays inside 20 s after the first Back");
        Fake f20 = new Fake();
        f20.hideItems = true;
        f20.commitMs = 3_000;
        f20.loadMs = 4_000;
        o = go(f20, X, NEW, NEW);
        check(o.backTook <= 20_000 + 300, "S20 took " + o.backTook);
        check(o.f.backSteps <= 2, "S20 never more than 2 Back steps");
    }

    static void budget() {
        System.out.println("S21 two slow Backs and a question that never answers: cut at 20 s");
        Fake f = new Fake();
        f.hideItems = true;
        f.commitMs = 3_000;
        f.loadMs = 4_800;
        f.probes.put(X, "never");
        Out o = go(f, X, NEW, NEW);
        check(!o.timedOut && o.backTook <= 20_000 + 300, "S21 took " + o.backTook);
        check(o.run.chat.equals(X), "S21 the chat is still used, got " + o.run.chat);
    }

    // ------------------------------------------------------------------ random histories against the oracle

    static final String[] PAGES = { X, Y, D, NEW, NEW, SET, "https://claude.ai/recents", "https://claude.ai/project/abc" };

    static boolean isChat(String u) { return !LastChat.chatOf(u).isEmpty(); }

    /** What Ali does by hand, on the list as it is after the New chat page loaded. */
    static String oracle(List<String> loaded, Map<String, String> shown, Map<String, String> probes) {
        int n = loaded.size();
        if (n < 2) return "";
        int j = n - 2;
        String e1 = shown.getOrDefault(loaded.get(j), loaded.get(j));
        if (isChat(e1)) return !"missing".equals(probes.get(LastChat.chatOf(e1))) ? LastChat.chatOf(e1) : "";
        if (!LastChat.isNewPage(e1) || j < 1) return "";
        String e2 = shown.getOrDefault(loaded.get(j - 1), loaded.get(j - 1));
        if (isChat(e2)) return !"missing".equals(probes.get(LastChat.chatOf(e2))) ? LastChat.chatOf(e2) : "";
        return "";
    }

    static void fuzz() {
        Random rnd = new Random(10);
        int runs = 4000, mismatches = 0;
        for (int k = 0; k < runs; k++) {
            int n = rnd.nextInt(7);
            List<String> saved = new ArrayList<>();
            for (int i = 0; i < n; i++) saved.add(PAGES[rnd.nextInt(PAGES.length)]);
            int savedIdx = n == 0 ? -1 : (rnd.nextInt(4) == 0 ? rnd.nextInt(n) : n - 1);
            Fake f = new Fake();
            f.commitMs = 100 + rnd.nextInt(1400);
            f.loadMs = 300 + rnd.nextInt(2700);
            f.hideItems = rnd.nextInt(3) == 0;
            f.probeMs = 100 + rnd.nextInt(1900);
            if (rnd.nextInt(4) == 0) f.probes.put(D, "missing");
            if (rnd.nextInt(6) == 0) f.probes.put(Y, "unknown");
            if (rnd.nextInt(6) == 0) f.probes.put(X, "never");
            f.pendingUrlVisible = rnd.nextBoolean();
            f.staleProgress = rnd.nextInt(3) == 0 ? 1 + rnd.nextInt(3) : 0;
            if (rnd.nextInt(3) == 0) f.shown.put(D, NEW);   // Claude sends a deleted chat to the New chat page
            if (rnd.nextInt(8) == 0) f.shown.put(SET, NEW);
            // the list as it is after the New chat page loaded
            List<String> after = new ArrayList<>(n == 0 ? saved : saved.subList(0, savedIdx + 1));
            if (!after.isEmpty() && NEW.equals(after.get(after.size() - 1))) { /* replaced, stays */ } else after.add(NEW);
            String want = oracle(after, f.shown, f.probes);
            Out o = drive(f, saved, savedIdx);
            String tag = "run " + k + " saved=" + short1(saved) + "@" + savedIdx + " hide=" + f.hideItems;
            check(!o.timedOut, tag + " finished");
            check(f.backSteps <= 2, tag + " never more than 2 Back steps, had " + f.backSteps);
            check(f.overlaps == 0, tag + " no Back while another was in flight");
            check(o.backTook <= 20_000 + 300, tag + " inside 20 s, took " + o.backTook);
            if (!o.run.chat.isEmpty()) check(o.run.chat.equals(LastChat.chatOf(f.url)), tag + " the page really shows the chat it returns");
            if (!o.run.chat.equals(want)) {
                mismatches++;
                if (mismatches <= 5) System.out.println("  MISMATCH " + tag + " want " + LastChat.shortPage(want) + " got " + LastChat.shortPage(o.run.chat) + " : " + o.text());
            }
        }
        check(mismatches == 0, "fuzz: " + mismatches + " of " + runs + " runs differ from the by-hand oracle");
        System.out.println("fuzz: " + runs + " random histories, " + mismatches + " differ from the oracle");
    }

    static String short1(List<String> l) {
        StringBuilder sb = new StringBuilder("[");
        for (String s : l) sb.append(LastChat.shortPage(s).replace("chat ", "c")).append(' ');
        return sb.append(']').toString();
    }

    // ------------------------------------------------------------------ small helper checks

    static void helpers() {
        System.out.println("helpers");
        check(LastChat.isNewPage("https://claude.ai/new"), "new");
        check(LastChat.isNewPage("https://claude.ai/new/"), "new/");
        check(LastChat.isNewPage("https://claude.ai/new?q=1#x"), "new?q");
        check(LastChat.isNewPage("https://claude.ai/"), "root");
        check(!LastChat.isNewPage("https://claude.ai/newsletter"), "newsletter is not new");
        check(!LastChat.isNewPage("https://claude.ai/chat/abc"), "chat is not new");
        check(!LastChat.isNewPage(null) && !LastChat.isNewPage(""), "null / empty");
        check(LastChat.chatOf(X + "?a=b#c").equals(X), "chat with query");
        check(LastChat.chatOf(NEW).isEmpty() && LastChat.chatOf(null).isEmpty(), "no chat");
        check(LastChat.id8(X).equals("11111111"), "id8");
        check(LastChat.idOf(X + "?z=1").equals("11111111-aaaa-4bbb-8ccc-000000000001"), "idOf");
        check(LastChat.idOf("https://claude.ai/chat/").isEmpty() && LastChat.idOf(null).isEmpty(), "idOf empty");
        check(LastChat.shortPage(SET).equals("/settings/profile"), "short path");
    }

    public static void main(String[] a) {
        helpers();
        scenarios();
        budget();
        fuzz();
        System.out.println();
        System.out.println(checks + " checks, " + fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
