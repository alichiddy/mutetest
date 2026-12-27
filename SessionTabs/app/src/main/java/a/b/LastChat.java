package a.b;

import java.util.function.Consumer;

/**
 * Step 10: find the REAL last chat of a session, the way Ali does it by hand.
 * Open a NEW chat page, press Back once. If that shows a chat address, that is the true last chat.
 * If it stayed on a New chat page, press Back one more time. Never more than two Backs.
 *
 * This file holds only the decisions (no WebView, no Handler, nothing stays alive): {@link Run} is a small state machine that
 * MainActivity.lastChatStart drives with a timer while it resolves, and that stops by itself. The page is reached through {@link Page}.
 * The only Android-free dependency is Store.chatUrl (what counts as a chat address).
 */
final class LastChat {
    private LastChat() { }

    static final String NEW_URL = "https://claude.ai/new";

    /** The New chat page must open within this time (ms). Not part of the Back budget. */
    static final long LOAD_MAX = 45_000;
    /** One Back must settle within this time (ms). */
    static final long BACK_MAX = 8_000;
    /** All Backs together, and the check that the chat still exists (ms): never more than 20 s. */
    static final long TOTAL_MAX = 20_000;
    /** The question "is this chat still on Claude?" (ms). */
    static final long PROBE_MAX = 6_000;
    /** A Back that keeps the same address (New chat -> New chat) is judged by the loading progress after this time (ms). */
    static final long QUIET_MIN = 1_500;

    /** What the Run needs from the page. Every method must be cheap and must never throw. */
    interface Page {
        /** Address of the page now (null if nothing is loaded). */
        String url();
        /** Loading progress 0..100. */
        int progress();
        /** Position of the page in its back list (-1 = unknown). */
        int index();
        /** Number of entries in the back list (-1 = unknown). */
        int size();
        /** Address of the entry at that position ("" = unknown). */
        String itemUrl(int i);
        /** Press Back: 1 step, or 2 steps at once. */
        void back(int steps);
        /** Is the chat that is open still on Claude? "" = the answer is not ready yet, then "ok", "missing" or "unknown". */
        String probe();
    }

    // ---------------------------------------------------------------- address helpers

    /** Address without query and fragment. */
    static String noQuery(String u) {
        if (u == null) return "";
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        q = u.indexOf('#');
        if (q >= 0) u = u.substring(0, q);
        return u;
    }

    /** True for the New chat page (claude.ai/new, also claude.ai/ which shows the same page). */
    static boolean isNewPage(String u) {
        return noQuery(u).matches("https://claude\\.ai(/new/?|/)?");
    }

    /** The clean chat address if the page is a chat, else "" (same rule as everywhere else in the app). */
    static String chatOf(String u) {
        return Store.chatUrl(u);
    }

    /** The whole chat id (last part of the address), or "" if there is none. */
    static String idOf(String chatUrl) {
        String u = noQuery(chatUrl);
        int s = u.lastIndexOf('/');
        return s >= 0 && s < u.length() - 1 ? u.substring(s + 1) : "";
    }

    /** First 8 characters of a chat id, for the log. */
    static String id8(String chatUrl) {
        String u = noQuery(chatUrl);
        int s = u.lastIndexOf('/');
        String id = s >= 0 ? u.substring(s + 1) : u;
        return id.length() > 8 ? id.substring(0, 8) : id;
    }

    /** Short text of a page for the log: "chat <id8>", "/new" or the path (no host, no query, at most 40 characters). */
    static String shortPage(String u) {
        if (u == null || u.isEmpty()) return "nothing";
        if (!chatOf(u).isEmpty()) return "chat " + id8(u);
        if (isNewPage(u)) return "/new";
        String p = noQuery(u);
        int i = p.indexOf("://");
        if (i >= 0) {
            int s = p.indexOf('/', i + 3);
            p = s >= 0 ? p.substring(s) : "/";
        }
        return p.length() > 40 ? p.substring(0, 40) + "..." : p;
    }

    // ---------------------------------------------------------------- the state machine

    /**
     * One search for the last chat. Create it right after the New chat page was opened, then call {@link #tick} every 300 ms until it
     * returns DONE. Then {@link #chat} is the clean chat address, or "" when the history has no (living) chat to continue.
     */
    static final class Run {
        static final int WAIT = 0, DONE = 1;
        private static final int LOADING = 0, BACKING = 1, PROBING = 2, FINISHED = 3;

        private final Page p;
        private final Consumer<String> log;
        private final long t0;
        private int state = LOADING;
        private int okTicks;              // consecutive ticks on which the New chat page looked fully loaded
        private int backs;                // Back steps used so far (never more than 2)
        private int lastSteps;            // steps of the Back that ran last (2 = both at once)
        private boolean second;           // the chat was reached by the second, separate Back
        private int histSize;             // size of the back list when the New chat page was loaded
        private int expectIdx;            // where the running Back should end in the back list
        private String before = "";       // address before the running Back
        private long tBack0, tStep, tProbe;
        private String found = "";        // chat address the Back reached (while it is checked)

        /** Result: the clean chat address, or "" = no chat in the history. */
        String chat = "";
        /** Result: why there is no chat (for the log), or "". */
        String why = "";
        /** Result: the chat address that Claude reported as gone (deleted), or "". */
        String gone = "";

        Run(Page page, long now, Consumer<String> log) {
            this.p = page;
            this.t0 = now;
            this.log = log;
        }

        int tick(long now) {
            switch (state) {
                case LOADING: return tickLoading(now);
                case BACKING: return tickBacking(now);
                case PROBING: return tickProbing(now);
                default: return DONE;
            }
        }

        private int tickLoading(long now) {
            String u = p.url();
            int idx = p.index(), size = p.size(), prog = p.progress();
            boolean onNew = isNewPage(u);
            boolean atEnd = idx >= 0 && idx == size - 1;   // the page just loaded is the LAST entry of the back list
            String e = idx >= 0 ? p.itemUrl(idx) : "";
            boolean entryOk = e == null || e.isEmpty() || isNewPage(e);   // and that entry is the New chat page (not an old restored one)
            boolean ready = onNew && atEnd && entryOk && prog >= 100;
            okTicks = ready ? okTicks + 1 : 0;             // twice in a row: not a half-built page from before
            if (okTicks >= 2) return startBack(now, idx, size);
            long waited = now - t0;
            boolean other = u != null && !u.isEmpty() && !u.startsWith("about:") && !onNew && prog >= 100 && waited >= 3_000;
            if (other) return finish("", "the New chat page did not open, got " + shortPage(u));
            if (waited >= LOAD_MAX) {
                if (onNew && atEnd && entryOk) return startBack(now, idx, size);   // still loading, but it is there: go on
                return finish("", "the New chat page did not load in " + (LOAD_MAX / 1000) + " s");
            }
            return WAIT;
        }

        private int startBack(long now, int idx, int size) {
            histSize = size;
            String prev = idx >= 1 ? p.itemUrl(idx - 1) : "";
            log.accept("history " + idx + "/" + (size - 1) + ", Back would reach " + (idx >= 1 ? shortPage(prev) : "nothing"));
            if (idx < 1) return finish("", "no history to go back in");
            // the page before is a New chat page too: Back would only stay on a New chat page, so go two steps at once
            int steps = isNewPage(prev) && idx >= 2 ? 2 : 1;
            return goBack(now, idx, steps, true);
        }

        private int goBack(long now, int idx, int steps, boolean first) {
            if (first) tBack0 = now;
            else second = true;   // the separate second Back
            tStep = now;
            before = p.url() == null ? "" : p.url();
            expectIdx = idx - steps;
            backs += steps;
            lastSteps = steps;
            state = BACKING;
            p.back(steps);
            return WAIT;
        }

        private int tickBacking(long now) {
            String u = p.url();
            int prog = p.progress(), idx = p.index();
            long el = now - tStep;
            boolean moved = u != null && !u.equals(before);
            boolean quiet = el >= QUIET_MIN && idx == expectIdx;
            boolean settled = (moved || quiet) && prog >= 100;
            boolean late = el >= BACK_MAX;
            boolean spent = now - tBack0 >= TOTAL_MAX;
            if (!settled && !late && !spent) return WAIT;

            String c = chatOf(u);
            if (!c.isEmpty()) {   // a chat address: it must still exist
                found = c;
                state = PROBING;
                tProbe = now;
                return WAIT;
            }
            // still on a New chat page: ONE more Back, but only after the first Back really arrived (never two Backs in flight)
            if (settled && isNewPage(u) && backs < 2 && idx >= 1 && !spent) return goBack(now, idx, 1, false);
            if (!settled) return finish("", "Back did not finish in " + (el / 1000) + " s, the page shows " + shortPage(u));
            return finish("", "Back reached " + shortPage(u));
        }

        private int tickProbing(long now) {
            String r = p.probe();
            if (r == null) r = "";
            boolean timeUp = now - tProbe >= PROBE_MAX || now - tBack0 >= TOTAL_MAX;
            if (r.isEmpty() && !timeUp) return WAIT;
            String u = p.url();
            if (!found.equals(chatOf(u))) return finish("", "the page left " + shortPage(found) + " for " + shortPage(u));
            if (r.equals("missing")) {
                gone = found;
                return finish("", shortPage(found) + " is gone from Claude");
            }
            if (second) log.accept("still /new, back 2 -> " + shortPage(found));
            else if (lastSteps == 2) log.accept("/new loaded, the page before is /new too, back 2 at once -> " + shortPage(found) + " (history " + histSize + ")");
            else log.accept("/new loaded, back 1 -> " + shortPage(found) + " (history " + histSize + ")");
            if (r.isEmpty() || r.equals("unknown")) log.accept("could not ask Claude if " + shortPage(found) + " still exists, using it");
            return finish(found, "");
        }

        private int finish(String c, String w) {
            state = FINISHED;
            chat = c == null ? "" : c;
            why = w == null ? "" : w;
            if (!why.isEmpty()) log.accept(why);
            return DONE;
        }
    }
}
