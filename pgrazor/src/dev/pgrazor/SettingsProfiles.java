package dev.pgrazor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Named sets of play settings ("Community Day", "Overnight"). A profile holds how you play: catching, tasks,
 * transfer, battery and speed. The look of the app, the map buttons, places and your location stay out of it.
 * No Android framework calls.
 */
final class SettingsProfiles {
    static final int MAX = 20, NAME_MAX = 30;
    static final String SCOPE = "pgrazor-profiles-v1", KEY = "profiles";
    /** Settings that belong to the phone or the person, or that are only a copy of game data. */
    private static final Set<String> KEPT = new HashSet<>(Arrays.asList(("skipTeleportConfirm concealUsername concealUsernameText quickMenuHidden quickMenuOrder "
        + "uiScalePercent locationSpoofing darkTheme joystickVisible joystickRadius railsCollapsed railHidden railOrder railNames statusPill railMenuHide welcomed "
        + "researchSelected researchCatalog researchCatalogFormat researchTaskSnapshot").split(" ")));

    static final class Profile {
        String name; double speed; final Properties settings;
        Profile(String name, double speed, Properties settings) { this.name = name; this.speed = speed; this.settings = settings; }
    }

    private final List<Profile> all = new ArrayList<>();

    /** Refuses anything that a settings backup would refuse. */
    static SettingsProfiles read(String text) throws JSONException {
        SettingsProfiles out = new SettingsProfiles();
        if (text == null || text.isEmpty()) return out;
        JSONArray list = new JSONArray(text);
        if (list.length() > MAX) throw new JSONException("Too many profiles");
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.getJSONObject(i), settings = o.getJSONObject("settings");
            String name = o.getString("name"), problem = out.problem(name, null);
            if (problem != null) throw new JSONException(problem);
            SettingsBackupRules.validateSettings(settings, o.getDouble("speedKmh"));
            Properties p = new Properties();
            for (String key : SettingsBackupRules.SETTINGS) if (settings.has(key) && !KEPT.contains(key)) p.setProperty(key, settings.getString(key));
            out.all.add(new Profile(name, o.getDouble("speedKmh"), p));
        }
        return out;
    }
    String text() throws JSONException {
        JSONArray list = new JSONArray();
        for (Profile p : all) {
            JSONObject settings = new JSONObject();
            for (String key : SettingsBackupRules.SETTINGS) if (p.settings.containsKey(key)) settings.put(key, p.settings.getProperty(key));
            list.put(new JSONObject().put("name", p.name).put("speedKmh", p.speed).put("settings", settings));
        }
        return list.toString();
    }

    List<Profile> all() { return all; }
    /** The part of all settings that a profile holds. */
    static Properties part(Properties settings) {
        Properties out = new Properties();
        for (String key : SettingsBackupRules.SETTINGS) if (!KEPT.contains(key) && settings.containsKey(key)) out.setProperty(key, settings.getProperty(key));
        return out;
    }
    /** Why a name cannot be used, or null; {@code own} is the profile that gets the name, if it exists already. */
    String problem(String name, Profile own) {
        String n = name.trim();
        if (n.isEmpty()) return "Enter a name.";
        if (n.length() > NAME_MAX) return "Use at most " + NAME_MAX + " characters.";
        for (Profile p : all) if (p != own && p.name.equalsIgnoreCase(n)) return "“" + p.name + "” exists already.";
        return own == null && all.size() >= MAX ? "You have " + MAX + " profiles. Delete one first." : null;
    }

    /** What changes when a profile takes the place of {@code now}: one line each, in the order of the settings. */
    static List<String> changes(Profile profile, Properties now, double speed) {
        List<String> out = new ArrayList<>();
        if (Math.abs(profile.speed - speed) > .01) out.add(String.format(Locale.US, "Walking speed: %.1f → %.1f km/h", speed, profile.speed));
        for (String key : SettingsBackupRules.SETTINGS) {
            // A setting that is newer than the profile stays as it is.
            String to = profile.settings.getProperty(key), from = now.getProperty(key);
            if (to == null || to.equals(from)) continue;
            out.add(words(key) + (to.equals("true") ? ": on" : to.equals("false") ? ": off" : " changes"));
        }
        return out;
    }
    /** "smartCatchMaxBall" as "Smart catch max ball". */
    static String words(String key) {
        String s = key.startsWith("vgp") ? "autopilot" + key.substring(3) : key.startsWith("shundo") ? "shinySniper" + key.substring(6) : key;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (i == 0) out.append(Character.toUpperCase(c));
            else if (Character.isUpperCase(c)) out.append(' ').append(Character.toLowerCase(c));
            else out.append(c);
        }
        return out.toString().replaceAll("(?i)\\biv\\b", "IV").replaceAll("(?i)\\bpvp\\b", "PvP").replaceAll("(?i)\\bcp\\b", "CP").replace("fps20", "20 fps");
    }
}
