package dev.pgrazor;

import java.util.Arrays;
import java.util.Properties;
import org.json.JSONException;
import org.json.JSONObject;

public final class SettingsProfilesTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static Properties settings(String... pairs) { Properties p = new Properties(); for (int i = 0; i < pairs.length; i += 2) p.setProperty(pairs[i], pairs[i + 1]); return p; }
    private static void refused(String text, String what) { try { SettingsProfiles.read(text); } catch (JSONException expected) { return; } throw new AssertionError(what); }

    public static void main(String[] args) throws Exception {
        Properties now = settings("autoTransfer", "false", "curve", "true", "darkTheme", "true", "locationSpoofing", "true", "welcomed", "true", "gameDim", "20");
        Properties part = SettingsProfiles.part(now);
        check(part.size() == 3 && !part.containsKey("darkTheme") && !part.containsKey("locationSpoofing"), "looks and location stay out");

        SettingsProfiles list = SettingsProfiles.read("");
        check(list.all().isEmpty() && list.problem("Raid hour", null) == null, "starts empty");
        SettingsProfiles.Profile p = new SettingsProfiles.Profile("Raid hour", 9, part); list.all().add(p);
        check(list.problem(" ", null) != null && list.problem("raid HOUR ", null) != null && list.problem("Raid Hour", p) == null, "names");
        check(list.problem("1234567890123456789012345678901", null) != null, "name length");

        SettingsProfiles back = SettingsProfiles.read(list.text());
        check(back.all().size() == 1 && back.all().get(0).speed == 9 && back.all().get(0).settings.equals(part), "saved and read");
        check(SettingsProfiles.changes(p, now, 9).isEmpty(), "same settings");
        now.setProperty("autoTransfer", "true"); now.setProperty("curve", "false"); now.setProperty("gameDim", "0"); now.setProperty("darkTheme", "false"); now.setProperty("autoBall", "true");
        check(SettingsProfiles.changes(p, now, 5).equals(Arrays.asList("Walking speed: 5.0 → 9.0 km/h", "Game dim changes", "Auto transfer: off", "Curve: on")),
            "changes: " + SettingsProfiles.changes(p, now, 5));
        check(SettingsProfiles.words("vgpStopOnCooldown").equals("Autopilot stop on cooldown") && SettingsProfiles.words("shundoLive").equals("Shiny sniper live")
            && SettingsProfiles.words("transferKeepIv").equals("Transfer keep IV"), "words");

        refused("[", "broken text");
        refused(list.text().replace("\"gameDim\":\"20\"", "\"gameDim\":\"21\""), "bad value");
        refused(list.text().replace("\"gameDim\"", "\"token\""), "unknown setting");
        refused(list.text().replace("\"speedKmh\":9", "\"speedKmh\":900"), "bad speed");
        String one = list.text().substring(1, list.text().length() - 1);
        refused("[" + one + "," + one + "]", "same name twice");
        for (int i = 2; i <= SettingsProfiles.MAX; i++) list.all().add(new SettingsProfiles.Profile("P" + i, 0, new Properties()));
        check(list.problem("One more", null) != null && list.problem("New name", p) == null, "limit");

        JSONObject backup = new JSONObject().put("format", "PGRazor settings").put("version", 1).put("speedKmh", 5).put("settings", new JSONObject())
            .put("preferences", new JSONObject().put(SettingsProfiles.SCOPE, new JSONObject().put(SettingsProfiles.KEY, list.text())));
        SettingsBackupRules.validate(backup);
        System.out.println("SettingsProfiles: parts, names, saved form, changes, refused values and backup pass");
    }
}
