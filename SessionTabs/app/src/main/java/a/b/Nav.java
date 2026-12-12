package a.b;

import java.util.ArrayList;

/**
 * "Back goes one step back" for the chain of dialogs (Settings > Automations > an automation > a block ...).
 * Pure Java. A screen that opens other dialogs registers itself with push(); Back on any dialog then
 * reopens the screen it was opened from. Dlg.java connects this to the real dialogs.
 */
final class Nav {
    private Nav() { }

    static final class Entry {
        final String key;
        final Runnable reopen;
        Entry(String key, Runnable reopen) { this.key = key; this.reopen = reopen; }
    }

    private static final ArrayList<Entry> stack = new ArrayList<>();

    /** A screen is shown. Showing the same screen again (after a change) replaces it and everything opened from it. */
    static Entry push(String key, Runnable reopen) {
        for (int i = 0; i < stack.size(); i++) if (stack.get(i).key.equals(key)) { cut(i); break; }
        Entry e = new Entry(key, reopen);
        stack.add(e);
        return e;
    }

    /**
     * Back was pressed on a dialog. self = the dialog's own entry if it is a screen, null for a small dialog
     * (a text box, a choice list ...). Returns true when it went one step back: dismiss runs first, then the parent is reopened.
     * Returns false when there is nothing to go back to: the dialog just closes, as before.
     */
    static boolean back(Entry self, Runnable dismiss) {
        if (self != null) {
            int at = stack.indexOf(self);
            if (at >= 0) cut(at);
        }
        if (stack.isEmpty()) return false;
        Entry up = stack.get(stack.size() - 1);
        dismiss.run();
        up.reopen.run();
        return true;
    }

    /** The chain ended (every dialog is closed). */
    static void clear() { stack.clear(); }

    static int depth() { return stack.size(); }

    private static void cut(int from) {
        while (stack.size() > from) stack.remove(stack.size() - 1);
    }
}
