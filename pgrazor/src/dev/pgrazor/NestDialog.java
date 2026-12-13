package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.pgrazor.NestCatalog.Report;

/** An offline directory. Opening it directly never acquires the Nearby reader or feed leases. */
final class NestDialog extends BaseAdapter {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(task -> {
        Thread t = new Thread(task, "pgrazor-nest-lists"); t.setDaemon(true); return t;
    });
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'UTC'", Locale.US)
        .withZone(ZoneOffset.UTC);
    private final Activity activity;
    private final Context ui, app;
    private final NearbyFeeds feeds;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<AlertDialog> children = new ArrayList<>();
    private final List<Report> rows = new ArrayList<>();
    private final AlertDialog dialog;
    private final TextView status, empty;
    private final Button dust, sources, imports;
    private final EditText search;
    private final ListView list;
    private NestStore store;
    private boolean bonus, picking, busy;
    private int scope;

    static void show(Activity activity) {
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) new NestDialog(activity).dialog.show();
    }

    private NestDialog(Activity activity) {
        this.activity = activity; ui = MapTheme.wrap(activity); app = activity.getApplicationContext();
        feeds = NearbyFeeds.get(activity); feeds.reloadTargets();
        LinearLayout root = column();
        root.setPadding(dp(14), dp(6), dp(14), 0);
        dialog = new AlertDialog.Builder(ui).setView(root).create();
        LinearLayout bar = line();
        bar.addView(SettingsUi.title(ui, "Nests"), flex());
        imports = button(bar, "Import", v -> chooseImport());
        imports.setLayoutParams(new LinearLayout.LayoutParams(dp(78), -2));
        button(bar, "Back", v -> dialog.dismiss()).setLayoutParams(new LinearLayout.LayoutParams(dp(64), -2));
        root.addView(bar);

        search = new EditText(ui);
        search.setHint("Pokémon, place, source or #dex"); search.setSingleLine(true); search.setTextSize(15);
        search.setBackground(SettingsUi.fieldBackground(ui)); search.setPadding(dp(12), 0, dp(10), 0);
        search.setContentDescription("Search nest reports");
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        root.addView(search, -1, dp(48));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(Editable e) { changed(); }
        });

        LinearLayout filters = line();
        filters.setPadding(0,dp(6),0,0);
        sources = button(filters, "All sources", v -> { scope = (scope + 1) % 3; changed(); });
        dust = button(filters, "Stardust", v -> { bonus = !bonus; changed(); });
        root.addView(filters);
        status = SettingsUi.caption(ui, "Opening reports…");
        status.setPadding(dp(4),dp(6),dp(4),dp(8));
        root.addView(status);
        root.addView(SettingsUi.divider(ui),-1,dp(1));

        list = new ListView(ui);
        list.setAdapter(this); list.setDividerHeight(0);
        list.setOnItemClickListener((parent,view,i,id) -> details(((Holder)view.getTag()).report));
        empty = SettingsUi.text(ui, "", 14, MapTheme.muted());
        empty.setGravity(Gravity.CENTER); empty.setPadding(dp(8),0,dp(8),0);
        list.setEmptyView(empty);
        root.addView(list, new LinearLayout.LayoutParams(-1,0,1));
        root.addView(empty, new LinearLayout.LayoutParams(-1,0,1));
        root.setFocusableInTouchMode(true); root.requestFocus();
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        DialogLifecycle.bind(activity, dialog, () -> {
            main.removeCallbacksAndMessages(null);
            for (AlertDialog child : new ArrayList<>(children)) child.dismiss();
            children.clear();
        }, () -> picking, () -> {}, () -> {});
        dialog.setOnShowListener(d -> {
            MapTheme.fullScreen(dialog); MapTheme.style(root); empty.setTextColor(MapTheme.muted());
            load(null); tick();
        });
    }

    private void tick() {
        if (!dialog.isShowing()) return;
        refresh();
        main.postDelayed(this::tick, 15000);
    }

    private void changed() { refresh(); list.setSelection(0); }

    private void refresh() {
        if (store == null) return;
        long now = System.currentTimeMillis();
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        sources.setText(scope == 0 ? "All sources" : scope == 1 ? "Release only" : "Imported only");
        sources.setContentDescription(sources.getText() + ". Tap to switch source.");
        mark(sources, scope != 0); mark(dust, bonus);
        rows.clear();
        int bundled = 0, personal = 0;
        for (Report r : NestCatalog.visible(store.release, store.personal, now)) {
            if (r.bundled) bundled++; else personal++;
            if ((scope == 1 && !r.bundled) || (scope == 2 && r.bundled) || !feeds.matches(r.dex)
                || bonus && CatchDust.bonus(r.dex) == 0) continue;
            if (!query.isEmpty() && !(query.equals("#" + r.dex) || query.equals(Integer.toString(r.dex))
                || r.place.toLowerCase(Locale.ROOT).contains(query) || r.source.toLowerCase(Locale.ROOT).contains(query)
                || feeds.speciesName(r.dex).toLowerCase(Locale.ROOT).contains(query))) continue;
            rows.add(r);
        }
        double lat = Control.engine.latitude, lon = Control.engine.longitude;
        Collections.sort(rows,(a,b) -> Double.compare(NearbyData.distanceMeters(lat,lon,a.lat,a.lon),
            NearbyData.distanceMeters(lat,lon,b.lat,b.lon)));
        if (!busy) {
            status.setTextColor(store.notice.isEmpty() ? MapTheme.muted() : SettingsUi.warn());
            status.setText(!store.notice.isEmpty() ? store.notice : rows.size() + " shown  ·  " + bundled + " release  ·  "
                + personal + " imported" + (feeds.focused() ? "  ·  Targets on" : ""));
        }
        empty.setText(bundled + personal == 0 ? "No current nest reports.\nImport a shared list or check the next release."
            : feeds.focused() ? "No matching reports. Check Targets in Nearby." : "No matching reports. Try another search or filter.");
        notifyDataSetChanged();
    }

    private void details(Report r) {
        if (!r.active(System.currentTimeMillis())) { changed(); return; }
        String extra = CatchDust.label(r.dex);
        String text = feeds.speciesName(r.dex) + "  ·  #" + r.dex + (extra.isEmpty() ? "" : "  ·  " + extra)
            + "\n\n" + (r.bundled ? "Release" : "Personal import") + "  ·  " + r.source
            + "\nReported " + date(r.reported) + "\nExpires " + date(r.expires)
            + "\n\n" + r.lat + ", " + r.lon + "\nThe species can change during an event or migration.";
        present(new AlertDialog.Builder(ui).setTitle(r.place).setMessage(text)
            .setNegativeButton("Back",null).setPositiveButton("Show on map",(d,w) -> {
                if (!r.active(System.currentTimeMillis())) { note("This report has expired."); changed(); return; }
                try { NearbyDetails.track(children, WorldMapDialog.showGuide(activity,r,null)); }
                catch (RuntimeException unavailable) { note("Couldn’t open the map."); }
            }).create());
    }

    private void chooseImport() {
        AlertDialog.Builder choice = new AlertDialog.Builder(ui).setTitle("Import nest reports")
            .setMessage("Use a shared CSV with Pokédex numbers, coordinates, report and expiry times, place names and sources. Imports stay in this profile.")
            .setPositiveButton("Choose file",(d,w) -> pick())
            .setNegativeButton("Paste list",(d,w) -> paste());
        if (store.damaged || !store.personal.isEmpty()) choice.setNeutralButton("Clear imports",(d,w) ->
            present(new AlertDialog.Builder(ui).setTitle("Clear personal imports?")
                .setMessage("Release reports will stay available.")
                .setNegativeButton("Cancel",null).setPositiveButton("Clear",(x,y) -> load(NestStore::clear)).create()));
        present(choice.create());
    }

    private void pick() {
        picking = true;
        GpxDocuments.open(activity, new GpxDocuments.Callback() {
            public void onCancelled() { picking = false; }
            public void onPicked(Uri uri) {
                if (!picking) return;
                picking = false;
                if (!dialog.isShowing()) return;
                if (!"content".equals(uri.getScheme())) { note("Choose a document from Files."); return; }
                review(() -> {
                    try (InputStream in = app.getContentResolver().openInputStream(uri)) { return NestCatalog.read(in,false); }
                });
            }
        });
    }

    private void paste() {
        LinearLayout body = column(); body.setPadding(dp(18),dp(4),dp(18),0);
        body.addView(SettingsUi.caption(ui, NestCatalog.HEADER + "\nUse one report per line. UTC format YYYY-MM-DDTHH:mmZ."));
        EditText input = new EditText(ui);
        input.setHint("Paste shared CSV"); input.setTextSize(14); input.setMinLines(3); input.setMaxLines(7);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(NestCatalog.MAX_BYTES + 1)});
        body.addView(input);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        present(new AlertDialog.Builder(ui).setTitle("Paste nest reports").setView(scroll)
            .setNegativeButton("Cancel",null).setPositiveButton("Review",(d,w) -> {
                String text = input.getText().toString();
                review(() -> NestCatalog.parse(text,false));
            }).create());
    }

    private interface Reader { List<Report> read() throws IOException; }
    private interface Change { void apply(NestStore current) throws IOException; }

    private void review(Reader reader) {
        NestStore current = store;
        start("Checking reports…");
        IO.execute(() -> {
            try {
                NestCatalog.Import pending = current.preview(reader.read(), System.currentTimeMillis());
                main.post(() -> {
                    if (!finish()) return;
                    StringBuilder info = new StringBuilder().append(pending.changes.size() - pending.updates)
                        .append(" new  ·  ").append(pending.updates).append(" updated\n")
                        .append(pending.inactive).append(" outside dates  ·  ").append(pending.duplicates).append(" already listed");
                    int count = 0;
                    for (Report r : pending.changes) {
                        if (++count > 5) { info.append("\n\nAnd ").append(pending.changes.size() - 5).append(" more"); break; }
                        info.append("\n\n").append(feeds.speciesName(r.dex)).append(" · ").append(r.place)
                            .append("\n").append(r.source).append(" · expires ").append(date(r.expires));
                    }
                    AlertDialog.Builder confirm = new AlertDialog.Builder(ui).setTitle("Review reports")
                        .setMessage(info.toString()).setNegativeButton("Back",null);
                    if (!pending.changes.isEmpty()) confirm.setPositiveButton("Save",(d,w) ->
                        load(latest -> latest.save(pending,System.currentTimeMillis())));
                    present(confirm.create());
                });
            } catch (IOException | RuntimeException bad) { failure(bad); }
        });
    }

    private void load(Change change) {
        start(change == null ? "Opening reports…" : "Saving…");
        IO.execute(() -> {
            try {
                if (change != null) change.apply(store);
                NestStore next = new NestStore(app);
                main.post(() -> {
                    if (!dialog.isShowing()) return;
                    store = next;
                    if (change != null) { scope = 0; bonus = false; search.setText(""); }
                    finish();
                });
            } catch (IOException | RuntimeException bad) { failure(bad); }
        });
    }

    private void start(String message) {
        busy = true; imports.setEnabled(false); status.setText(message);
    }

    private boolean finish() {
        if (!dialog.isShowing()) return false;
        busy = false; imports.setEnabled(store != null); changed(); return true;
    }

    private void failure(Exception bad) {
        main.post(() -> {
            if (!finish()) return;
            String reason = bad instanceof IOException && bad.getMessage() != null ? bad.getMessage() : "Couldn’t read or save this list.";
            present(new AlertDialog.Builder(ui).setTitle("Nest list unchanged").setMessage(reason).setPositiveButton("OK",null).create());
        });
    }

    private void present(AlertDialog d) {
        children.add(d); d.setOnDismissListener(x -> children.remove(d));
        d.setOnShowListener(x -> MapTheme.styleButtons(d)); d.show();
    }

    public int getCount() { return rows.size(); }
    public Report getItem(int position) { return rows.get(position); }
    public long getItemId(int position) { return position; }
    public View getView(int i, View recycled, ViewGroup parent) {
        Holder h = recycled == null ? new Holder() : (Holder) recycled.getTag();
        Report r = getItem(i); h.report = r;
        Bitmap icon = feeds.sprite(r.dex);
        h.sprite.setImageBitmap(icon);
        h.title.setText(feeds.speciesName(r.dex) + "  ·  " + (r.bundled ? "Release" : "Imported"));
        h.place.setText(r.place);
        double meters = NearbyData.distanceMeters(Control.engine.latitude,Control.engine.longitude,r.lat,r.lon);
        h.detail.setText((Double.isFinite(meters) ? NearbyFeeds.distance(meters) + "  ·  " : "") + r.source);
        h.dates.setText("Expires " + date(r.expires));
        h.extra.setVisibility(CatchDust.bonus(r.dex) > 0 ? View.VISIBLE : View.GONE);
        h.extra.setText(CatchDust.label(r.dex));
        return h.row;
    }

    private final class Holder {
        Report report;
        final LinearLayout row = line();
        final ImageView sprite = new ImageView(ui);
        final TextView title = SettingsUi.text(ui,"",15,MapTheme.ink());
        final TextView place = SettingsUi.text(ui,"",14,MapTheme.ink());
        final TextView detail = SettingsUi.caption(ui,""), dates = SettingsUi.caption(ui,"");
        final TextView extra = SettingsUi.text(ui,"",13,MapTheme.accent());
        Holder() {
            row.setTag(this); row.setPadding(dp(2),dp(10),dp(2),dp(10));
            row.addView(sprite,dp(46),dp(46));
            LinearLayout body = column(); body.setPadding(dp(10),0,0,0); title.setTypeface(SettingsUi.medium());
            body.addView(title); body.addView(place); body.addView(detail); body.addView(dates); body.addView(extra);
            row.addView(body,flex());
        }
    }

    private static String date(long value) { return DATE.format(Instant.ofEpochMilli(value)); }
    private void note(String message) { Toast.makeText(activity,message,Toast.LENGTH_SHORT).show(); }
    private int dp(float value) { return MapTheme.dp(ui, value); }
    private LinearLayout.LayoutParams flex() { return new LinearLayout.LayoutParams(0,-2,1); }
    private LinearLayout line() { LinearLayout r = new LinearLayout(ui); r.setGravity(Gravity.CENTER_VERTICAL); return r; }
    private LinearLayout column() { LinearLayout c = new LinearLayout(ui); c.setOrientation(LinearLayout.VERTICAL); return c; }
    private Button button(LinearLayout row, String text, View.OnClickListener click) {
        Button b = new Button(ui); b.setText(text); b.setTextSize(13); b.setAllCaps(false);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinimumHeight(dp(48)); b.setPadding(dp(3),0,dp(3),0);
        b.setOnClickListener(click); row.addView(b,flex()); return b;
    }
    private void mark(Button b, boolean on) {
        b.setSelected(on); b.setTextColor(on ? MapTheme.accent() : MapTheme.muted());
        b.setBackground(on ? SettingsUi.accentPill(ui) : MapTheme.buttonBackground(ui));
    }
}
