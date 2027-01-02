package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.EditText;
import android.widget.ScrollView;

/**
 * One foreground panel's browsing windows. Only register screens that can be opened
 * without applying an action. Confirmation dialogs and sign-in flows stay transient.
 */
final class DialogNavigation {
    enum Page { AUTOMATION, FEEDS, RESEARCH, SCANNER, BUDDY, GYM, COORDINATES, HOTSPOTS }

    /** Lists opened inside another dialog use that parent's new callbacks on resume. */
    static final class ListWindow {
        private AlertDialog dialog;
        private ScrollView scroll;
        boolean showing() { return dialog != null && dialog.isShowing(); }
        void track(AlertDialog dialog, ScrollView scroll) { this.dialog = dialog; this.scroll = scroll; }
        int position() { return !showing() ? -1 : scroll == null ? 0 : scroll.getScrollY(); }
        void restore(int y) {
            ScrollView rows = scroll;
            if (rows != null) rows.post(() -> rows.scrollTo(0, y));
        }
        void close() { if (showing()) dialog.dismiss(); }
    }

    static final class State {
        final Page page;
        final int scrollY;
        final boolean runningOnly;
        final SearchDraft text;
        final SpeciesPickerDraft species;

        State(Page page, int scrollY, SearchDraft text, SpeciesPickerDraft species, boolean runningOnly) {
            this.runningOnly = runningOnly;
            this.page = page;
            this.scrollY = scrollY;
            this.text = text;
            this.species = species;
        }
    }

    private AlertDialog current;
    private java.util.function.Supplier<State> capture;
    private java.util.function.Consumer<State> apply;

    static void bind(Activity owner, AlertDialog dialog, Page page, ScrollView scroll, Runnable cleanup) {
        bind(owner, dialog, page, scroll, null, null, cleanup);
    }

    static void bind(Activity owner, AlertDialog dialog, Page page, ScrollView scroll, EditText field,
                     PokemonSpeciesDialog.Session editors, Runnable cleanup) {
        bind(owner, dialog, page, scroll, field, editors, cleanup, null);
    }

    static void bind(Activity owner, AlertDialog dialog, Page page, ScrollView scroll, EditText field,
                     PokemonSpeciesDialog.Session editors, Runnable cleanup, java.util.function.BooleanSupplier runningOnly) {
        Pad pad = Control.panelFor(owner);
        if (pad == null) {
            DialogLifecycle.bind(owner, dialog, cleanup);
            return;
        }
        DialogNavigation nav = pad.navigation;
        nav.current = dialog;
        nav.capture = () -> new State(page, scroll == null ? 0 : scroll.getScrollY(),
                field == null ? null : new SearchDraft(field), editors == null ? null : editors.snapshot(),
                runningOnly != null && runningOnly.getAsBoolean());
        DialogLifecycle.bind(owner, dialog, () -> {
            if (nav.current == dialog) {
                nav.current = null;
                nav.capture = null;
                nav.apply = null;
            }
            if (editors != null) editors.close();
            if (cleanup != null) cleanup.run();
        });
        nav.apply = previous -> {
            if (previous.page != page || !dialog.isShowing()) return;
            if (field != null && previous.text != null) previous.text.restore(field);
            if (scroll != null) scroll.post(() -> {
                if (dialog.isShowing()) scroll.scrollTo(0, previous.scrollY);
            });
            if (editors != null) editors.restore(previous.species);
            Control.event("dialog-restored", page.name());
        };
    }

    State save() {
        return current != null && current.isShowing() ? capture.get() : null;
    }

    void restore(Pad pad, State state) {
        if (state == null) return;
        Activity owner = pad.activity;
        switch (state.page) {
            case AUTOMATION:
                if (state.runningOnly) AutomationPanel.showActive(owner);
                else AutomationPanel.show(owner);
                break;
            case FEEDS: FeedChooser.show(owner); break;
            case RESEARCH: ResearchSettings.show(owner); break;
            case SCANNER: ShinyScanner.show(owner); break;
            case BUDDY: BuddyEmotionSettings.show(owner); break;
            case GYM: GymAutomationSettings.show(owner); break;
            case COORDINATES: pad.openCoordinates(true); break;
            case HOTSPOTS: pad.openHotspots(); break;
        }
        if (apply != null) apply.accept(state);
    }
}
