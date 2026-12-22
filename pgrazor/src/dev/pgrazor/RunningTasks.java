package dev.pgrazor;

import android.app.Activity;
import java.util.ArrayList;
import java.util.List;

/**
 * What PGRazor is doing right now, in one list: the dock and the live card on the map both read it, so
 * a task looks the same and stops the same way in both.
 */
final class RunningTasks {
    private RunningTasks() {}

    static final class Task {
        final String name, icon, status; final Hue hue;
        /** Ends the task, or null when it only shows a result. */
        final Runnable stop;
        Task(String name, String icon, Hue hue, String status, Runnable stop) {
            this.name = name; this.icon = icon; this.hue = hue; this.status = FriendlyStatus.of(status); this.stop = stop;
        }
        boolean same(Task o) { return o != null && name.equals(o.name) && status.equals(o.status) && (stop == null) == (o.stop == null); }
    }

    /** Running tasks, most specific first. Results that stay on screen for a moment are included. */
    static List<Task> current(Activity activity) {
        List<Task> out = new ArrayList<>();
        if (preview != null) out.addAll(preview);
        if (preview != null) { plan(out); return out; }
        boolean shared = MultiAccount.overlayVisible();
        if (shared) {
            MultiAccount.Kind kind = MultiAccount.kind();
            String status = MultiAccount.overlayStatus();
            int bar = status.indexOf(" | ");
            out.add(new Task(bar > 0 ? status.substring(0, bar) : "All accounts", "users", Hue.AUTO, bar > 0 ? status.substring(bar + 3) : status,
                MultiAccount.running() && kind != null ? () -> MultiAccount.stop(kind) : null));
        }
        if (Trade.overlayVisible()) out.add(new Task("Trade", "users", Hue.SOCIAL, Trade.overlayStatus(), Trade.running() ? Trade::stop : null));
        // An all-accounts run already reports the task it drives.
        if (!shared) {
            if (EzDailies.training()) out.add(new Task("Training battles", "sword", Hue.BATTLE, EzDailies.status(), EzDailies::stop));
            else if (EzDailies.running()) out.add(new Task("EZ dailies", "check", Hue.AUTO, EzDailies.status(), EzDailies::stop));
            if (AutoRaid.running()) out.add(new Task("Auto-Raid", "raid", Hue.BATTLE, AutoRaid.status(), AutoRaid::stop));
            if (AutoRocket.running()) out.add(new Task("Auto Rocket", "flag", Hue.BATTLE, AutoRocket.status(), AutoRocket::stop));
            if (AutoMax.running() && !EzDailies.running()) out.add(new Task("Auto Max", "max", Hue.BATTLE, AutoMax.status(), AutoMax::stop));
            if (AutoGym.running()) out.add(new Task("Auto Gym", "shield", Hue.BATTLE, AutoGym.status(), AutoGym::stop));
        }
        if (StampRally.running()) out.add(new Task("PokéStop Tour", "route", Hue.EXPLORE, StampRally.status(), StampRally::stop));
        if (OneShotAutomation.overlayVisible() && !EzDailies.running()) {
            boolean feed = OneShotAutomation.remoteFeedRunning();
            out.add(new Task(feed ? "Gym feeding" : "Incense walk", feed ? "berry" : "walk", feed ? Hue.BATTLE : Hue.EXPLORE, OneShotAutomation.overlayStatus(),
                feed ? OneShotAutomation::stopRemoteFeed : OneShotAutomation.incenseRunning() ? OneShotAutomation::stopIncense : null));
        }
        plan(out);
        // Last, because it runs beside the others for hours.
        if (Control.vgpEnabled() && Control.vgpStatusOverlay()) out.add(autopilot());
        return out;
    }
    /** The plan stands behind the task it runs, so the live card shows the task. */
    private static void plan(List<Task> out) {
        if (DayPlanner.running()) out.add(new Task("Daily plan", "calendar", Hue.AUTO, DayPlanner.status(), DayPlanner::stop));
    }
    private static Task autopilot() { return new Task("Autopilot", "spin", Hue.EXPLORE, Control.vgpStatus(), () -> Control.setVgpEnabled(false)); }

    /** Tasks that only the preview app shows, for its end-to-end tests ({@link PreviewGame}). */
    static volatile List<Task> preview;

    /** The name without what changes during a run: an all-accounts run counts its accounts in its name. */
    static String steadyName(String name) {
        if (MultiAccount.overlayVisible()) for (MultiAccount.Kind kind : MultiAccount.Kind.values())
            if (name.equals(kind.label) || name.startsWith(kind.label + " ")) return kind.label + ", all accounts";
        return name;
    }
    /** What a task says after it ended, by its name here; empty when it says nothing then. */
    static String result(String name) {
        if (name.equals("Daily plan")) return DayPlanner.status();
        if (preview != null) return PreviewGame.result();
        String last;
        switch (name) {
            case "Training battles": case "EZ dailies": last = EzDailies.status(); break;
            case "Auto-Raid": last = AutoRaid.status(); break;
            case "Auto Rocket": last = AutoRocket.status(); break;
            case "Auto Max": last = AutoMax.status(); break;
            case "Auto Gym": last = AutoGym.status(); break;
            case "PokéStop Tour": last = StampRally.status(); break;
            case "Trade": last = Trade.status(); break;
            case "Gym feeding": last = OneShotAutomation.remoteFeedStatus(); break;
            case "Gifts": last = GiftBatchSettings.status(); break;
            case "Friends": last = Friends.status(); break;
            case "Autopilot": last = Control.vgpStatus(); break;
            default: last = name.endsWith(", all accounts") ? MultiAccount.status() : "";
        }
        return FriendlyStatus.of(last);
    }
    /** An icon for a finished run. */
    static String icon(String name) {
        switch (name) {
            case "EZ dailies": return "check";
            case "Training battles": return "sword";
            case "Auto-Raid": return "raid";
            case "Auto Rocket": return "flag";
            case "Auto Max": return "max";
            case "Auto Gym": return "shield";
            case "PokéStop Tour": return "route";
            case "Gym feeding": return "berry";
            case "Incense walk": return "walk";
            case "Autopilot": return "spin";
            case "Shiny Sniper": return "sparkle";
            case "Gifts": return "gift";
            case "Daily plan": return "calendar";
            default: return "users";
        }
    }

    /** {@link #current} plus the jobs that have their own card on the map, for the dock. */
    static List<Task> all(Activity activity) {
        List<Task> out = current(activity);
        if (preview != null) return out;
        if (ShundoSniper.active()) out.add(new Task("Shiny Sniper", "sparkle", Hue.CATCH, ShundoSniper.statusText(), () -> ShundoSniper.toggle(activity)));
        if (Control.vgpEnabled() && !Control.vgpStatusOverlay()) out.add(autopilot());
        if (GiftBatchSettings.running()) out.add(new Task("Gifts", "gift", Hue.SOCIAL, GiftBatchSettings.status(), GiftBatchSettings::stop));
        if (Friends.running()) out.add(new Task("Friends", "users", Hue.SOCIAL, Friends.status(), Friends::stop));
        return out;
    }
}
