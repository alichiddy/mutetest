package a.br.geckopoc;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;

import java.util.ArrayList;
import java.util.UUID;

public final class MainActivity extends Activity {
    private static final String PREFS = "gecko_poc_tabs";
    private static final String KEY_TABS = "tabs";
    private static GeckoRuntime runtime;

    private final ArrayList<TabModel> tabs = new ArrayList<>();
    private LinearLayout tabStrip;
    private TextView status;
    private GeckoView geckoView;
    private int activeIndex = -1;

    private static final class TabModel {
        final String id;
        final String contextId;
        boolean separate;
        boolean vpnRoute;
        GeckoSession session;

        TabModel(String id, String contextId, boolean separate, boolean vpnRoute) {
            this.id = id;
            this.contextId = contextId;
            this.separate = separate;
            this.vpnRoute = vpnRoute;
        }

        String label() {
            return (separate ? "Separate" : "Shared") + " · " + (vpnRoute ? "VPN" : "Helper");
        }
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        if (runtime == null) runtime = GeckoRuntime.create(this);
        buildUi();
        restoreTabs();
        if (tabs.isEmpty()) addTab(false);
        else selectTab(0);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(8, 8, 8, 8);
        setContentView(root);

        TextView heading = new TextView(this);
        heading.setText("A B · GeckoView storage isolation test");
        heading.setTextSize(18);
        heading.setPadding(4, 4, 4, 8);
        root.addView(heading);

        tabStrip = new LinearLayout(this);
        tabStrip.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(tabStrip);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(actions);
        addButton(actions, "New Shared", v -> addTab(false));
        addButton(actions, "New Separate", v -> addTab(true));

        LinearLayout settings = new LinearLayout(this);
        settings.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(settings);
        addButton(settings, "Toggle Session", v -> toggleSession());
        addButton(settings, "Toggle Route", v -> toggleRoute());

        LinearLayout cookieActions = new LinearLayout(this);
        cookieActions.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(cookieActions);
        addButton(cookieActions, "Write Cookie", v -> writeCookie());
        addButton(cookieActions, "Read Cookies", v -> readCookies());

        status = new TextView(this);
        status.setTextSize(12);
        status.setPadding(4, 8, 4, 8);
        root.addView(status);

        geckoView = new GeckoView(this);
        root.addView(geckoView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void addButton(LinearLayout parent, String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(11);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        parent.addView(button, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void addTab(boolean separate) {
        TabModel tab = new TabModel(UUID.randomUUID().toString(),
                UUID.randomUUID().toString(), separate, false);
        tabs.add(tab);
        persistTabs();
        rebuildTabStrip();
        selectTab(tabs.size() - 1);
    }

    private void selectTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        activeIndex = index;
        TabModel tab = tabs.get(index);
        if (tab.session == null) {
            String effectiveId = SessionProfile.effectiveContextId(tab.separate, tab.contextId);
            GeckoSessionSettings settings = new GeckoSessionSettings.Builder()
                    .contextId(effectiveId)
                    .build();
            tab.session = new GeckoSession(settings);
            tab.session.open(runtime);
            tab.session.loadUri("https://httpbin.org/cookies");
        }
        geckoView.setSession(tab.session);
        rebuildTabStrip();
        updateStatus();
    }

    private void toggleSession() {
        TabModel tab = currentTab();
        if (tab == null) return;
        tab.separate = !tab.separate;
        GeckoSession old = tab.session;
        tab.session = null;
        selectTab(activeIndex);
        if (old != null) old.close();
        persistTabs();
        updateStatus();
    }

    private void toggleRoute() {
        TabModel tab = currentTab();
        if (tab == null) return;
        tab.vpnRoute = !tab.vpnRoute;
        // Route changes are metadata-only here: no session recreation and no storage change.
        persistTabs();
        rebuildTabStrip();
        updateStatus();
    }

    private void writeCookie() {
        TabModel tab = currentTab();
        if (tab == null) return;
        ensureSession(tab);
        tab.session.loadUri("https://httpbin.org/cookies/set?ab_gecko_poc=" + tab.id);
    }

    private void readCookies() {
        TabModel tab = currentTab();
        if (tab == null) return;
        ensureSession(tab);
        tab.session.loadUri("https://httpbin.org/cookies");
    }

    private void ensureSession(TabModel tab) {
        if (tab.session != null) return;
        String effectiveId = SessionProfile.effectiveContextId(tab.separate, tab.contextId);
        tab.session = new GeckoSession(new GeckoSessionSettings.Builder()
                .contextId(effectiveId).build());
        tab.session.open(runtime);
        geckoView.setSession(tab.session);
    }

    private TabModel currentTab() {
        return activeIndex >= 0 && activeIndex < tabs.size() ? tabs.get(activeIndex) : null;
    }

    private void updateStatus() {
        TabModel tab = currentTab();
        if (tab == null) {
            status.setText("No tab");
            return;
        }
        String effective = SessionProfile.effectiveContextId(tab.separate, tab.contextId);
        status.setText("Tab: " + (activeIndex + 1) + "\nMode: " + tab.label()
                + "\nStable isolated profile ID: " + tab.contextId
                + "\nEngine context ID: " + (effective == null ? "DEFAULT / SHARED" : effective)
                + "\nRoute switching does not change this profile.\n"
                + "POC LIMIT: Helper/VPN routing is not implemented in this test app.");
    }

    private void rebuildTabStrip() {
        tabStrip.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            final int index = i;
            Button button = new Button(this);
            button.setAllCaps(false);
            button.setText((i == activeIndex ? "▶ " : "") + (i + 1));
            button.setTextSize(12);
            button.setOnClickListener(v -> selectTab(index));
            tabStrip.addView(button, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    private void persistTabs() {
        StringBuilder data = new StringBuilder();
        for (TabModel tab : tabs) {
            if (data.length() > 0) data.append('\n');
            data.append(tab.id).append('|').append(tab.contextId).append('|')
                    .append(tab.separate ? '1' : '0').append('|')
                    .append(tab.vpnRoute ? '1' : '0');
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_TABS, data.toString()).apply();
    }

    private void restoreTabs() {
        String raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_TABS, "");
        if (raw.isEmpty()) return;
        for (String line : raw.split("\\n")) {
            String[] fields = line.split("\\|", -1);
            if (fields.length != 4) continue;
            tabs.add(new TabModel(fields[0], fields[1], "1".equals(fields[2]), "1".equals(fields[3])));
        }
        rebuildTabStrip();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) {
            for (TabModel tab : tabs) if (tab.session != null) tab.session.close();
        }
    }
}
