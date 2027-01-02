package dev.pgrazor;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** A failed pending save must never make reload replace live choices with an older disk snapshot. */
public final class ControlSettingsReloadTest {
    public static void main(String[] args) throws Exception {
        android.app.Application app=new android.app.Application() {
            public java.io.File getFilesDir(){return new java.io.File(args[0]);}
        };
        Method load=Control.class.getDeclaredMethod("loadSettings",android.app.Application.class);
        if(Control.settingsScalePercent()!=100)throw new AssertionError("Settings must default to 100%");
        if(Control.gymRepeatEnabled())throw new AssertionError("Gym repeat should default off");
        if(Control.raidPremiumCatch())throw new AssertionError("Raid premium catch should default off");
        if(Control.pinapGuaranteedCatches())throw new AssertionError("Pinap feeding for guaranteed catches should default off");
        if(Control.scatterbugPinap())throw new AssertionError("Scatterbug Pinap feeding should default off");
        if(Control.pvpOptions()!=0)throw new AssertionError("PvP auto attack should default off");
        if(Control.incenseBirdAuto())throw new AssertionError("Galarian bird auto-catch should default off");
        if(Control.localTimeOverlay())throw new AssertionError("Local clock should default off");
        if(!Control.vgpStatusOverlay())throw new AssertionError("VGP status overlay should default on");
        load.setAccessible(true); load.invoke(null,app);
        Control.setIncenseBirdAuto(true);
        load.invoke(null,app);
        if(!Control.incenseBirdAuto())throw new AssertionError("Saved bird auto-catch opt-in lost on reload");
        Control.setGymRepeatEnabled(true);
        Control.setRaidPremiumCatch(true);
        Control.setPinapGuaranteedCatches(true);
        Control.setScatterbugPinap(true);
        Control.setPvpOptions(1);
        Control.setLocalTimeOverlay(true);
        if(!"true".equals(Control.exportSettings().getProperty("localTimeOverlay")))
            throw new AssertionError("Export missed local clock toggle");
        if(!"true".equals(Control.exportSettings().getProperty("gymRepeatEnabled")))
            throw new AssertionError("Export missed gym repeat toggle");
        if(!"true".equals(Control.exportSettings().getProperty("raidPremiumCatch")))
            throw new AssertionError("Export missed raid premium catch toggle");
        if(!"true".equals(Control.exportSettings().getProperty("pinapGuaranteedCatches")))
            throw new AssertionError("Export missed pinap feeding toggle");
        if(!"true".equals(Control.exportSettings().getProperty("scatterbugPinap")))
            throw new AssertionError("Export missed scatterbug pinap toggle");
        if(!"1".equals(Control.exportSettings().getProperty("pvpOptions")))
            throw new AssertionError("Export missed pvpOptions setting");
        Control.setBattleOptions(111); Control.setBattleOptions(981);
        if(!"981".equals(Control.exportSettings().getProperty("battleOptions")))
            throw new AssertionError("Export missed latest queued choice");
        Control.setAutoBerry(705); Control.setBattleOptions(2);
        java.util.Properties incoming=new java.util.Properties();
        incoming.setProperty("localTimeOverlay","false");
        incoming.setProperty("vgpStatusOverlay","false");
        incoming.setProperty("idleWalking","false"); incoming.setProperty("battleOptions","5"); incoming.setProperty("autoBerry","701");        incoming.setProperty("gymRepeatEnabled","false"); incoming.setProperty("raidPremiumCatch","false");        incoming.setProperty("pinapGuaranteedCatches","false"); incoming.setProperty("scatterbugPinap","false");
        incoming.setProperty("pvpOptions","0");
        Control.importSettings(app,incoming,9.3); Control.flushSettings(5000);
        if(!Control.incenseBirdAuto())throw new AssertionError("Partial import overwrote an existing opt-in");
        // Reload a complete profile saved before the bird option was introduced.
        java.util.Properties legacy=Control.exportSettings();
        legacy.remove("incenseBirdAuto");
        Field writer=Control.class.getDeclaredField("settingsWriter"); writer.setAccessible(true);
        ((SettingsWriter)writer.get(null)).submit(legacy);
        load.invoke(null,app);
        if(Control.incenseBirdAuto())throw new AssertionError("Profile without bird preference should use manual throws");
        if(Control.idleWalking())throw new AssertionError("Idle walking import did not apply false");
        if(Control.gymRepeatEnabled())throw new AssertionError("Gym repeat import did not apply false");
        if(Control.raidPremiumCatch())throw new AssertionError("Raid premium catch import did not apply false");
        if(Control.pinapGuaranteedCatches())throw new AssertionError("Pinap feeding import did not apply false");
        if(Control.scatterbugPinap())throw new AssertionError("Scatterbug pinap import did not apply false");
        if(Control.pvpOptions()!=0)throw new AssertionError("PvP auto attack import did not apply 0");
        if(Control.localTimeOverlay())throw new AssertionError("Local clock import did not apply false");
        if(Control.vgpStatusOverlay())throw new AssertionError("VGP status overlay import did not apply false");
        if(Control.battleOptions()!=5 || Control.autoBerry()!=701 || Control.vgpEnabled())
            throw new AssertionError("Import ordering, legacy berry migration or VGP OFF changed");
        if(!"5".equals(Control.exportSettings().getProperty("battleOptions")))
            throw new AssertionError("A queued snapshot overwrote imported choices");
        // Evolve before transferring: a corrupt persisted mode must fail safe and disable the feature on reload.
        Control.setAutoTransferEnabled(true);
        Control.setEvolveTransferEnabled(true); Control.setEvolveTransferMode(1); Control.setEvolveTransferStages(2); Control.setEvolveTransferSpecies("1,4,25");
        if(!Control.evolveTransferEnabled()||Control.evolveTransferMode()!=1||Control.evolveTransferStages()!=2||!Control.evolveTransferSpecies().equals("1,4,25"))
            throw new AssertionError("Evolve-before-transfer choices not applied before import");
        Control.setEvolveTransferMode(2); Control.flushSettings(5000);
        Control.importSettings(app,new java.util.Properties(),9.3); Control.flushSettings(5000);
        if(!Control.evolveTransferEnabled()||Control.evolveTransferMode()!=2)throw new AssertionError("New Pokedex entries mode lost on reload");
        java.util.Properties corruptEvolve=new java.util.Properties(); corruptEvolve.setProperty("evolveTransferMode","9");
        Control.importSettings(app,corruptEvolve,9.3); Control.flushSettings(5000);
        if(Control.autoTransferEnabled()||Control.evolveTransferEnabled()||Control.evolveTransferMode()!=0||Control.evolveTransferStages()!=2||!Control.evolveTransferSpecies().equals("1,4,25"))
            throw new AssertionError("Corrupt evolve-transfer mode did not fail safe to disabled on reload");
        // Backups from before costume had its own option: "event / costume" on keeps both, off keeps neither.
        java.util.Properties oldProtect=new java.util.Properties(); oldProtect.setProperty("transferProtect","127");
        Control.importSettings(app,oldProtect,9.3); Control.flushSettings(5000);
        // ...and backups from before Keep shadow Pokemon (bit 256) keep shadows.
        if(Control.transferProtect()!=(2047|65536))throw new AssertionError("Old event/costume choice did not keep costumes, shadows, Max or Meltan Pokemon");
        oldProtect.setProperty("transferProtect","123");
        Control.importSettings(app,oldProtect,9.3); Control.flushSettings(5000);
        if(Control.transferProtect()!=(123|256|1536|65536))throw new AssertionError("Old event/costume off turned costume keeping on");
        // A current backup keeps the two choices apart, and the choice survives a reload.
        oldProtect.setProperty("transferProtect","4"); oldProtect.setProperty("transferProtectSplit","1");
        Control.importSettings(app,oldProtect,9.3); Control.flushSettings(5000);
        if(Control.transferProtect()!=(4|256|1536))throw new AssertionError("Backup from before Keep shadow did not keep shadows");
        oldProtect.setProperty("transferProtectShadow","1");
        Control.importSettings(app,oldProtect,9.3); Control.flushSettings(5000);
        if(Control.transferProtect()!=(4|1536))throw new AssertionError("Backup from before Keep Dynamax/Gigantamax did not keep them");
        oldProtect.setProperty("transferProtectMax","1");
        Control.importSettings(app,oldProtect,9.3); Control.flushSettings(5000);
        load.invoke(null,app);
        if(Control.transferProtect()!=4)throw new AssertionError("Event-only protection was not preserved");
        Control.setTransferProtect(4|16384);
        Control.flushSettings(5000);
        load.invoke(null,app);
        if(Control.transferProtect()!=(4|16384))throw new AssertionError("Hatch protection lost on reload");
        Control.importSettings(app,oldProtect,9.3); Control.flushSettings(5000);
        if(Control.transferProtect()!=4)throw new AssertionError("Old backup enabled hatch protection");
        // Meltan was covered by the legendary bit (bit 0) before it got its own sub-option:
        // an old backup with that bit on keeps Meltan too, one with it off does not gain Meltan.
        // Use a fresh legacy backup without the shadow and Max migration markers set above.
        oldProtect = new java.util.Properties();
        oldProtect.setProperty("transferProtectSplit","1"); // Event and costume were already separate.
        oldProtect.setProperty("transferProtect","1");
        Control.importSettings(app,oldProtect,9.3); Control.flushSettings(5000);
        if(Control.transferProtect()!=(1|256|1536|65536))throw new AssertionError("Backup from before Keep Meltan did not keep Meltan with legendaries");
        // From the split on, the two choices are kept apart and survive a reload.
        oldProtect.setProperty("transferProtectMeltan","1");
        Control.importSettings(app,oldProtect,9.3); Control.flushSettings(5000);
        if(Control.transferProtect()!=(1|256|1536))throw new AssertionError("Meltan choice did not stay separate from legendaries");
        Control.setTransferProtect(65536);
        Control.flushSettings(5000);
        load.invoke(null,app);
        if(Control.transferProtect()!=65536)throw new AssertionError("Keep Meltan alone was not preserved");
        Control.setTransferProtect(131072);
        if ((Control.transferProtect() & Control.TRANSFER_KEEP_MELTAN) == 0)
            throw new AssertionError("Invalid protection mask lost default Meltan protection");
        Control.setTransferProtect(65536);
        oldProtect.setProperty("transferProtect","4"); oldProtect.remove("transferProtectMeltan");
        Control.importSettings(app,oldProtect,9.3); Control.flushSettings(5000);
        if(Control.transferProtect()!=(4|256|1536))throw new AssertionError("Old backup without legendaries turned Meltan keeping on");
        // Shiny minimum IV: saved values survive a reload; a corrupt value falls back to keeping every shiny.
        for(String[] shiny:new String[][]{{"80","80"},{"100","100"},{"0","0"},{"101","0"},{"-1","0"},{"abc","0"}}){
            java.util.Properties shinyProps=new java.util.Properties(); shinyProps.setProperty("transferShinyMinIv",shiny[0]);
            Control.setTransferShinyMinIv(55);
            Control.importSettings(app,shinyProps,9.3); Control.flushSettings(5000);
            load.invoke(null,app);
            if(Control.transferShinyMinIv()!=Integer.parseInt(shiny[1]))throw new AssertionError("Shiny minimum IV did not reload: "+shiny[0]);
        }
        Control.setTransferShinyMinIv(90);
        java.util.Properties beforeShinyMin=new java.util.Properties(); beforeShinyMin.setProperty("transferProtect","1");
        Control.importSettings(app,beforeShinyMin,9.3); Control.flushSettings(5000);
        load.invoke(null,app);
        if(Control.transferShinyMinIv()!=0)throw new AssertionError("A backup without a shiny minimum IV must keep every shiny");
        // Importing an old single-trigger backup on top of current settings must convert the old limit and activate it.
        java.util.Properties oldTrigger=new java.util.Properties();
        oldTrigger.setProperty("vgpTriggerEnabled","true");
        oldTrigger.setProperty("vgpTriggerMetric","1");
        oldTrigger.setProperty("vgpTriggerWindow","0");
        oldTrigger.setProperty("vgpTriggerOff","300");
        oldTrigger.setProperty("vgpTriggerOn","200");
        Control.importSettings(app,oldTrigger,9.3); Control.flushSettings(5000);
        load.invoke(null,app);
        java.util.Properties afterTrigger=Control.exportSettings();
        if(!"true".equals(afterTrigger.getProperty("vgpTriggerEnabled"))
            || !"true".equals(afterTrigger.getProperty("vgpTriggerCatchesHourEnabled"))
            || !"300".equals(afterTrigger.getProperty("vgpTriggerCatchesHourOff"))
            || !"200".equals(afterTrigger.getProperty("vgpTriggerCatchesHourOn"))
            || !"false".equals(afterTrigger.getProperty("vgpTriggerEncountersDayEnabled"))
            || afterTrigger.containsKey("vgpTriggerMetric"))
            throw new AssertionError("Old VGP+ trigger backup did not migrate on import: "+afterTrigger);
        Control.setUiScalePercent(50);
        Control.setSettingsScalePercent(80);
        Control.setSettingsScalePercent(25);
        Control.flushSettings(5000);
        load.invoke(null,app);
        if(Control.uiScalePercent()!=50||Control.settingsScalePercent()!=80||
            !"80".equals(Control.exportSettings().getProperty("settingsScalePercent")))
            throw new AssertionError("Overlay and settings scales must persist separately");
        for(String value:new String[]{null,"25","75","121","bad"}){
            java.util.Properties prefs=new java.util.Properties();
            prefs.setProperty("uiScalePercent","75");
            if(value!=null)prefs.setProperty("settingsScalePercent",value);
            Control.setSettingsScalePercent(120);
            Control.importSettings(app,prefs,9.3);
            // Imports merge only keys in the backup. Old backups preserve the current choice.
            if(Control.settingsScalePercent()!=(value==null?120:100)||Control.uiScalePercent()!=75)
                throw new AssertionError("Old or invalid settings scale: "+value);
        }
        // Joystick radius: min/max/auto persist, and out-of-range or corrupt persisted values fall back to default (0 / overlay scale).
        for(int validRadius:new int[]{32,96,0}){
            java.util.Properties radiusProps=new java.util.Properties();
            radiusProps.setProperty("joystickRadius",String.valueOf(validRadius));
            Control.importSettings(app,radiusProps,9.3); Control.flushSettings(5000);
            if(Control.joystickRadius()!=validRadius)throw new AssertionError("Valid joystick radius failed to reload: "+validRadius);
        }
        for(String badRadius:new String[]{"-1","31","97","120","abc",""}){
            Control.setJoystickRadius(96); Control.flushSettings(5000);
            java.util.Properties badProps=new java.util.Properties();
            badProps.setProperty("joystickRadius",badRadius);
            Control.importSettings(app,badProps,9.3); Control.flushSettings(5000);
            if(Control.joystickRadius()!=0||!Control.joystickScalesWithUi()||Control.effectiveJoystickRadius()!=56)
                throw new AssertionError("Bad joystick radius did not fall back to default: "+badRadius);
        }
        Control.importSettings(app,new java.util.Properties(),100);
        if(Control.engine.speedKmh!=100)throw new AssertionError("Custom speed lost on import");
        for(double preset:new double[]{0,9.3,16,30,0}){
            if(Control.cycleWalkSpeed()!=preset)throw new AssertionError("Unexpected quick speed, expected "+preset);
        }
        Control.setDarkTheme(false); Control.flushSettings(5000);
        Object original=writer.get(null);
        writer.set(null,new SettingsWriter(Runnable::run,p->{throw new IOException("disk unavailable");},e->{}));
        try {
            Control.setDarkTheme(true);
            load.invoke(null,app);
            if(!Control.darkTheme())throw new AssertionError("Failed save allowed stale settings reload");
        } finally { writer.set(null,original); }
        System.out.println("PASS: export/import ordering, migration, evolve-transfer corrupt-config fail-safe and failed-save reload isolation");
    }
}
