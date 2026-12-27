package a.b.helper;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Process;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The only screen of the helper: says what it is and whether the VPN is leaving it alone. */
public class Info extends Activity {
    static volatile boolean open;
    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * d);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        box.addView(line("AB Local Helper", 24, true, 0xFF111111, d));
        box.addView(line("Version " + ProxyService.VERSION, 14, false, 0xFF666666, d));
        box.addView(line("This small app lets AB open chosen sessions through your normal internet while the rest of AB stays on the VPN. "
                + "It does nothing on its own and uses no memory while AB is not using it.", 16, false, 0xFF222222, d));
        status = line("", 18, true, 0xFF222222, d);
        box.addView(status);
        box.addView(line("Set up once: open your VPN app, add \"AB Local Helper\" to the apps that skip the VPN, then reconnect the VPN. "
                + "After that, in AB: hold a session, or tap the 3 dots, and choose \"Local internet\".", 16, false, 0xFF222222, d));
        box.addView(line("If you are not using a VPN right now, \"outside the VPN\" is normal.", 14, false, 0xFF666666, d));
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.WHITE);
        sv.addView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv);
    }

    private TextView line(String s, int sp, boolean bold, int color, float d) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setPadding(0, 0, 0, (int) (14 * d));
        return t;
    }

    @Override
    protected void onStart() {
        super.onStart();
        open = true;
        int v = ProxyService.vpnState(this);
        if (v == 0) {
            status.setText("Right now this helper is OUTSIDE the VPN. Good.");
            status.setTextColor(0xFF1B7F3B);
        } else if (v == 1) {
            status.setText("Right now this helper is INSIDE the VPN. Add it to your VPN app's list of apps that skip the VPN, then reconnect.");
            status.setTextColor(0xFFC62828);
        } else {
            status.setText("Could not tell whether this helper is inside the VPN.");
            status.setTextColor(0xFF555555);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        open = false;
        if (isFinishing() && !ProxyService.running) Process.killProcess(Process.myPid());
    }
}
