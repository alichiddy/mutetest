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
            "This companion app provides the tunneled connection used by A B Browser's Helper-routed tabs.\n\n" +
            "To configure it:\n" +
            "1. Open your network app's per-app routing settings.\n" +
            "2. Exclude A B Browser (a.br) from that app's tunnel.\n" +
            "3. Keep A B Helper (a.br.helper) included in the tunnel.\n" +
            "4. Return to A B and turn Helper ON for the tabs that should use the tunneled connection.\n\n" +
            "Regular tabs use A B Browser's direct connection. Helper-routed domains use this companion app's connection."
        );
        message.setTextSize(17);
        message.setPadding(28, 32, 28, 32);
        message.setGravity(Gravity.CENTER_VERTICAL);
        setContentView(message);
    }
}
