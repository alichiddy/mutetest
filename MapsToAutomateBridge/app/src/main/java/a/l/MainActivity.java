package a.l;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.graphics.Typeface;
import android.view.DragEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final String PREFS = "al_bridge";
    private static final String KEY_FLOW = "flow_uri";
    private static final String KEY_HISTORY = "history";
    private static final String KEY_FOLDERS = "folders";
    private static final String KEY_SELECTED_FOLDER = "selected_folder";
    private static final String ALL_LOCATIONS = "All locations";
    private static final String AUTOMATE_ACTION = "com.llamalab.automate.intent.action.START_FLOW";
    private static final String AUTOMATE_PACKAGE = "com.llamalab.automate";
    private final ArrayList<LocationItem> history = new ArrayList<>();
    private final ArrayList<String> folders = new ArrayList<>();
    private LinearLayout content;
    private LinearLayout historyContainer;
    private Spinner folderSpinner;
    private String selectedFolder = ALL_LOCATIONS;

    private interface FolderCreatedListener {
        void onCreated(String folderName);
    }

    private static class LocationItem {
        String label;
        String text;
        double lat;
        double lon;
        long time;
        boolean favorite;
        String folder = "Unfiled";

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("label", label);
            o.put("text", text);
            o.put("lat", lat);
            o.put("lon", lon);
            o.put("time", time);
            o.put("favorite", favorite);
            o.put("folder", folder == null || folder.trim().isEmpty() ? "Unfiled" : folder);
            return o;
        }

        static LocationItem fromJson(JSONObject o) throws Exception {
            LocationItem x = new LocationItem();
            x.label = o.optString("label", "Saved location");
            x.text = o.optString("text", "");
            x.lat = o.getDouble("lat");
            x.lon = o.getDouble("lon");
            x.time = o.optLong("time", System.currentTimeMillis());
            x.favorite = o.optBoolean("favorite", false);
            x.folder = o.optString("folder", "Unfiled");
            if (x.folder == null || x.folder.trim().isEmpty()) x.folder = "Unfiled";
            return x;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        loadHistory();
        buildUi();
        handleIncoming(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncoming(intent);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(18), dp(16), dp(24));
        scroll.addView(content);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("A L");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        content.addView(title, params());

        TextView subtitle = new TextView(this);
        subtitle.setText("Your saved locations");
        subtitle.setTextSize(14);
        subtitle.setPadding(0, dp(2), 0, dp(12));
        content.addView(subtitle, params());

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        content.addView(toolbar, params());

        folderSpinner = new Spinner(this);
        ArrayList<String> folderOptions = getFolderOptions();
        ArrayAdapter<String> folderAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, folderOptions);
        folderAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        folderSpinner.setAdapter(folderAdapter);
        int selectedPosition = folderOptions.indexOf(selectedFolder);
        folderSpinner.setSelection(selectedPosition < 0 ? 0 : selectedPosition);
        folderSpinner.setContentDescription("Filter locations by folder");
        folderSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String choice = String.valueOf(parent.getItemAtPosition(position));
                if (!choice.equals(selectedFolder)) {
                    selectedFolder = choice;
                    prefs().edit().putString(KEY_SELECTED_FOLDER, selectedFolder).apply();
                    renderHistory();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams spinnerParams = new LinearLayout.LayoutParams(
                0, dp(48), 1f);
        spinnerParams.rightMargin = dp(4);
        toolbar.addView(folderSpinner, spinnerParams);

        Button addFolder = iconButton("＋", "Create folder");
        addFolder.setOnClickListener(v -> createFolder(null));
        toolbar.addView(addFolder, fixedIconParams());

        Button flowSettings = iconButton("⚙", "Choose or change Automate flow");
        flowSettings.setOnClickListener(v -> editFlow());
        toolbar.addView(flowSettings, fixedIconParams());

        String savedFlow = prefs().getString(KEY_FLOW, "");
        TextView flowInfo = new TextView(this);
        flowInfo.setText(savedFlow == null || savedFlow.trim().isEmpty()
                ? "Automate flow not selected"
                : "Automate flow connected");
        flowInfo.setTextSize(12);
        flowInfo.setPadding(0, dp(2), 0, dp(12));
        content.addView(flowInfo, params());

        TextView heading = new TextView(this);
        heading.setText("Locations");
        heading.setTextSize(20);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setPadding(0, dp(6), 0, dp(2));
        content.addView(heading, params());

        TextView hint = new TextView(this);
        hint.setText("Long-press a location and drag it to rearrange. Pinned locations stay above the rest.");
        hint.setTextSize(12);
        hint.setPadding(0, 0, 0, dp(10));
        content.addView(hint, params());

        historyContainer = new LinearLayout(this);
        historyContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(historyContainer, params());
        renderHistory();
    }

    private ArrayList<String> getFolderOptions() {
        ArrayList<String> options = new ArrayList<>();
        options.add(ALL_LOCATIONS);
        options.addAll(folders);
        return options;
    }

    private void refreshFolderSpinner() {
        if (folderSpinner == null) return;
        ArrayList<String> options = getFolderOptions();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        folderSpinner.setAdapter(adapter);
        int position = options.indexOf(selectedFolder);
        folderSpinner.setSelection(position < 0 ? 0 : position);
    }

    private void renderHistory() {
        if (historyContainer == null) return;
        historyContainer.removeAllViews();
        sortPinnedFirst();

        ArrayList<LocationItem> visible = new ArrayList<>();
        for (LocationItem item : history) {
            if (ALL_LOCATIONS.equals(selectedFolder) || selectedFolder.equals(item.folder)) {
                visible.add(item);
            }
        }

        if (visible.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No locations here yet. Share a location with A L or move one into this folder.");
            empty.setTextSize(14);
            empty.setPadding(0, dp(12), 0, dp(12));
            historyContainer.addView(empty, params());
            return;
        }

        boolean hasPinned = false;
        for (LocationItem item : visible) hasPinned |= item.favorite;
        boolean pinnedHeaderShown = false;
        boolean locationsHeaderShown = false;

        for (LocationItem item : visible) {
            if (item.favorite && !pinnedHeaderShown) {
                addSectionHeader("Pinned");
                pinnedHeaderShown = true;
            } else if (!item.favorite && !locationsHeaderShown) {
                if (hasPinned) addSectionHeader("Other locations");
                locationsHeaderShown = true;
            }
            historyContainer.addView(createLocationCard(item), params());
        }
    }

    private void addSectionHeader(String label) {
        TextView header = new TextView(this);
        header.setText(label);
        header.setTextSize(13);
        header.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        header.setPadding(dp(2), dp(8), dp(2), dp(6));
        historyContainer.addView(header, params());
    }

    private LinearLayout createLocationCard(LocationItem item) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        card.setBackgroundColor(0xFFF0F2F5);
        LinearLayout.LayoutParams cardParams = params();
        cardParams.bottomMargin = dp(9);
        card.setTag(item);

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        card.addView(nameRow, params());

        TextView name = new TextView(this);
        name.setText(item.label == null ? "Saved location" : item.label);
        name.setTextSize(17);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nameRow.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (ALL_LOCATIONS.equals(selectedFolder)) {
            TextView folderLabel = new TextView(this);
            folderLabel.setText("📁 " + (item.folder == null ? "Unfiled" : item.folder));
            folderLabel.setTextSize(11);
            folderLabel.setPadding(dp(5), 0, 0, 0);
            nameRow.addView(folderLabel, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        addCoordinateRow(card, "Latitude", item.lat, "Copy latitude");
        addCoordinateRow(card, "Longitude", item.lon, "Copy longitude");

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(android.view.Gravity.CENTER_VERTICAL);
        actions.addView(iconButton(item.favorite ? "📌" : "📍",
                item.favorite ? "Unpin location" : "Pin location"), weightParams());
        actions.getChildAt(actions.getChildCount() - 1).setOnClickListener(v -> toggleFavorite(item));

        Button send = iconButton("➤", "Send coordinates to Automate");
        send.setOnClickListener(v -> sendToFlow(item));
        actions.addView(send, weightParams());

        Button share = iconButton("↗", "Share location");
        share.setOnClickListener(v -> shareLocation(item));
        actions.addView(share, weightParams());

        Button rename = iconButton("✎", "Rename location");
        rename.setOnClickListener(v -> renameLocation(history.indexOf(item)));
        actions.addView(rename, weightParams());

        Button copyAll = iconButton("⧉", "Copy both coordinates");
        copyAll.setOnClickListener(v -> copyCoordinates(item));
        actions.addView(copyAll, weightParams());

        Button move = iconButton("▣", "Move to folder");
        move.setOnClickListener(v -> showMoveFolderDialog(item));
        actions.addView(move, weightParams());

        Button map = iconButton("⌖", "Open map");
        map.setOnClickListener(v -> openMap(item));
        actions.addView(map, weightParams());

        Button delete = iconButton("×", "Delete location");
        delete.setOnClickListener(v -> deleteLocation(item));
        actions.addView(delete, weightParams());

        card.addView(actions, params());

        card.setOnLongClickListener(v -> {
            ClipData dragData = ClipData.newPlainText("A L location", item.label == null ? "" : item.label);
            View.DragShadowBuilder shadow = new View.DragShadowBuilder(card);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                card.startDragAndDrop(dragData, shadow, item, 0);
            } else {
                card.startDrag(dragData, shadow, item, 0);
            }
            Toast.makeText(this, "Drag onto another location to rearrange.", Toast.LENGTH_SHORT).show();
            return true;
        });

        card.setOnDragListener((view, event) -> {
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_STARTED:
                    return event.getLocalState() instanceof LocationItem;
                case DragEvent.ACTION_DRAG_ENTERED:
                    view.setBackgroundColor(0xFFDCE6F1);
                    return true;
                case DragEvent.ACTION_DRAG_EXITED:
                    view.setBackgroundColor(0xFFF0F2F5);
                    return true;
                case DragEvent.ACTION_DROP:
                    view.setBackgroundColor(0xFFF0F2F5);
                    Object state = event.getLocalState();
                    if (!(state instanceof LocationItem)) return false;
                    LocationItem moving = (LocationItem) state;
                    if (moving == item) return true;
                    if (moving.favorite != item.favorite || !safeFolder(moving).equals(safeFolder(item))) {
                        Toast.makeText(this, "Rearrange within the same folder and pinned group. Use Move to folder to change folders.", Toast.LENGTH_LONG).show();
                        return false;
                    }
                    reorderLocation(moving, item);
                    return true;
                case DragEvent.ACTION_DRAG_ENDED:
                    view.setBackgroundColor(0xFFF0F2F5);
                    return true;
                default:
                    return true;
            }
        });
        return card;
    }

    private void addCoordinateRow(LinearLayout card, String label, double coordinate, String description) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView value = new TextView(this);
        value.setText(String.format(Locale.US, "%s: %.6f", label, coordinate));
        value.setTextSize(13);
        row.addView(value, new LinearLayout.LayoutParams(0, dp(42), 1f));
        Button copy = iconButton("⧉", description);
        copy.setOnClickListener(v -> copyText(
                String.format(Locale.US, "%.6f", coordinate), label));
        row.addView(copy, fixedIconParams());
        card.addView(row, params());
    }

    private Button iconButton(String glyph, String description) {
        Button button = new Button(this);
        button.setText(glyph);
        button.setTextSize(21);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(dp(44));
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(description);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) button.setTooltipText(description);
        return button;
    }

    private LinearLayout.LayoutParams fixedIconParams() {
        return new LinearLayout.LayoutParams(dp(46), dp(46));
    }

    private LinearLayout.LayoutParams weightParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, dp(46), 1f);
        p.leftMargin = dp(1);
        p.rightMargin = dp(1);
        return p;
    }

    private String safeFolder(LocationItem item) {
        return item.folder == null || item.folder.trim().isEmpty() ? "Unfiled" : item.folder;
    }

    private void sortPinnedFirst() {
        ArrayList<LocationItem> sorted = new ArrayList<>();
        for (LocationItem item : history) if (item.favorite) sorted.add(item);
        for (LocationItem item : history) if (!item.favorite) sorted.add(item);
        if (sorted.size() == history.size()) {
            history.clear();
            history.addAll(sorted);
        }
    }

    private void toggleFavorite(LocationItem item) {
        if (!history.contains(item)) return;
        item.favorite = !item.favorite;
        history.remove(item);
        if (item.favorite) {
            int firstUnpinned = 0;
            while (firstUnpinned < history.size() && history.get(firstUnpinned).favorite) firstUnpinned++;
            history.add(firstUnpinned, item);
        } else {
            history.add(item);
        }
        saveHistory();
        renderHistory();
    }

    private void reorderLocation(LocationItem moving, LocationItem target) {
        int from = history.indexOf(moving);
        if (from < 0 || !history.contains(target)) return;
        history.remove(from);
        int targetIndex = history.indexOf(target);
        history.add(Math.max(0, targetIndex), moving);
        saveHistory();
        renderHistory();
    }

    private void copyCoordinates(LocationItem item) {
        copyText(String.format(Locale.US, "%.6f,%.6f", item.lat, item.lon), "Coordinates");
    }

    private void copyText(String text, String label) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            Toast.makeText(this, "Clipboard unavailable.", Toast.LENGTH_SHORT).show();
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
        Toast.makeText(this, label + " copied.", Toast.LENGTH_SHORT).show();
    }

    private void createFolder(FolderCreatedListener listener) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Folder name (e.g. US, Kuwait)");
        new AlertDialog.Builder(this)
                .setTitle("Create folder")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty() || ALL_LOCATIONS.equalsIgnoreCase(name)) {
                        Toast.makeText(this, "Enter a valid folder name.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    for (String folder : folders) {
                        if (folder.equalsIgnoreCase(name)) {
                            Toast.makeText(this, "That folder already exists.", Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }
                    folders.add(name);
                    saveFolders();
                    selectedFolder = name;
                    prefs().edit().putString(KEY_SELECTED_FOLDER, selectedFolder).apply();
                    refreshFolderSpinner();
                    renderHistory();
                    if (listener != null) listener.onCreated(name);
                }).show();
    }

    private void showMoveFolderDialog(LocationItem item) {
        ArrayList<String> choices = new ArrayList<>(folders);
        choices.add("＋ Create new folder…");
        new AlertDialog.Builder(this)
                .setTitle("Move to folder")
                .setItems(choices.toArray(new String[0]), (dialog, which) -> {
                    if (which == folders.size()) {
                        createFolder(name -> {
                            item.folder = name;
                            saveHistory();
                            renderHistory();
                        });
                    } else if (which >= 0 && which < folders.size()) {
                        item.folder = folders.get(which);
                        saveHistory();
                        renderHistory();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void deleteLocation(LocationItem item) {
        new AlertDialog.Builder(this)
                .setTitle("Delete location?")
                .setMessage("Delete “" + (item.label == null ? "Saved location" : item.label) + "” from A L history?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    history.remove(item);
                    saveHistory();
                    renderHistory();
                })
                .show();
    }

    private void handleIncoming(Intent intent) {

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(24), dp(20), dp(28));
        scroll.addView(content);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("A L");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        content.addView(title, params());

        TextView subtitle = new TextView(this);
        subtitle.setText("WhatsApp locations → Automate");
        subtitle.setTextSize(15);
        subtitle.setPadding(0, dp(4), 0, dp(16));
        content.addView(subtitle, params());

        Button flow = new Button(this);
        flow.setText("Choose / change Automate flow");
        flow.setOnClickListener(v -> editFlow());
        content.addView(flow, params());

        TextView flowInfo = new TextView(this);
        String savedFlow = prefs().getString(KEY_FLOW, "");
        flowInfo.setText(savedFlow.isEmpty()
                ? "No flow selected yet. Paste the Flow URI from Automate's Flow beginning block."
                : "Selected flow:\n" + savedFlow);
        flowInfo.setTextSize(12);
        flowInfo.setPadding(0, dp(4), 0, dp(16));
        content.addView(flowInfo, params());

        TextView heading = new TextView(this);
        heading.setText("Saved locations");
        heading.setTextSize(20);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setPadding(0, dp(8), 0, dp(8));
        content.addView(heading, params());
        renderHistory();
    }

    private void renderHistory() {
        while (content.getChildCount() > 5) content.removeViewAt(5);
        if (history.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No locations saved yet. Open or share a WhatsApp location with A L and it will be saved here.");
            empty.setTextSize(14);
            empty.setPadding(0, dp(8), 0, dp(12));
            content.addView(empty, params());
            return;
        }

        for (int i = 0; i < history.size(); i++) {
            final int index = i;
            LocationItem item = history.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackgroundColor(0xFFF0F2F5);
            LinearLayout.LayoutParams cp = params();
            cp.bottomMargin = dp(10);
            content.addView(card, cp);

            TextView name = new TextView(this);
            name.setText((item.favorite ? "★  " : "") + item.label);
            name.setTextSize(17);
            name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            card.addView(name, params());

            TextView coords = new TextView(this);
            coords.setText(String.format(Locale.US, "%.6f, %.6f", item.lat, item.lon));
            coords.setTextSize(13);
            coords.setPadding(0, dp(4), 0, dp(8));
            card.addView(coords, params());

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            card.addView(row, params());

            Button send = new Button(this);
            send.setText("Send");
            send.setOnClickListener(v -> sendToFlow(item));
            row.addView(send, weightParams());

            Button fav = new Button(this);
            fav.setText(item.favorite ? "Unfavorite" : "Favorite");
            fav.setOnClickListener(v -> {
                history.get(index).favorite = !history.get(index).favorite;
                saveHistory();
                renderHistory();
            });
            row.addView(fav, weightParams());

            Button rename = new Button(this);
            rename.setText("Rename");
            rename.setOnClickListener(v -> renameLocation(index));
            row.addView(rename, weightParams());

            Button share = new Button(this);
            share.setText("Share");
            share.setOnClickListener(v -> shareLocation(item));
            card.addView(share, params());

            Button open = new Button(this);
            open.setText("Open map");
            open.setOnClickListener(v -> openMap(item));
            card.addView(open, params());
        }
    }

    private void handleIncoming(Intent intent) {
        if (intent == null) return;

        String text = null;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (shared != null) text = shared.toString();
        }
        if ((text == null || text.trim().isEmpty()) && intent.getData() != null) {
            text = intent.getData().toString();
        }
        if ((text == null || text.trim().isEmpty())) {
            CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (shared != null) text = shared.toString();
        }
        if ((text == null || text.trim().isEmpty()) && intent.getParcelableExtra(Intent.EXTRA_STREAM) != null) {
            Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) text = stream.toString();
        }
        if (text == null || text.trim().isEmpty()) return;

        resolveIncoming(text.trim());
    }

    private void resolveIncoming(String raw) {
        LocationItem item = parseLocation(raw);
        if (item != null) {
            saveAndForward(item, raw);
            return;
        }

        String url = extractHttpUrl(raw);
        if (url == null) {
            Toast.makeText(this, "Couldn't find coordinates in this location link.", Toast.LENGTH_LONG).show();
            return;
        }

        Toast.makeText(this, "Resolving map link…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String expanded = expandMapUrl(url);
            LocationItem resolved = parseLocation(expanded);
            runOnUiThread(() -> {
                if (resolved == null) {
                    Toast.makeText(this, "The map link did not expose coordinates.", Toast.LENGTH_LONG).show();
                } else {
                    saveAndForward(resolved, raw);
                }
            });
        }).start();
    }

    private void saveAndForward(LocationItem item, String originalText) {
        item.text = originalText == null ? "" : originalText.trim();

        LocationItem existing = findDuplicate(item);
        if (existing != null) {
            // Keep one history entry per physical location. Refresh its source text
            // and recency instead of inserting another copy.
            if (!item.text.isEmpty()) existing.text = item.text;
            existing.time = System.currentTimeMillis();
            history.remove(existing);
            history.add(0, existing);
            item = existing;
            Toast.makeText(this, "This location is already saved; updated the existing entry.", Toast.LENGTH_SHORT).show();
        } else {
            item.label = "Location " + (history.size() + 1);
            item.time = System.currentTimeMillis();
            history.add(0, item);
        }

        saveHistory();
        renderHistory();

        String flow = prefs().getString(KEY_FLOW, "");
        if (flow == null || flow.trim().isEmpty()) {
            Toast.makeText(this, "Location saved. Set your Automate Flow URI to forward it automatically.", Toast.LENGTH_LONG).show();
        } else {
            sendToFlow(item);
        }
    }

    // Treat coordinates within 8 metres as the same saved location. This also
    // absorbs tiny coordinate changes introduced by different map share formats.
    private LocationItem findDuplicate(LocationItem candidate) {
        for (LocationItem saved : history) {
            if (distanceMeters(candidate.lat, candidate.lon, saved.lat, saved.lon) <= 8.0) {
                return saved;
            }
        }
        return null;
    }

    private double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        double earthRadius = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return earthRadius * 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
    }

    private String extractHttpUrl(String text) {
        Matcher m = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE).matcher(text);
        if (!m.find()) return null;
        return m.group().replaceAll("[),.;]+$", "");
    }

    private String expandMapUrl(String link) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(link).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36");
            connection.connect();
            String finalUrl = connection.getURL().toString();
            InputStream in = connection.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int total = 0, count;
            while ((count = in.read(buffer)) != -1 && total < 512 * 1024) {
                int take = Math.min(count, 512 * 1024 - total);
                out.write(buffer, 0, take);
                total += take;
            }
            in.close();
            return finalUrl + "\n" + out.toString("UTF-8");
        } catch (Exception ignored) {
            return link;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private LocationItem parseLocation(String raw) {
        String s = raw.trim();
        try {
            s = URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8.name());
        } catch (Exception ignored) { }

        Pattern[] patterns = new Pattern[] {
            Pattern.compile("(?i)[?&](?:q|query|ll|center)=([-+]?\\d+(?:\\.\\d+)?),\\s*([-+]?\\d+(?:\\.\\d+)?)"),
            Pattern.compile("@([-+]?\\d+(?:\\.\\d+)?),\\s*([-+]?\\d+(?:\\.\\d+)?)"),
            Pattern.compile("(?i)geo:([-+]?\\d+(?:\\.\\d+)?),\\s*([-+]?\\d+(?:\\.\\d+)?)")
        };
        for (Pattern pattern : patterns) {
            Matcher m = pattern.matcher(s);
            if (!m.find()) continue;
            try {
                double lat = Double.parseDouble(m.group(1));
                double lon = Double.parseDouble(m.group(2));
                if (Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
                    LocationItem x = new LocationItem();
                    x.lat = lat;
                    x.lon = lon;
                    x.text = raw.trim();
                    x.time = System.currentTimeMillis();
                    return x;
                }
            } catch (Exception ignored) { }
        }
        return null;
    }

    private void sendToFlow(LocationItem item) {
        String flowUri = prefs().getString(KEY_FLOW, "");
        if (flowUri == null || flowUri.trim().isEmpty()) {
            Toast.makeText(this, "Choose an Automate Flow URI first.", Toast.LENGTH_LONG).show();
            editFlow();
            return;
        }
        try {
            String sharedText = item.text == null ? "" : item.text.trim();
            String coordinates = String.format(Locale.US, "%.6f,%.6f", item.lat, item.lon);
            if (sharedText.isEmpty()) sharedText = coordinates;
            else if (!sharedText.contains(coordinates)) sharedText = coordinates + "\n" + sharedText;

            // Automate exposes START_FLOW intent extras through the Flow
            // beginning block's Payload output. Send typed top-level values and
            // a nested payload Bundle so flows can consume either shape.
            Bundle payload = new Bundle();
            payload.putString("sharedText", sharedText);
            payload.putDouble("latitude", item.lat);
            payload.putDouble("longitude", item.lon);
            payload.putString("label", item.label);
            payload.putBoolean("gps", true);

            Intent start = new Intent(AUTOMATE_ACTION);
            start.setClassName(AUTOMATE_PACKAGE, AUTOMATE_PACKAGE + ".StartServiceReceiver");
            start.setData(Uri.parse(flowUri.trim()));
            start.putExtras(payload);
            start.putExtra("payload", payload);
            start.putExtra(Intent.EXTRA_TEXT, sharedText);
            start.putExtra("lat", item.lat);
            start.putExtra("lon", item.lon);
            sendBroadcast(start);
            Toast.makeText(this, "Location payload sent to Automate.", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't start the selected Automate flow: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // Mirrors the previous bridge: send the original location text through
    // Android's share sheet so Automate can receive it with Content shared.
    private void shareLocation(LocationItem item) {
        String sharedText = item.text == null ? "" : item.text.trim();
        String coordinates = String.format(Locale.US, "%.6f,%.6f", item.lat, item.lon);
        if (sharedText.isEmpty()) sharedText = coordinates;
        else if (!sharedText.contains(coordinates)) sharedText = sharedText + "\n" + coordinates;

        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, sharedText);
        send.putExtra(Intent.EXTRA_SUBJECT, item.label == null ? "Location" : item.label);
        Intent chooser = Intent.createChooser(send, "Choose Automate or another app");
        // A L can receive shared text too; exclude itself so Share cannot loop
        // back into this activity and re-process the same location.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                    new ComponentName[] { new ComponentName(this, MainActivity.class) });
        }
        startActivity(chooser);
    }

    private void openMap(LocationItem item) {
        Uri uri = Uri.parse(String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)",
                item.lat, item.lon, item.lat, item.lon, Uri.encode(item.label)));
        Intent map = new Intent(Intent.ACTION_VIEW, uri);

        // A L also registers for geo: so it can receive incoming shares. Never
        // allow Open map to resolve back to this same activity.
        android.content.pm.ResolveInfo externalHandler = null;
        for (android.content.pm.ResolveInfo candidate :
                getPackageManager().queryIntentActivities(map, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)) {
            if (candidate.activityInfo != null
                    && !getPackageName().equals(candidate.activityInfo.packageName)) {
                externalHandler = candidate;
                break;
            }
        }

        if (externalHandler == null) {
            Toast.makeText(this, "No other map app is installed to open this location.", Toast.LENGTH_LONG).show();
            return;
        }

        map.setClassName(externalHandler.activityInfo.packageName, externalHandler.activityInfo.name);
        try {
            startActivity(map);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "The selected map app could not open this location.", Toast.LENGTH_LONG).show();
        }
    }

    private void editFlow() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("content://com.llamalab.automate.provider/flows/…/statements/…");
        input.setText(prefs().getString(KEY_FLOW, ""));
        new AlertDialog.Builder(this)
            .setTitle("Automate Flow URI")
            .setMessage("In Automate, open the Flow beginning block and copy its Flow URI. Paste it here.")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", (d, w) -> {
                String value = input.getText().toString().trim();
                if (!value.startsWith("content://com.llamalab.automate.provider/flows/") || !value.contains("/statements/")) {
                    Toast.makeText(this, "That doesn't look like an Automate Flow URI.", Toast.LENGTH_LONG).show();
                    return;
                }
                prefs().edit().putString(KEY_FLOW, value).apply();
                buildUi();
            }).show();
    }

    private void renameLocation(int index) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(history.get(index).label);
        new AlertDialog.Builder(this)
            .setTitle("Rename location")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", (d, w) -> {
                String label = input.getText().toString().trim();
                if (!label.isEmpty()) {
                    history.get(index).label = label;
                    saveHistory();
                    renderHistory();
                }
            }).show();
    }

    private void loadHistory() {
        loadFolders();
        selectedFolder = prefs().getString(KEY_SELECTED_FOLDER, ALL_LOCATIONS);
        if (!ALL_LOCATIONS.equals(selectedFolder) && !folders.contains(selectedFolder)) {
            selectedFolder = ALL_LOCATIONS;
        }
        try {
            JSONArray a = new JSONArray(prefs().getString(KEY_HISTORY, "[]"));
            boolean changed = false;
            for (int i = 0; i < a.length(); i++) {
                LocationItem loaded = LocationItem.fromJson(a.getJSONObject(i));
                if (!folders.contains(safeFolder(loaded))) {
                    folders.add(safeFolder(loaded));
                    changed = true;
                }
                LocationItem existing = findDuplicate(loaded);
                if (existing == null) {
                    history.add(loaded);
                } else {
                    // Preserve existing labels/folders and any pin set on either duplicate.
                    existing.favorite = existing.favorite || loaded.favorite;
                    if ("Unfiled".equals(safeFolder(existing)) && !"Unfiled".equals(safeFolder(loaded))) {
                        existing.folder = loaded.folder;
                    }
                    changed = true;
                }
            }
            sortPinnedFirst();
            if (changed) saveFolders();
            saveHistory();
        } catch (Exception ignored) {
            history.clear();
        }
    }

    private void loadFolders() {
        folders.clear();
        try {
            JSONArray saved = new JSONArray(prefs().getString(KEY_FOLDERS, "[]"));
            for (int i = 0; i < saved.length(); i++) {
                String name = saved.optString(i, "").trim();
                if (!name.isEmpty() && !folders.contains(name)) folders.add(name);
            }
        } catch (Exception ignored) { }
        if (!folders.contains("Unfiled")) folders.add(0, "Unfiled");
    }

    private void saveFolders() {
        try {
            JSONArray saved = new JSONArray();
            for (String folder : folders) saved.put(folder);
            prefs().edit().putString(KEY_FOLDERS, saved.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void saveHistory() {
        try {
            JSONArray a = new JSONArray();
            for (LocationItem x : history) a.put(x.toJson());
            prefs().edit().putString(KEY_HISTORY, a.toString()).apply();
        } catch (Exception ignored) { }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private LinearLayout.LayoutParams params() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams weightParams() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }
}