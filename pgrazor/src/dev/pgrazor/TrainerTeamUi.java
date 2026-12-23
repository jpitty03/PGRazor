package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Toast;

/** An initial team is a player choice. Never preselect one in the account prompt. */
final class TrainerTeamUi {
    private static AlertDialog prompt;
    static void close() {
        if (prompt != null) { prompt.dismiss(); prompt = null; }
    }
    static void notice(String text) {
        Activity a = Control.accountActivity();
        if (a != null) Toast.makeText(a, text, Toast.LENGTH_LONG).show();
    }
    static void ask(TrainerTeam check) {
        Activity a = Control.accountActivity();
        if (a == null || a.isFinishing() || a.isDestroyed()) { check.stop("Team selection unavailable"); return; }
        TrainerTeam.Mode[] teams = {TrainerTeam.Mode.RED, TrainerTeam.Mode.BLUE, TrainerTeam.Mode.YELLOW};
        AlertDialog d = new AlertDialog.Builder(Theme.wrap(a))
            .setTitle("Choose a team for " + check.trainer)
            .setSingleChoiceItems(new String[]{"Valor (Red)", "Mystic (Blue)", "Instinct (Yellow)"}, -1,
                (dialog, which) -> ((AlertDialog)dialog).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true))
            .setPositiveButton("Join & Start", (dialog, which) -> {
                int pos = ((AlertDialog)dialog).getListView().getCheckedItemPosition();
                if (pos >= 0 && pos < teams.length) check.choose(teams[pos]);
            })
            .setNegativeButton("Cancel", null).create();
        prompt = d;
        DialogLifecycle.bind(a, d, () -> {
            if (check.state == TrainerTeam.State.CHOOSE) check.stop("Team selection canceled");
            if (prompt == d) prompt = null;
        });
        d.setOnShowListener(x -> {
            Theme.chrome(d); Theme.card(d);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        });
        d.show();
    }
    static void settings(Activity a, MultiAccount.Kind kind, Runnable refresh) {
        TrainerTeam.Mode[] modes = TrainerTeam.Mode.values();
        String[] labels = new String[modes.length];
        for (int i=0;i<modes.length;i++) labels[i] = modes[i].team() ? "Join Team " + modes[i].label : modes[i].label;
        AlertDialog d = new AlertDialog.Builder(Theme.wrap(a)).setTitle("Team for unassigned accounts")
            .setSingleChoiceItems(labels, MultiAccount.teamMode(kind).ordinal(), null)
            .setPositiveButton("Save", (dialog, which) -> {
                int index = ((AlertDialog)dialog).getListView().getCheckedItemPosition();
                if (index >= 0) { MultiAccount.setTeamMode(kind, modes[index]); refresh.run(); }
            }).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
        d.show();
    }
}
