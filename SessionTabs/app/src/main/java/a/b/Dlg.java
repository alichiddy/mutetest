package a.b;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;

import java.util.ArrayList;

/**
 * AlertDialog.Builder where the Android Back key goes ONE step back (see Nav) instead of closing everything.
 * A screen that opens other dialogs is marked with .screen(key, reopen); every other dialog just returns to the screen it came from.
 */
final class Dlg extends AlertDialog.Builder {
    private static final ArrayList<Dialog> showing = new ArrayList<>();
    private static final Handler H = new Handler(Looper.getMainLooper());

    private String key;
    private Runnable reopen;
    private boolean cancelable = true;

    Dlg(Context c) { super(c); }

    /** Marks this dialog as a screen: Back on a dialog opened from it comes back here. [reopen] shows it again. */
    Dlg screen(String key, Runnable reopen) {
        this.key = key;
        this.reopen = reopen;
        return this;
    }

    @Override
    public AlertDialog.Builder setCancelable(boolean b) {
        cancelable = b;
        return super.setCancelable(b);
    }

    @Override
    public AlertDialog create() {
        final AlertDialog d = super.create();
        final Nav.Entry me = key == null ? null : Nav.push(key, reopen);
        track(d);
        d.setOnKeyListener((dd, code, ev) ->
                code == KeyEvent.KEYCODE_BACK && ev.getAction() == KeyEvent.ACTION_UP && !ev.isCanceled()
                        && cancelable && Nav.back(me, dd::dismiss));
        return d;
    }

    /** A dialog of another kind that is part of the chain (a time picker): the chain stays alive while it is open. */
    static void track(final Dialog d) {
        d.setOnShowListener(dd -> showing.add(d));
        d.setOnDismissListener(dd -> {
            showing.remove(d);
            // when no dialog is open one moment later, the chain is over
            H.post(() -> { if (showing.isEmpty()) Nav.clear(); });
        });
    }

    /** A time picker whose Back / Cancel also goes one step back. */
    static void timePicker(Context c, Runnable back, android.app.TimePickerDialog.OnTimeSetListener l, int h, int m) {
        android.app.TimePickerDialog tp = new android.app.TimePickerDialog(c, l, h, m, true);
        track(tp);
        if (back != null) tp.setOnCancelListener(dd -> back.run());
        tp.show();
    }

    /** The activity is gone. */
    static void reset() {
        showing.clear();
        Nav.clear();
    }
}
