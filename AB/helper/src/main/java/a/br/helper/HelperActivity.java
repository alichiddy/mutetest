package a.br.helper;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;

public final class HelperActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView message = new TextView(this);
        message.setText(
            "A B Helper\n\n" +
            "This small companion app provides the local SOCKS proxy used by A B Browser.\n\n" +
            "To use a tab using Helper routing while your other tabs keep using the VPN:\n" +
            "1. Open your network app's per-app routing settings.\n" +
            "2. Exclude 'A B VPN Helper' (a.br.helper) from the VPN.\n" +
            "3. Route A B Browser (a.br) as you prefer.\n" +
            "4. Return to A B and turn Helper ON for the chosen tab.\n\n" +
            "If Helper is not allowed to connect directly, A B will keep using the default network route."
        );
        message.setTextSize(17);
        message.setPadding(28, 32, 28, 32);
        message.setGravity(Gravity.CENTER_VERTICAL);
        setContentView(message);
    }
}
