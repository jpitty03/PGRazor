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
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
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

import dev.pgrazor.NestCatalog.Edition;
import dev.pgrazor.NestCatalog.Report;

/** Offline-first directory. Opening it directly never acquires the Nearby reader or feed leases. */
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
    private List<Report> ordered;
    private int generation;
    private NestStore store;
    private static final GpxPublisher<Edition> NESTS = new GpxPublisher<>("nests",Edition::update);
    private final GpxPublisher<Edition> library;
    private GpxPublisher.State<Edition> directory;
    private Runnable detach;
    private boolean bonus, picking, busy;
    private int scope;

    static void show(Activity activity) { show(activity,NESTS); }

    static void show(Activity activity, GpxPublisher<Edition> library) {
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) new NestDialog(activity,library).dialog.show();
    }

    private NestDialog(Activity activity, GpxPublisher<Edition> library) {
        this.library = library;
        this.activity = activity; ui = MapTheme.wrap(activity); app = activity.getApplicationContext();
        feeds = NearbyFeeds.get(activity); feeds.reloadTargets();
        LinearLayout root = column();
        root.setPadding(dp(14), dp(6), dp(14), 0);
        dialog = new AlertDialog.Builder(ui).setView(root).create();
        LinearLayout bar = line();
        bar.addView(SettingsUi.title(ui, "Nests"), flex());
        imports = button(bar, "GPX", v -> chooseImport());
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
            if (detach != null) detach.run();
            main.removeCallbacksAndMessages(null);
            for (AlertDialog child : new ArrayList<>(children)) child.dismiss();
            children.clear();
        }, () -> picking, () -> {}, () -> {});
        dialog.setOnShowListener(d -> {
            MapTheme.fullScreen(dialog); MapTheme.style(root); empty.setTextColor(MapTheme.muted());
            load(null);
            detach = library.watch(app,state -> {
                boolean changed = directory == null || directory.edition != state.edition;
                directory = state;
                if (changed) rebuild(); else refresh();
            });
            main.postDelayed(this::tick, 15000);
        });
    }

    private void tick() {
        if (!dialog.isShowing()) return;
        library.check(app);
        rebuild();
        main.postDelayed(this::tick, 15000);
    }

    private static final class Ranked {
        final Report report;
        final double meters;
        Ranked(Report report, double lat, double lon) {
            this.report = report;
            meters = NearbyData.distanceMeters(lat,lon,report.lat,report.lon);
        }
    }

    private List<Report> reports() {
        return directory.edition == null ? Collections.emptyList() : directory.edition.reports;
    }

    private void rebuild() {
        if (store == null || directory == null) return;
        int request = ++generation;
        List<Report> published = reports(), personal = store.personal;
        double lat = Control.engine.latitude, lon = Control.engine.longitude;
        IO.execute(() -> {
            List<Ranked> ranked = new ArrayList<>();
            for (Report r : NestCatalog.visible(published,personal,System.currentTimeMillis()))
                ranked.add(new Ranked(r,lat,lon));
            Collections.sort(ranked,(a,b) -> Double.compare(a.meters,b.meters));
            List<Report> result = new ArrayList<>(ranked.size());
            for (Ranked entry : ranked) result.add(entry.report);
            main.post(() -> {
                if (!dialog.isShowing() || generation != request) return;
                ordered = result;
                refresh();
            });
        });
    }

    private void changed() { refresh(); list.setSelection(0); }

    private void refresh() {
        if (ordered == null) return;
        imports.setEnabled(!busy);
        long now = System.currentTimeMillis();
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        sources.setText(scope == 0 ? "All sources" : scope == 1 ? "Published only" : "Imported only");
        sources.setContentDescription(sources.getText() + ". Tap to switch source.");
        mark(sources, scope != 0); mark(dust, bonus);
        rows.clear();
        int bundled = 0, personal = 0;
        for (Report r : ordered) {
            if (!r.active(now)) continue;
            if (r.bundled) bundled++; else personal++;
            if ((scope == 1 && !r.bundled) || (scope == 2 && r.bundled) || !feeds.matches(r.dex)
                || bonus && CatchDust.bonus(r.dex) == 0) continue;
            if (!query.isEmpty() && !(query.equals("#" + r.dex) || query.equals(Integer.toString(r.dex))
                || r.place.toLowerCase(Locale.ROOT).contains(query) || r.source.toLowerCase(Locale.ROOT).contains(query)
                || feeds.speciesName(r.dex).toLowerCase(Locale.ROOT).contains(query))) continue;
            rows.add(r);
        }
        if (!busy) {
            status.setTextColor(store.notice.isEmpty() ? MapTheme.muted() : SettingsUi.warn());
            status.setText(!store.notice.isEmpty() ? store.notice : rows.size() + " shown  ·  " + bundled + " published  ·  "
                + personal + " imported" + (feeds.focused() ? "  ·  Targets on" : "") + "\n"
                + NestCatalog.freshnessLabel(directory.edition == null ? 0 : directory.edition.published, directory.status));
        }
        empty.setText(bundled + personal == 0 ? "No current nest reports.\nNew reports appear here automatically."
            : feeds.focused() ? "No matching reports. Check Targets in Nearby." : "No matching reports. Try another search or filter.");
        notifyDataSetChanged();
    }

    private boolean current(Report report) {
        if (!dialog.isShowing()) return false;
        for (Report r : NestCatalog.visible(reports(),store.personal,System.currentTimeMillis()))
            if (r.same(report)) return true;
        note("This report is no longer current."); rebuild(); return false;
    }

    private void details(Report r) {
        if (!current(r)) return;
        String extra = CatchDust.label(r.dex);
        String text = feeds.speciesName(r.dex) + "  ·  #" + r.dex + (extra.isEmpty() ? "" : "  ·  " + extra)
            + "\n\n" + (r.bundled ? "Published" : "Personal import") + "  ·  " + r.source
            + "\nReported " + date(r.reported) + "\nExpires " + date(r.expires)
            + "\n\n" + r.lat + ", " + r.lon + "\nThe species can change during an event or migration.";
        present(new AlertDialog.Builder(ui).setTitle(r.place).setMessage(text)
            .setNegativeButton("Back",null).setPositiveButton("Show on map",(d,w) -> {
                if (!current(r)) return;
                try { NearbyDetails.track(children, WorldMapDialog.showGuide(activity,r,null)); }
                catch (RuntimeException unavailable) { note("Couldn’t open the map."); }
            }).create());
    }

    private void chooseImport() {
        AlertDialog.Builder choice = new AlertDialog.Builder(ui).setTitle("Open GPX")
            .setMessage("Shared nest reports update automatically. You can also save a nest GPX to this profile or open an ordinary GPX in the route builder.")
            .setPositiveButton("Choose GPX",(d,w) -> pick())
            .setNegativeButton("Back",null);
        if (store.damaged || !store.personal.isEmpty()) choice.setNeutralButton("Clear imports",(d,w) ->
            present(new AlertDialog.Builder(ui).setTitle("Clear personal imports?")
                .setMessage("Published reports will stay available.")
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
                review(uri);
            }
        });
    }

    private void routes(List<GpxRoute> routes) {
        if (!finish()) return;
        String[] names = new String[routes.size()];
        for (int i = 0; i < names.length; i++) {
            GpxRoute r = routes.get(i);
            names[i] = r.name + " · " + r.size() + (r.size() == 1 ? " stop" : " stops");
        }
        present(ChoiceList.attach(new AlertDialog.Builder(ui).setTitle("No nest details · Open as route?")
            .setNegativeButton("Back",null).create(),names,i -> {
                if (dialog.isShowing()) NearbyDetails.track(children,WorldMapDialog.showGpx(activity,routes.get(i)));
            }));
    }

    private interface Change { void apply(NestStore current) throws IOException; }

    private void review(Uri uri) {
        NestStore current = store;
        List<Report> published = reports();
        start("Checking reports…");
        IO.execute(() -> {
            try {
                byte[] data;
                try (InputStream in = app.getContentResolver().openInputStream(uri)) { data = NestCatalog.bytes(in); }
                List<Report> incoming;
                try { incoming = NestCatalog.read(new ByteArrayInputStream(data)); }
                catch (NestCatalog.LocationsOnly ordinary) {
                    List<GpxRoute> routes = GpxCodec.read(new ByteArrayInputStream(data),GpxRouteDialog.displayName(activity,uri));
                    if (routes.isEmpty()) throw new IOException("No GPX locations found.");
                    main.post(() -> routes(routes));
                    return;
                }
                NestCatalog.Import pending = current.preview(published,incoming,System.currentTimeMillis());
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
                    ordered = null; store = next;
                    if (change != null) { scope = 0; bonus = false; search.setText(""); }
                    finish(); rebuild();
                });
            } catch (IOException | RuntimeException bad) { failure(bad); }
        });
    }

    private void start(String message) {
        busy = true; imports.setEnabled(false); status.setText(message);
    }

    private boolean finish() {
        if (!dialog.isShowing()) return false;
        busy = false; changed(); return true;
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
        h.title.setText(feeds.speciesName(r.dex) + "  ·  " + (r.bundled ? "Published" : "Imported"));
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
