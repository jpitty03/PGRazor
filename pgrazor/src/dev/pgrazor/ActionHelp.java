package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Keep explanations one tap away without expanding or rebuilding the active section. */
final class ActionHelp {
    private ActionHelp() {}

    static void attach(Activity activity, LinearLayout header, String title) {
        Context ui=header.getContext();
        int size=Theme.dp(ui,48);
        ImageButton info=icon(ui,android.R.drawable.ic_menu_info_details,"About "+title);
        info.setOnClickListener(v->show(activity,ui,title));
        header.addView(info,new LinearLayout.LayoutParams(size,size));
    }

    private static ImageButton icon(Context ui,int resource,String description){
        ImageButton b=new ImageButton(ui);
        b.setImageResource(resource);
        b.setColorFilter(Theme.accent());
        b.setContentDescription(description);
        b.setBackground(Theme.secondaryPill(ui));
        int inset=Theme.dp(ui,11);
        b.setPadding(inset,inset,inset,inset);
        return b;
    }

    private static void show(Activity activity,Context ui,String title){
        LinearLayout body=AutomationManager.column(ui);
        int pad=Theme.dp(ui,18),size=Theme.dp(ui,48);
        body.setPadding(pad,pad,pad,pad);
        LinearLayout head=new LinearLayout(ui);
        head.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(head);
        TextView name=AutomationManager.label(head,title);
        name.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        name.setTypeface(Theme.medium());
        name.setTextSize(18);
        ImageButton close=icon(ui,android.R.drawable.ic_menu_close_clear_cancel,"Close help");
        head.addView(close,new LinearLayout.LayoutParams(size,size));
        ScrollView scroll=new ScrollView(ui);
        body.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1));
        LinearLayout notes=AutomationManager.column(ui);
        scroll.addView(notes);
        String[] copy=content(title);
        TextView explanation=AutomationManager.label(notes,copy[0]);
        explanation.setLineSpacing(Theme.dp(ui,3),1);
        TextView tip=AutomationManager.label(notes,copy[1]);
        tip.setBackground(Theme.shape(ui,Theme.accentSoft(),0,12));
        tip.setPadding(pad,pad,pad,pad);
        AlertDialog d=new AlertDialog.Builder(ui).setView(body).create();
        close.setOnClickListener(v->d.dismiss());
        DialogLifecycle.bind(activity,d,null);
        d.show();
        Theme.style(body);Theme.chrome(d);Theme.card(d);
    }

    static String[] content(String title){
        switch(title){
            case "Quick configuration":
                return new String[]{"Open the original settings for catching, transfers, battles, gifts and other features. These changes also apply when the feature runs independently.",
                    "Review each feature before starting a preset. The EZ shortcut opens the separate manual tool."};
            case "Walk & catch time":
                return new String[]{"The percentage is a target for active session time. Action starts with five minutes for walking and catching, then adds collection time between tasks. Pauses and scheduled breaks are excluded.",
                    "Try 50% for roughly equal time. Select Off to leave walking enabled without dedicated collection blocks."};
            case "Background catching & spinning":
                return new String[]{
                    "A travel cycle is a stretch of travel during scheduled activities, such as walking to a Rocket battle or following a Route. The counters reset when the scheduler takes over again or begins another cycle. Dedicated Walk & catch time is separate.\n\nCatches count Pokémon caught successfully. Throws count every ball used, including unsuccessful attempts. Reaching either limit stops background catching for the rest of that travel cycle. Walking and other tasks continue.\n\nArea Catch automatically taps a nearby Pokémon and starts catches within the selected radius (15, 30 or 50 m). Choose Off to disable group catching. Set both travel limits to 0 and disable species, shiny-only and background-only filters for group catching. Restricted catches use the filtered queue. Area Spin includes nearby PokéStops even during dedicated Walk & catch time. The spin limit, cooldown, inventory and travel settings still apply.",
                    "Try 50 catches and 70 throws. If throw 70 lands your 43rd catch, catching stops there. Set both to 0 for unlimited attempts and use ball reserves to protect your stock."};
            case "Gym defenders":
                return new String[]{"During AutoWalk, fill open gyms first and battle only if needed. Each defender adds one estimated coin per full 10 minutes. Coins are paid on return.",
                    "Action refreshes Today every 10 minutes. If unavailable, open Research → Today for several seconds. Keep Continuous AutoWalk on. Enable Skip gyms when daily coin goal is covered to pause battles and placements at 50 earned plus pending coins."};
            case "Walking & inventory":
                return new String[]{"Continuous AutoWalk explores nearby points between tasks. Bag priority can redirect walking to catches or refills. Reserves protect the selected number of each ball type.",
                    "Start with All nearby points. Keep 20 Ultra Balls in reserve if you want some for manual catches."};
            case "Inventory responses":
                return new String[]{"Choose what Action does when your bag fills, balls run low or the spin limit is reached. Cleanup uses existing transfer settings. Do nothing skips the selected response.",
                    "Choose Do nothing for cleanup until you have checked your transfer rules. Ball reserves and the spin limit still apply."};
            case "Rolling 24-hour spin limit":
                return new String[]{"Spins leave the count 24 hours after they occur. Available spins return gradually. Correct recorded count changes the local estimate. Restore recorded count removes that correction.",
                    "Keep the default 1,200 unless you prefer a lower limit. Use Balanced to schedule activities before the limit."};
            case "Activity sequence & triggers":
                return new String[]{"A cycle is one pass through your selected tasks. Their order determines priority among eligible tasks. ANY needs one condition. ALL needs every condition. A skipped task can be tried again next cycle.",
                    "Start with a single cycle and Preview sequence. Choose On Start for activities that should run before the spin limit. Set cycles to 0 to repeat indefinitely."};
            case "Session limits & completion":
                return new String[]{"The time limit applies to the session. Action waits for the current activity to finish before stopping. Without a final stop, background collection can continue after the last cycle.",
                    "Use a short session to check your setup. Set minutes to 0 to remove the time limit."};
            case "Scheduled boosts":
                return new String[]{"Choose an interval and a minimum stock for each item. Only while walking prevents scheduled use when stationary. An interval of 0 disables that item.",
                    "Leave intervals at 0 until you are ready to use items. Set a reserve first."};
            default:
                return new String[]{"Choose a preset, adjust its sections and preview the sequence. The map icon starts, pauses or resumes Action. Tap the Action label to return here. Autopilot has its own switch.",
                    "Try Balanced for a first run. Its 50% walking target starts with five minutes of collection and adjusts between tasks."};
        }
    }
}
