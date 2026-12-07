package dev.pgrazor;

final class IvCardPreviewTest {
    public static void main(String[] args) {
        IvCardPreview.Preset standard = IvCardPreview.Preset.STANDARD;
        IvCardPreview.Preset compact = IvCardPreview.Preset.COMPACT;
        assertEqual(standard, IvCardPreview.fromSaved(null));
        assertEqual(standard, IvCardPreview.fromSaved("unrecognized"));
        assertEqual(compact, IvCardPreview.fromSaved(compact.name()));
        assertEqual(standard.example, IvCardPreview.render(false, compact));
        assertEqual(standard.example, IvCardPreview.render(true, null));
        assertEqual("Sample creature · 91% IV", IvCardPreview.render(true, compact));
        assertEqual("Sample creature\nAttack 15 · Defense 14 · Stamina 12",
            IvCardPreview.render(true, IvCardPreview.Preset.COMPONENTS));
    }

    private static void assertEqual(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
