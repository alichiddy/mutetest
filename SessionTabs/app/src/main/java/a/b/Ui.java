package a.b;

import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ScrollView;

/**
 * Small helpers so every typing field in the app behaves the same way: it shows ALL of its text
 * (long text goes on to the next line by itself and the field grows), so nothing is hidden on the right
 * and there is no sliding the cursor sideways to reach it.
 */
final class Ui {
    private Ui() { }

    /** A text field for a name, a link, a short note...: wraps onto more lines and grows. Keyboard Enter stays Next/Done (no new line). */
    static EditText wrap(EditText e) {
        return wrap(e, InputType.TYPE_CLASS_TEXT);
    }

    /** Same, with your own input type (for example "no suggestions"). The multi-line flag is removed so Enter stays Next/Done. */
    static EditText wrap(EditText e, int inputType) {
        e.setHorizontallyScrolling(false);              // never one long line to slide sideways
        e.setMaxLines(Integer.MAX_VALUE);               // as many lines as the text needs
        e.setRawInputType(inputType & ~InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        return e;
    }

    /** A text field for longer text where Enter makes a new line (a message): wraps, grows, at least {@code minLines} lines tall. */
    static EditText multi(EditText e, int minLines) {
        e.setHorizontallyScrolling(false);
        e.setMaxLines(Integer.MAX_VALUE);
        e.setRawInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setMinLines(minLines);
        e.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        return e;
    }

    /** The field inside a padded frame, as a dialog needs it. */
    static FrameLayout frame(Context c, View field) {
        FrameLayout f = new FrameLayout(c);
        int side = (int) (20 * c.getResources().getDisplayMetrics().density + 0.5f);
        int top = (int) (8 * c.getResources().getDisplayMetrics().density + 0.5f);
        f.setPadding(side, top, side, 0);
        f.addView(field, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        return f;
    }

    /** Dialog content in a ScrollView: a very long text can always be reached and the dialog never grows off the screen. */
    static ScrollView scroll(Context c, View content) {
        ScrollView sv = new ScrollView(c);
        sv.addView(content);
        return sv;
    }
}
