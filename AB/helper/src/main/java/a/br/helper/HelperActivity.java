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
            "This small companion app provides the local connection used by A B Browser.\n\n" +
            "To use Helper routing for one tab while other tabs keep their normal route:\n" +
            "1. Open your network app's per-app routing settings.\n" +
            "2. Set 'A B Helper' (a.br.helper) to bypass that app's tunnel.\n" +
            "3. Route A B Browser (a.br) as you prefer.\n" +
            "4. Return to A B and turn Helper ON for the chosen tab.\n\n" +
            "If Helper cannot connect directly, A B will keep using the default network route rather than silently bypassing it."
        );
        message.setTextSize(17);
        message.setPadding(28, 32, 28, 32);
        message.setGravity(Gravity.CENTER_VERTICAL);
        setContentView(message);
    }
}
