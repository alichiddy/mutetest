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
            "A B VPN Helper\n\n" +
            "This small companion app provides the local SOCKS proxy used by A B Browser.\n\n" +
            "To use a tab with VPN OFF while your other tabs keep using the VPN:\n" +
            "1. Open your VPN app's per-app settings.\n" +
            "2. Exclude 'A B VPN Helper' (a.br.helper) from the VPN.\n" +
            "3. Keep A B Browser included in the VPN.\n" +
            "4. Return to A B and turn VPN OFF for the chosen tab.\n\n" +
            "If the helper is not excluded, A B will keep traffic on the VPN instead of silently bypassing it."
        );
        message.setTextSize(17);
        message.setPadding(28, 32, 28, 32);
        message.setGravity(Gravity.CENTER_VERTICAL);
        setContentView(message);
    }
}
