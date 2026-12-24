package dev.pgrazor;

import android.app.Activity;
import android.view.View;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Transfer and evolve-before-transfer use independent settings through the shared species picker. */
public final class TransferKeepDialog {
    private TransferKeepDialog() {}

    static void bindKeep(PokemonSpeciesDialog.Session editors, View button, Activity activity, Runnable onSaved) {
        editors.bind(SpeciesPickerDraft.Setting.KEEP, button, activity, "Custom keep list", 2000,
            Control::transferKeepSpecies, Control::setTransferKeepSpecies, onSaved, "No extra species protected");
    }

    static void bindEvolve(PokemonSpeciesDialog.Session editors, View button, Activity activity, Runnable onSaved) {
        editors.bind(SpeciesPickerDraft.Setting.EVOLVE, button, activity, "Selected species", 2000,
            Control::evolveTransferSpecies, Control::setEvolveTransferSpecies, onSaved, "No species selected");
    }

    public static void show(Activity activity, Runnable onSaved) {
        PokemonSpeciesDialog.show(activity, "Custom keep list", "species", 2000,
            Control::transferKeepSpecies, Control::setTransferKeepSpecies, onSaved,
            "No extra species protected", null);
    }

    public static void show(Activity activity, String title, String countNoun,
                            Supplier<String> seed, Consumer<String> commit, Runnable onSaved) {
        PokemonSpeciesDialog.show(activity, title, "species", 2000, seed, commit, onSaved,
            "No species selected", null);
    }
}
