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
 * Receives shared text and Android map intents, then forwards the original
 * URI/text to Automate through Android's share sheet.
 */
public class MainActivity extends Activity {
    private String sharedText = "";
    private TextView preview;
    private TextView info;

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
        title.setText("Send map location to Automate");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        root.addView(title, matchWrap());

        info = new TextView(this);
        info.setText("The location URI or shared text will be forwarded unchanged. Choose Automate in the next screen.");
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
        hint.setText("In Automate, receive this value with the Content shared block.");
        hint.setTextSize(13);
        hint.setPadding(0, dp(14), 0, 0);
        root.addView(hint, matchWrap());

        setContentView(root);
    }

    private void acceptIntent(Intent intent) {
        if (intent == null) return;

        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        Uri data = intent.getData();

        // A map app intent normally carries its location in Intent.getData(),
        // not in EXTRA_TEXT. Prefer that URI for ACTION_VIEW.
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && data != null) {
            text = data.toString();
            if (info != null) {
                info.setText("Android delivered this map location URI. It will be forwarded unchanged to Automate.");
            }
        } else if (text == null && data != null) {
            text = data.toString();
        }

        if (text == null) {
            Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream != null) text = stream.toString();
        }

        sharedText = text == null ? "" : text.trim();
        if (preview != null) {
            preview.setText(sharedText.isEmpty()
                    ? "No location URI or shared text was received."
                    : sharedText);
        }
    }

    private void forwardToShareSheet() {
        if (sharedText.isEmpty()) {
            Toast.makeText(this, "No map location was received.", Toast.LENGTH_LONG).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, sharedText);
        startActivity(Intent.createChooser(send, "Choose Automate"));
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
