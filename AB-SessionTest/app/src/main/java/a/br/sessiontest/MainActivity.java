package a.br.sessiontest;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;

import java.util.ArrayList;
import java.util.UUID;

public final class MainActivity extends Activity {
    private static final String PREFS = "ab_session_test";
    private static final String KEY_TABS = "tabs";
    private static final String KEY_SELECTED = "selected";
    private static final String START_URL = "https://httpbin.org/cookies";

    private static GeckoRuntime runtime;
    private final ArrayList<TabModel> tabs = new ArrayList<>();
    private LinearLayout tabStrip;
    private EditText address;
    private TextView status;
    private ProgressBar progress;
    private GeckoView geckoView;
    private int activeIndex = -1;

    private static final class TabModel {
        final String id;
        final String contextId;
        boolean separate;
        boolean localRouteLabel;
        String url = START_URL;
        String title = "New tab";
        String savedSessionState;
        GeckoSession session;

        TabModel(String id, String contextId, boolean separate, boolean localRouteLabel) {
            this.id = id;
            this.contextId = SessionProfile.ensureStableId(contextId);
            this.separate = separate;
            this.localRouteLabel = localRouteLabel;
        }
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        if (runtime == null) runtime = GeckoRuntime.create(this);
        buildUi();
        restoreTabs();
        if (tabs.isEmpty()) addTab(false);
        else selectTab(Math.max(0, Math.min(getPreferences(MODE_PRIVATE)
                .getInt(KEY_SELECTED, 0), tabs.size() - 1)));
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(5), dp(4), dp(5), dp(4));

        LinearLayout addressRow = new LinearLayout(this);
        addressRow.setOrientation(LinearLayout.HORIZONTAL);
        address = new EditText(this);
        address.setSingleLine(true);
        address.setTextSize(14);
        address.setHint("Enter a website address");
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        addressRow.addView(address, new LinearLayout.LayoutParams(0, dp(46), 1f));
        Button go = button("Go");
        addressRow.addView(go, new LinearLayout.LayoutParams(dp(58), dp(46)));
        root.addView(addressRow);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabStrip = new LinearLayout(this);
        tabStrip.setOrientation(LinearLayout.HORIZONTAL);
        tabScroll.addView(tabStrip);
        root.addView(tabScroll, new LinearLayout.LayoutParams(-1, dp(46)));

        LinearLayout rowOne = new LinearLayout(this);
        addButton(rowOne, "New Shared", v -> addTab(false));
        addButton(rowOne, "New Separate", v -> addTab(true));
        root.addView(rowOne);

        LinearLayout rowTwo = new LinearLayout(this);
        addButton(rowTwo, "Toggle Session", v -> toggleSession());
        addButton(rowTwo, "Toggle Route Label", v -> toggleRouteLabel());
        root.addView(rowTwo);

        LinearLayout rowThree = new LinearLayout(this);
        addButton(rowThree, "Write Cookie", v -> writeCookie());
        addButton(rowThree, "Read Cookies", v -> readCookies());
        root.addView(rowThree);

        TextView hint = new TextView(this);
        hint.setText("Cookie test: write in one tab, then read in another. Shared tabs should share cookies; Separate tabs should not. Route label here is a visual test only, not real VPN routing.");
        hint.setTextSize(11);
        hint.setPadding(dp(4), dp(4), dp(4), dp(4));
        root.addView(hint);

        status = new TextView(this);
        status.setTextSize(11);
        status.setPadding(dp(4), dp(4), dp(4), dp(4));
        root.addView(status);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));

        geckoView = new GeckoView(this);
        root.addView(geckoView, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        go.setOnClickListener(v -> navigateAddress());
        address.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_GO) {
                navigateAddress();
                return true;
            }
            return false;
        });
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(11);
        return b;
    }

    private void addButton(LinearLayout parent, String label, View.OnClickListener listener) {
        Button b = button(label);
        b.setOnClickListener(listener);
        parent.addView(b, new LinearLayout.LayoutParams(0, dp(42), 1f));
    }

    private void addTab(boolean separate) {
        persistCurrentSession();
        TabModel tab = new TabModel(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                separate, false);
        tabs.add(tab);
        persistTabs();
        selectTab(tabs.size() - 1);
    }

    private void selectTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        if (activeIndex == index && geckoView.getSession() != null) {
            refreshUi();
            return;
        }
        detachVisibleSession();
        activeIndex = index;
        TabModel tab = tabs.get(index);
        ensureSession(tab);
        geckoView.setSession(tab.session);
        tab.session.setActive(true);
        tab.session.setFocused(true);
        address.setText(tab.url);
        getPreferences(MODE_PRIVATE).edit().putInt(KEY_SELECTED, activeIndex).apply();
        refreshUi();
    }

    private void ensureSession(TabModel tab) {
        if (tab.session != null && tab.session.isOpen()) return;
        String contextId = SessionProfile.effectiveContextId(tab.separate, tab.contextId);
        GeckoSessionSettings settings = new GeckoSessionSettings.Builder()
                .contextId(contextId)
                .build();
        tab.session = new GeckoSession(settings);
        tab.session.setProgressDelegate(new GeckoSession.ProgressDelegate() {
            @Override
            public void onPageStart(GeckoSession session, String url) {
                tab.url = url;
                if (currentTab() == tab) address.setText(url);
                persistTabs();
            }

            @Override
            public void onPageStop(GeckoSession session, boolean success) {
                if (currentTab() == tab) {
                    progress.setVisibility(View.GONE);
                    status.setText((success ? "Loaded" : "Load failed") + " · " + tab.title);
                }
                persistTabs();
            }

            @Override
            public void onProgressChange(GeckoSession session, int value) {
                if (currentTab() == tab) {
                    progress.setProgress(value);
                    progress.setVisibility(value >= 100 ? View.GONE : View.VISIBLE);
                }
            }

            @Override
            public void onSessionStateChange(GeckoSession session, GeckoSession.SessionState sessionState) {
                if (sessionState != null) tab.savedSessionState = sessionState.toString();
                persistTabs();
            }
        });
        tab.session.open(runtime);
        if (tab.savedSessionState != null) {
            GeckoSession.SessionState saved = GeckoSession.SessionState.fromString(tab.savedSessionState);
            if (saved != null) tab.session.restoreState(saved);
            else tab.session.loadUri(tab.url);
        } else {
            tab.session.loadUri(tab.url);
        }
    }

    private void detachVisibleSession() {
        GeckoSession visible = geckoView.getSession();
        if (visible == null) return;
        geckoView.releaseSession();
        visible.setFocused(false);
        visible.setActive(false);
    }

    private void toggleSession() {
        TabModel tab = currentTab();
        if (tab == null) return;
        persistCurrentSession();
        detachVisibleSession();
        GeckoSession previous = tab.session;
        tab.session = null;
        tab.separate = !tab.separate;
        if (previous != null) previous.close();
        persistTabs();
        int index = activeIndex;
        activeIndex = -1;
        selectTab(index);
    }

    private void toggleRouteLabel() {
        TabModel tab = currentTab();
        if (tab == null) return;
        tab.localRouteLabel = !tab.localRouteLabel;
        persistTabs();
        refreshUi();
    }

    private void writeCookie() {
        TabModel tab = currentTab();
        if (tab == null) return;
        String value = Uri.encode(tab.id);
        tab.url = "https://httpbin.org/cookies/set?ab_session_test=" + value;
        address.setText(tab.url);
        tab.session.loadUri(tab.url);
    }

    private void readCookies() {
        TabModel tab = currentTab();
        if (tab == null) return;
        tab.url = START_URL;
        address.setText(START_URL);
        tab.session.loadUri(START_URL);
    }

    private void navigateAddress() {
        TabModel tab = currentTab();
        if (tab == null) return;
        String value = address.getText().toString().trim();
        if (value.isEmpty()) return;
        if (!value.matches("(?i)^https?://.*")) {
            if (value.contains(".") && !value.contains(" ")) value = "https://" + value;
            else value = "https://www.google.com/search?q=" + Uri.encode(value);
        }
        tab.url = value;
        tab.session.loadUri(value);
        persistTabs();
    }

    private TabModel currentTab() {
        return activeIndex >= 0 && activeIndex < tabs.size() ? tabs.get(activeIndex) : null;
    }

    private void refreshUi() {
        tabStrip.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            final int index = i;
            TabModel tab = tabs.get(i);
            String mode = tab.separate ? "Separate" : "Shared";
            String route = tab.localRouteLabel ? "LOCAL" : "VPN";
            Button b = button((i == activeIndex ? "▶ " : "") + (i + 1) + " " + mode + " · " + route);
            b.setOnClickListener(v -> selectTab(index));
            tabStrip.addView(b, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)));
        }
        TabModel tab = currentTab();
        if (tab == null) {
            status.setText("No active tab");
            return;
        }
        String effective = SessionProfile.effectiveContextId(tab.separate, tab.contextId);
        String profile = effective == null ? "DEFAULT / SHARED" : effective;
        status.setText("Session: " + (tab.separate ? "SEPARATE" : "SHARED")
                + "\nRoute label: " + (tab.localRouteLabel ? "LOCAL" : "VPN")
                + "\nStable Separate profile: " + tab.contextId
                + "\nActive storage context: " + profile
                + "\nRoute label is metadata only in this test app.");
    }

    private void persistCurrentSession() {
        TabModel tab = currentTab();
        if (tab != null && tab.session != null) {
            tab.session.setActive(false);
            persistTabs();
        }
    }

    private void persistTabs() {
        try {
            JSONArray array = new JSONArray();
            for (TabModel tab : tabs) {
                JSONObject item = new JSONObject();
                item.put("id", tab.id);
                item.put("contextId", tab.contextId);
                item.put("separate", tab.separate);
                item.put("localRouteLabel", tab.localRouteLabel);
                item.put("url", tab.url);
                item.put("title", tab.title);
                if (tab.savedSessionState != null) item.put("sessionState", tab.savedSessionState);
                array.put(item);
            }
            getPreferences(MODE_PRIVATE).edit()
                    .putString(KEY_TABS, array.toString())
                    .putInt(KEY_SELECTED, Math.max(0, activeIndex))
                    .apply();
        } catch (Exception e) {
            android.util.Log.e("ABSessionTest", "Could not save tabs", e);
        }
    }

    private void restoreTabs() {
        String raw = getPreferences(MODE_PRIVATE).getString(KEY_TABS, "");
        if (raw.isEmpty()) return;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                TabModel tab = new TabModel(
                        item.optString("id", UUID.randomUUID().toString()),
                        SessionProfile.ensureStableId(item.optString("contextId", null)),
                        item.optBoolean("separate", false),
                        item.optBoolean("localRouteLabel", false));
                tab.url = item.optString("url", START_URL);
                tab.title = item.optString("title", "New tab");
                tab.savedSessionState = item.optString("sessionState", null);
                if (tab.url == null || tab.url.isEmpty()) tab.url = START_URL;
                tabs.add(tab);
            }
        } catch (Exception e) {
            android.util.Log.e("ABSessionTest", "Could not restore tabs", e);
            tabs.clear();
        }
    }

    @Override
    protected void onPause() {
        persistCurrentSession();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        TabModel tab = currentTab();
        if (tab != null && tab.session != null && geckoView.getSession() == tab.session) {
            tab.session.setActive(true);
            tab.session.setFocused(true);
        }
    }

    @Override
    protected void onStop() {
        persistTabs();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        detachVisibleSession();
        for (TabModel tab : tabs) {
            if (tab.session != null) {
                tab.session.close();
                tab.session = null;
            }
        }
        persistTabs();
        super.onDestroy();
    }
}
