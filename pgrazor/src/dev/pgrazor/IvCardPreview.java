package dev.pgrazor;

/** Local formatting presets for the fictional Settings preview, not the game HUD. */
final class IvCardPreview {
    enum Preset {
        STANDARD("Standard", "Sample creature\nLv 22.5 · IV 91% · 15/14/12"),
        COMPACT("Compact", "Sample creature · 91% IV"),
        COMPONENTS("Expanded components", "Sample creature\nAttack 15 · Defense 14 · Stamina 12");

        final String title;
        final String example;
        Preset(String title, String example) {
            this.title = title;
            this.example = example;
        }
    }

    private IvCardPreview() {}

    static Preset fromSaved(String name) {
        if (name != null) {
            for (Preset preset : Preset.values()) if (preset.name().equals(name)) return preset;
        }
        return Preset.STANDARD;
    }

    static String render(boolean customize, Preset selected) {
        return (customize && selected != null ? selected : Preset.STANDARD).example;
    }
}
