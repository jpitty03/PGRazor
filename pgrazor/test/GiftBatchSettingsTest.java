package dev.pgrazor;

public final class GiftBatchSettingsTest {
    private static void check(boolean ok) {if(!ok)throw new AssertionError();}
    private static void event(String token,String phase) {
        GiftBatchSettings.publish("{\"token\":\""+token+"\",\"phase\":\""+phase+"\",\"sent\":\"2\",\"opened\":\"3\",\"skipped\":\"1\"}");
    }
    public static void main(String[] args) {
        GiftBatchSettings.reset(); Control.ready=true;
        check(GiftBatchSettings.config()==null);
        GiftBatchSettings.start(true);
        String token=GiftBatchSettings.config().split("\\|")[1];
        check(GiftBatchSettings.config().endsWith("|1|1|0"));
        event("stale","done"); check(GiftBatchSettings.running());
        GiftBatchSettings.publish("{\"token\":\""+token+"\",\"phase\":\"running\",\"sent\":\"2\",\"stickered\":\"1\"}");
        check(GiftBatchSettings.status().contains("Sent with stickers 1 of 2"));
        GiftBatchSettings.stop(); check(GiftBatchSettings.config().endsWith("|0|1|0"));
        event(token,"running"); check(GiftBatchSettings.stopPending());
        event(token,"stopped"); check(!GiftBatchSettings.running());
        GiftBatchSettings.start(false, true); check(GiftBatchSettings.config().endsWith("|1|0|1"));
        event(token,"done"); check(GiftBatchSettings.running());
        check(!GiftBatchSettings.status().contains("Sent with stickers"));
        token=GiftBatchSettings.config().split("\\|")[1];
        Control.ready=false; check(GiftBatchSettings.stopPending());
        event(token,"stopped"); check(GiftBatchSettings.config()==null);
        Control.ready=true; GiftBatchSettings.start(true);
        android.os.SystemClock.now+=1800001; check(GiftBatchSettings.stopPending());
        GiftBatchSettings.reset(); check(!GiftBatchSettings.running());
        BatchEvolutionSettings.active=true;
        try {GiftBatchSettings.start(true); throw new AssertionError();} catch(IllegalStateException expected) {}
        BatchEvolutionSettings.active=false;

        // The dialog choices are saved settings: kept across reset, saved on change, ignored while a pass is live.
        java.util.Properties saved=new java.util.Properties();
        GiftBatchSettings.read(saved); check(GiftBatchSettings.fullBagDefault() && !GiftBatchSettings.pinPostcardsDefault());
        int saves=Control.settingsSaves;
        GiftBatchSettings.setChoices(false,true); check(Control.settingsSaves==saves+1);
        GiftBatchSettings.setChoices(false,true); check(Control.settingsSaves==saves+1);
        GiftBatchSettings.reset(); check(!GiftBatchSettings.fullBagDefault() && GiftBatchSettings.pinPostcardsDefault());
        GiftBatchSettings.write(saved); GiftBatchSettings.read(new java.util.Properties()); GiftBatchSettings.read(saved);
        check(!GiftBatchSettings.fullBagDefault() && GiftBatchSettings.pinPostcardsDefault());
        GiftBatchSettings.start(false,true); GiftBatchSettings.setChoices(true,false);
        check(!GiftBatchSettings.fullBagDefault() && GiftBatchSettings.pinPostcardsDefault());
        GiftBatchSettings.reset();
        System.out.println("PASS GiftBatchSettings: stale events, cancel drain, readiness loss, timeout, task exclusion, saved choices");
    }
}
