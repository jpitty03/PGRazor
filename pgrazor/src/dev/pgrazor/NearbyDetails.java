package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/**
 * Details for one Nearby item, with the only actions that move the player: Map, Walk here and Teleport.
 * Opened from the list and from the overlay; tapping an item never moves anything by itself.
 */
final class NearbyDetails {
    private NearbyDetails() {}

    /**
     * Shows the details. children collects the dialogs opened (for teardown); afterMove runs after a walk or
     * teleport starts (the list closes itself; the overlay does nothing).
     */
    static void show(Activity activity, NearbyItem item, List<AlertDialog> children, Runnable afterMove) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || item == null) return;
        NearbyFeeds feeds = NearbyFeeds.get(activity);
        Context ui = Theme.wrap(activity);
        final long session = Control.nearby.session();
        long now = System.currentTimeMillis();
        LinearLayout body = new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 18); body.setPadding(pad, Theme.dp(ui, 8), pad, 0);
        RocketStopView rocket = item.kind == NearbyItem.Kind.ROCKET ? new RocketStopView(ui) : null;
        if (rocket != null) {
            body.setPadding(0, 0, 0, 0);
            body.addView(rocket, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        } else {
            TextView text = new TextView(ui); text.setText(text(feeds, item, now)); text.setTextSize(14);
            body.addView(text);
        }
        LinearLayout actions = new LinearLayout(ui);
        actions.setOrientation(LinearLayout.HORIZONTAL); actions.setPadding(0, Theme.dp(ui, 14), 0, 0);
        Button map = button(ui, "Map"), walk = button(ui, rocket == null ? "Walk here" : "Walk"), teleport = button(ui, "Teleport");
        actions.addView(map, new LinearLayout.LayoutParams(0, Theme.dp(ui, 48), 1));
        actions.addView(walk, new LinearLayout.LayoutParams(0, Theme.dp(ui, 48), 1));
        actions.addView(teleport, new LinearLayout.LayoutParams(0, Theme.dp(ui, 48), 1));
        body.addView(actions);
        String title = rocket == null ? feeds.title(item, now) : "Team GO Rocket";
        AlertDialog detail = Theme.builder(ui).setTitle(title).setView(body).setNegativeButton("Close", null).create();
        track(children, detail);
        detail.setOnShowListener(d -> {
            if (rocket == null) Theme.style(body); else Theme.buttons(actions);
            Theme.chrome(detail);
            map.setOnClickListener(v -> {
                if (!current(activity, session, item, detail)) return;
                try {
                    AlertDialog m = WorldMapDialog.show(activity, item.lat, item.lon,
                        (lat, lon) -> { if (!Control.canEnable()) { toast(activity, "Location adapter is not ready."); return false; } Control.teleport(lat, lon); return true; },
                        (lat, lon) -> { if (!Control.canEnable()) { toast(activity, "Location adapter is not ready."); return false; } Control.walkTo(lat, lon); return true; });
                    if (m != null) track(children, m);
                } catch (RuntimeException e) { toast(activity, "Couldn't open the map."); return; }
                detail.dismiss();
            });
            walk.setOnClickListener(v -> move(activity, item, false, session, detail, afterMove));
            teleport.setOnClickListener(v -> {
                if (!current(activity, session, item, detail)) return;
                AlertDialog confirmation = TeleportDialog.confirm(activity, item.lat, item.lon, (lat, lon) -> { move(activity, item, true, session, detail, afterMove); return true; });
                if (confirmation != null) track(children, confirmation);
            });
        });
        detail.show();
        if (rocket != null) {
            new Runnable() {
                @Override public void run() {
                    long at = System.currentTimeMillis();
                    if (!detail.isShowing() || activity.isDestroyed()) return;
                    NearbyItem.Fort f = item.fort;
                    String opponent = f.rocket(at);
                    if (opponent == null) { detail.dismiss(); return; }
                    String distance = NearbyFeeds.distanceTo(item);
                    String place = (f.name.isEmpty() ? "" : f.name + " · ") + String.join(", ", f.sources)
                        + (item.inGame() ? "" : " (not loaded on your game's map)")
                        + (distance.isEmpty() ? "" : " · " + distance)
                        + String.format(Locale.US, "\n%.6f, %.6f", item.lat, item.lon);
                    rocket.update(f.rocketKey, opponent, f.incidentEnd, at, place);
                    rocket.postDelayed(this, 1000);
                }
            }.run();
        }
    }

    private static void track(List<AlertDialog> children, AlertDialog d) {
        if (children == null || d == null || children.contains(d)) return;
        children.add(d);
        d.setOnDismissListener(x -> children.remove(d));
    }

    /** An action is offered only while the item still stands: a loaded Pokémon from this session, nothing ended. */
    private static boolean current(Activity activity, long session, NearbyItem item, AlertDialog detail) {
        if (activity.isFinishing() || activity.isDestroyed()) return false;
        if (item.row != null && session != Control.nearby.session()) { toast(activity, "The list has changed. Pick it again."); if (detail != null) detail.dismiss(); return false; }
        long end = item.endsAt(System.currentTimeMillis());
        if (end > 0 && end <= System.currentTimeMillis()) { toast(activity, item.isPokemon() ? "That Pokémon has left the map." : "That has ended."); if (detail != null) detail.dismiss(); return false; }
        if (!NearbyData.validPosition(item.lat, item.lon)) { toast(activity, "No valid location."); return false; }
        return true;
    }

    /** The overlay's one-tap Walk or Teleport (chosen in Nearby): the same checks as the details' buttons, no window. */
    static void act(Activity activity, NearbyItem item, boolean teleport) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || item == null) return;
        if (!current(activity, Control.nearby.session(), item, null)) return;
        if (!Control.canEnable()) { toast(activity, "Location adapter is not ready."); return; }
        String name = NearbyFeeds.get(activity).title(item, System.currentTimeMillis()), where = NearbyFeeds.distanceTo(item);
        if (teleport) Control.teleport(item.lat, item.lon); else Control.walkTo(item.lat, item.lon);
        toast(activity, (teleport ? "Teleported to " : "Walking to ") + name + (where.isEmpty() ? "" : " (" + where + ")"));
    }

    private static void move(Activity activity, NearbyItem item, boolean teleport, long session, AlertDialog detail, Runnable afterMove) {
        if (!current(activity, session, item, detail)) return;
        if (!Control.canEnable()) { toast(activity, "Location adapter is not ready."); return; }
        if (teleport) Control.teleport(item.lat, item.lon); else Control.walkTo(item.lat, item.lon);
        toast(activity, teleport ? "Teleported." : "Walking there.");
        detail.dismiss();
        if (afterMove != null) afterMove.run();
    }

    static String text(NearbyFeeds feeds, NearbyItem item, long now) {
        StringBuilder sb = new StringBuilder();
        NearbyItem.Fort f = item.fort;
        if (item.row != null) {
            NearbyData.Row r = item.row;
            sb.append(r.cp == null ? "CP unknown" : "CP " + r.cp + " (" + label(r.cpSource, r) + ")").append('\n');
            if (r.ivs != null) sb.append("IVs ").append(r.ivs).append(" · ").append(Math.round(r.ivs.percent())).append("% (").append(label(r.ivSource, r)).append(")\n");
            else if (r.reportedPercent != null) sb.append("IVs unknown · ").append(Math.round(r.reportedPercent)).append("% reported by ").append(r.provider.providerName).append('\n');
            else sb.append("IVs unknown\n");
            if (r.level != null) sb.append("Level ").append(r.level).append(" (").append(label(r.levelSource, r)).append(")\n");
            sb.append(r.shiny == null ? "Shiny: unknown until you open it" : r.shiny ? "Shiny ✨" : "Not shiny").append('\n');
            if (r.base.costume != null && r.base.costume != 0) sb.append("Wearing a costume\n");
            sb.append("Loaded on your game's map\n");
            if (r.match == NearbyData.Match.UNIQUE_POSITION) sb.append("Feed values matched by position only; it may be a different spawn.\n");
            if (r.match == NearbyData.Match.CONFLICT) sb.append("More than one feed record could match, so none is shown.\n");
        } else if (item.feed != null) {
            NearbyData.Details d = item.feed.details;
            String by = String.join(", ", item.feedSources);
            sb.append(d == null || d.cp == null ? "CP unknown" : "CP " + d.cp).append('\n');
            if (d != null && d.ivs != null) sb.append("IVs ").append(d.ivs).append(" · ").append(Math.round(d.ivs.percent())).append("%\n");
            else if (d != null && d.reportedPercent != null) sb.append("IVs unknown · ").append(Math.round(d.reportedPercent)).append("% reported\n");
            else sb.append("IVs unknown\n");
            if (d != null && d.level != null) sb.append("Level ").append(d.level).append('\n');
            sb.append("Shiny: unknown\n");
            sb.append("Reported by ").append(by).append(" (other players' sightings, unverified). Not loaded on your game's map yet: walk closer to see it.\n");
        } else if (f != null) {
            switch (item.kind) {
                case RAID: {
                    String tier = f.tierLabel();
                    if (!tier.isEmpty()) sb.append(tier).append('\n');
                    if (f.egg(now)) sb.append("Egg · hatches in ").append(NearbyFeeds.countdown(f.raidStart - now)).append('\n');
                    else sb.append("Boss: ").append(f.raidBoss > 0 ? feeds.speciesName(f.raidBoss) : "unknown").append('\n');
                    sb.append("Ends in ").append(NearbyFeeds.countdown(f.raidEnd - now)).append('\n');
                    break;
                }
                case MAX_BATTLE:
                    if (f.battleLevel > 0) sb.append(f.battleLevel).append("★ Max Battle\n");
                    if (f.stationBoss > 0) sb.append("Boss: ").append(feeds.speciesName(f.stationBoss)).append('\n');
                    if (f.stationEnd > 0) sb.append("Ends in ").append(NearbyFeeds.countdown(f.stationEnd - now)).append('\n');
                    break;
                default: break;
            }
            if (f.type == NearbyItem.Fort.Type.GYM) {
                if (!f.name.isEmpty() && item.kind == NearbyItem.Kind.RAID) sb.append("Gym: ").append(f.name).append('\n');
                sb.append("Team: ").append(f.team.isEmpty() ? "unknown" : f.team).append('\n');
                if (f.slots >= 0 && f.slots <= 6) sb.append("Defenders: ").append(6 - f.slots).append("/6 (").append(f.slots).append(" open)\n");
            }
            sb.append("From ").append(String.join(", ", f.sources)).append(item.inGame() ? "" : " (not loaded on your game's map)").append('\n');
        }
        String d = NearbyFeeds.distanceTo(item);
        if (!d.isEmpty()) sb.append("Distance: ").append(d).append('\n');
        sb.append(String.format(Locale.US, "%.6f, %.6f\n", item.lat, item.lon));
        if (item.isPokemon()) {
            long end = item.endsAt(now);
            sb.append(end > 0 ? "Leaves the map in " + NearbyFeeds.countdown(end - now) : "Despawn time unknown").append('\n');
            if (item.row != null && item.row.base.encounterId != null) sb.append("Encounter ").append(item.row.base.encounterId);
        }
        return sb.toString().trim();
    }

    private static String label(NearbyData.Source source, NearbyData.Row r) {
        if (source == NearbyData.Source.OWN_ENCOUNTER) return "from the game";
        if (source == NearbyData.Source.PROVIDER) return r.provider.providerName + (r.providerVerified ? "" : " estimate, unverified");
        return "map";
    }

    private static Button button(Context ui, String text) { Button b = new Button(ui); b.setText(text); b.setAllCaps(false); b.setTextSize(13.5f); return b; }
    private static void toast(Activity activity, String message) { Toast.makeText(activity, message, Toast.LENGTH_SHORT).show(); }
}
