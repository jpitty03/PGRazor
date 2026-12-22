package dev.pgrazor;

import android.os.Handler;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Plays the game's part in the preview app, for end-to-end tests: a small Pokémon storage from
 * files/preview-storage.json that answers the same commands as the native side. Without that file it does
 * nothing, and the real game never starts it.
 * The file: {"pokemon":[export rows],"tags":[{"id","name"}],"ranks":{id:[great,ultra]},"refuse":"name the game refuses","slow":ms}
 */
final class PreviewGame implements Runnable {
    private static final String FILE = "preview-storage.json";
    private final Handler handler;
    private final File file;
    private JSONObject storage;
    private String lastExport = "", lastRename = "";

    private PreviewGame(Handler handler, File file) { this.handler = handler; this.file = file; }

    static void start(android.content.Context context, Handler handler) {
        File task = new File(context.getFilesDir(), "preview-task.json");
        if (task.exists()) TaskWatch.minMs = 4000;  // shorter tests
        File jobs = new File(context.getFilesDir(), "preview-plan.json");
        if (jobs.exists()) DayPlanner.preview = plan(jobs);
        if (task.exists()) handler.post(new Runnable() { public void run() { task(task); handler.postDelayed(this, 200); } });
        File progress = new File(context.getFilesDir(), "preview-progress.json");
        if (progress.exists()) handler.post(new Runnable() {
            private String last = "";
            public void run() {
                String ask = TrainerProgress.config();
                if (!ask.isEmpty() && !ask.equals(last)) { last = ask; progress(progress, ask.split("\\|")[1]); }
                handler.postDelayed(this, 50);
            }
        });
        File file = new File(context.getFilesDir(), FILE);
        if (!file.exists()) return;
        PreviewGame game = new PreviewGame(handler, file);
        try { game.storage = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8)); }
        catch (IOException | JSONException e) { throw new IllegalStateException(FILE + " is not valid", e); }
        handler.post(game);
    }

    public void run() {
        try {
            String export = PokemonDumpSettings.config(), rename = RenamePokemon.renameConfig();
            if (!export.isEmpty() && !export.equals(lastExport)) { lastExport = export; export(export.split("\\|")[1]); }
            if (!rename.isEmpty() && !rename.equals(lastRename)) { lastRename = rename; handler.postDelayed(() -> rename(rename.split("\\|", -1)), storage.optLong("slow", 50)); }
        } catch (JSONException e) { throw new IllegalStateException(e); }
        handler.postDelayed(this, 50);
    }

    /** Answers the Medal planner and the Pokédex Hunter with files/preview-progress.json: {"stats":{…},"medals":[…],"dex":"hex"} or {"error":"why"}. */
    private static void progress(File file, String token) {
        try { TrainerProgress.publish(new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8)).put("token", Long.parseLong(token)).toString()); }
        catch (IOException | JSONException e) { throw new IllegalStateException(file.getName() + " is not valid", e); }
    }

    private static volatile String result = "";
    static String result() { return result; }
    /** Plays running tasks from files/preview-task.json: {"running":{name:status},"result":"last word","stats":{"xp":…}}. */
    private static void task(File file) {
        try {
            JSONObject o = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8)), running = o.getJSONObject("running");
            java.util.List<RunningTasks.Task> tasks = new java.util.ArrayList<>();
            for (java.util.Iterator<String> it = running.keys(); it.hasNext(); ) {
                String name = it.next();
                tasks.add(new RunningTasks.Task(name, RunningTasks.icon(name), Hue.AUTO, running.getString(name), () -> {}));
            }
            result = o.optString("result"); RunningTasks.preview = tasks;
            if (o.has("stats")) SessionStats.publish(o.getJSONObject("stats").toString());
        } catch (IOException | JSONException half) { /* adb is still writing the file */ }
    }

    /** Plays the daily plan's tasks from files/preview-plan.json: {task name:{"seconds":n,"result":"last word","refuse":"why","nothing":"why"}}. */
    private static DayPlan.Game plan(File file) {
        DayPlan.Run.startMs = 4000; DayPlan.Run.graceMs = 500; DayPlan.Run.pauseMs = 500;
        final JSONObject jobs;
        try { jobs = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8)); }
        catch (IOException | JSONException e) { throw new IllegalStateException(file.getName() + " is not valid", e); }
        return new DayPlan.Game() {
            private DayPlan.Step now; private long until;
            private JSONObject job(DayPlan.Step s) { JSONObject o = jobs.optJSONObject(s.job.label); return o == null ? new JSONObject() : o; }
            public String start(DayPlan.Step s) {
                JSONObject o = job(s);
                if (o.has("refuse")) throw new IllegalStateException(o.optString("refuse"));
                if (o.has("nothing")) return o.optString("nothing");
                now = s; until = android.os.SystemClock.elapsedRealtime() + 1000L * o.optInt("seconds", 3); return null;
            }
            public boolean running(DayPlan.Step s) { return now == s && android.os.SystemClock.elapsedRealtime() < until; }
            public void stop(DayPlan.Step s) { until = 0; }
            public String result(DayPlan.Step s) { return job(s).optString("result"); }
        };
    }

    private void export(String token) throws JSONException {
        JSONObject out = new JSONObject().put("token", Long.parseLong(token)).put("phase", "done").put("index", 0).put("count", 1).put("named", true)
            .put("pokemon", storage.getJSONArray("pokemon"));
        if (storage.has("tags")) out.put("tags", storage.getJSONArray("tags")); else out.put("tagsError", "tag cache not ready");
        PokemonDumpSettings.publish(out.toString());
    }

    private void rename(String[] c) {
        try {
            JSONObject out = new JSONObject().put("token", Long.parseLong(c[1])).put("number", Integer.parseInt(c[2]));
            if ("R".equals(c[0])) {
                JSONObject all = storage.optJSONObject("ranks"), ranks = new JSONObject();
                for (String id : c[3].split(",")) ranks.put(id, all != null && all.has(id) ? all.getJSONArray(id) : new JSONArray("[0,0]"));
                RenamePokemon.publish(out.put("result", "ranks").put("ranks", ranks).toString());
                return;
            }
            if ("T".equals(c[0])) { tag(c, out); return; }
            JSONObject pokemon = null; JSONArray rows = storage.getJSONArray("pokemon");
            for (int i = 0; i < rows.length(); i++) if (c[3].equals(rows.getJSONObject(i).optString("id"))) pokemon = rows.getJSONObject(i);
            String from = text(c[4]), to = text(c[5]), result = "done", message = "";
            if (pokemon == null) { result = "skipped"; message = "No longer in storage"; }
            else if (!from.equals(pokemon.optString("nickname"))) { result = "skipped"; message = "The name changed since the preview"; }
            else if (to.equals(storage.optString("refuse", null))) { result = "error"; message = "The game refused the name (ErrorInvalidNickname)"; }
            else { pokemon.put("nickname", to); save(); }
            RenamePokemon.publish(out.put("result", result).put("message", message).toString());
        } catch (JSONException | IOException e) { throw new IllegalStateException(e); }
    }
    /** Same answers as the native side: the tag is made when it is missing, and "changed" counts the Pokémon that changed. */
    private void tag(String[] c, JSONObject out) throws JSONException, IOException {
        String name = text(c[4]), id = null; JSONArray tags = storage.optJSONArray("tags"), rows = storage.getJSONArray("pokemon");
        if (storage.has("refuseTag")) { RenamePokemon.publish(out.put("result", "error").put("message", storage.getString("refuseTag")).toString()); return; }
        if (tags == null) storage.put("tags", tags = new JSONArray());
        for (int i = 0; i < tags.length(); i++) if (name.equals(tags.getJSONObject(i).getString("name"))) id = tags.getJSONObject(i).getString("id");
        if (id == null) { id = "900"; tags.put(new JSONObject().put("id", id).put("name", name)); }
        java.util.List<String> wanted = java.util.Arrays.asList(c[3].split(",")); int changed = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject p = rows.getJSONObject(i);
            if (!wanted.contains(p.optString("id"))) continue;
            JSONArray old = p.getJSONArray("tags"), now = new JSONArray(); boolean had = false;
            for (int k = 0; k < old.length(); k++) if (id.equals(old.getString(k))) had = true; else now.put(old.getString(k));
            if (had == "1".equals(c[5])) continue;
            if (!had) now.put(id);
            p.put("tags", now); changed++;
        }
        save();
        RenamePokemon.publish(out.put("result", "done").put("changed", changed).toString());
    }
    private void save() throws IOException {
        AtomicFile atomic = new AtomicFile(file); FileOutputStream out = atomic.startWrite();
        out.write(storage.toString().getBytes(StandardCharsets.UTF_8)); atomic.finishWrite(out);
    }
    private static String text(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return new String(out, StandardCharsets.UTF_8);
    }
}
