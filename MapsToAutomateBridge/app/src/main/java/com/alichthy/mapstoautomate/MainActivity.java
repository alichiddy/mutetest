package com.alichthy.mapstoautomate;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * WhatsApp -> Maps to Automate -> Android share sheet -> Automate.
 * The original shared text is forwarded unchanged to Automate.
 */
public class MainActivity extends Activity {
    private String sharedText = "";
    private TextView preview;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        acceptIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptIntent(intent);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(28), dp(24), dp(24));
        root.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("Send Google Maps location to Automate");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        root.addView(title, matchWrap());

        TextView info = new TextView(this);
        info.setText("The original WhatsApp share text will be forwarded unchanged. Choose your Automate flow in the next screen.");
        info.setTextSize(15);
        info.setPadding(0, dp(14), 0, dp(14));
        root.addView(info, matchWrap());

        preview = new TextView(this);
        preview.setTextSize(13);
        preview.setTextIsSelectable(true);
        preview.setPadding(dp(12), dp(12), dp(12), dp(12));
        preview.setBackgroundColor(0xFFF0F2F5);
        root.addView(preview, matchWrap());

        Button forward = new Button(this);
        forward.setText("Forward to Automate");
        forward.setOnClickListener(v -> forwardToShareSheet());
        LinearLayout.LayoutParams bp = matchWrap();
        bp.topMargin = dp(20);
        root.addView(forward, bp);

        TextView hint = new TextView(this);
        hint.setText("If Automate is missing, start your Automate flow with its Content shared block first.");
        hint.setTextSize(13);
        hint.setPadding(0, dp(14), 0, 0);
        root.addView(hint, matchWrap());

        setContentView(root);
    }

    private void acceptIntent(Intent intent) {
        if (intent == null) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) {
            Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream != null) text = stream.toString();
        }
        if (text == null) text = "";
        sharedText = text.trim();
        if (preview != null) {
            preview.setText(sharedText.isEmpty()
                    ? "No shared text was received. Share the Google Maps message from WhatsApp again."
                    : sharedText);
        }
    }

    private void forwardToShareSheet() {
        if (sharedText.isEmpty()) {
            Toast.makeText(this, "No Google Maps link was received.", Toast.LENGTH_LONG).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, sharedText);
        startActivity(Intent.createChooser(send, "Choose the Automate flow"));
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
