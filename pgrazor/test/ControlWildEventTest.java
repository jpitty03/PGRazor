package dev.pgrazor;

/** Actual Control wire construction; EventSettings persistence has its own fixture. */
public final class ControlWildEventTest {
    private static void check(boolean value) { if (!value) throw new AssertionError("Go Wild wire mismatch"); }
    public static void main(String[] args) throws Exception {
        java.lang.reflect.Field host=Control.class.getDeclaredField("hostApplication");host.setAccessible(true);
        dev.pgrazor.events.EventSettings.vgpSafari=true;
        dev.pgrazor.events.EventSettings.autoSafari=true;
        check(Control.smartCatchConfig().split(";",-1)[14].equals("0"));
        check(Control.catchChanceConfig().endsWith("|0|1|0|0|0|1")); // onMap off, Catch preview on, Block non-shiny, Area catch and Area spin off, Show rewards on by default
        host.set(null,new android.app.Application());
        for(int mask=0;mask<4;mask++) {
            dev.pgrazor.events.EventSettings.vgpSafari=(mask&1)!=0;
            dev.pgrazor.events.EventSettings.autoSafari=(mask&2)!=0;
            String[] smart=Control.smartCatchConfig().split(";",-1);
            String[] manual=Control.catchChanceConfig().split("\\|",-1);
            check(smart.length==21&&smart[0].equals("12")&&smart[20].equals("3")&&smart[1].equals("1")&&smart[15].equals("0")&&smart[16].equals("0")&&smart[17].equals("0"));
            check(smart[14].equals((mask&1)!=0?"1":"0"));
            check(smart[18].equals("1")&&smart[19].equals("1"));
            check(manual.length==14&&manual[0].equals("C9")&&manual[2].equals("0")&&manual[10].equals("0")&&manual[11].equals("0")&&manual[12].equals("0")&&manual[13].equals("1"));
            check(manual[5].equals((mask&2)!=0?"1":"0"));
        }
        check(!Control.autoThrow()&&!Control.autoThrowOnMap());
        java.util.Properties split=new java.util.Properties();split.setProperty("smartCatchPremium","true");split.setProperty("smartCatchPremiumIv","false");
        SmartCatchSettings.read(split);
        String[] independent=Control.smartCatchConfig().split(";",-1);
        check(independent[4].equals("1")&&independent[18].equals("0"));
        split.setProperty("smartCatchPremium","false");split.setProperty("smartCatchPremiumIv","true");SmartCatchSettings.read(split);
        independent=Control.smartCatchConfig().split(";",-1);
        check(independent[4].equals("0")&&independent[18].equals("1"));
        split.setProperty("smartCatchPremiumRare","false");SmartCatchSettings.read(split);
        check(Control.smartCatchConfig().split(";",-1)[19].equals("0"));
        split.setProperty("smartCatchMaxBall","2");SmartCatchSettings.read(split);
        check(Control.smartCatchConfig().split(";",-1)[20].equals("2")); // Highest ball
        SmartCatchSettings.read(new java.util.Properties());
        Control.setQuickMenuVisible(1,false);Control.setQuickMenuVisible(8192,false);Control.setQuickMenuVisible(16384,false);
        check(Control.quickMenuHidden()==24577);
        Control.setQuickMenuVisible(8192,true);check(Control.quickMenuHidden()==16385);
        Control.setQuickMenuVisible(524288,false);check(Control.quickMenuHidden()==540673);Control.setQuickMenuVisible(524288,true);
        Control.setQuickMenuVisible(262144,false);check(Control.quickMenuHidden()==278529);Control.setQuickMenuVisible(262144,true);
        Control.setQuickMenuVisible(131072,false);check(Control.quickMenuHidden()==147457);Control.setQuickMenuVisible(131072,true);
        Control.setQuickMenuVisible(65536,false);check(Control.quickMenuHidden()==81921);Control.setQuickMenuVisible(65536,true);
        Control.setQuickMenuVisible(1,true);Control.setQuickMenuVisible(16384,true);check(Control.quickMenuHidden()==0);
        check(Control.transferKeepIvConfig().equals("K1|90"));
        Control.setTransferKeepLevel(30);check(Control.transferKeepIvConfig().equals("K2|90|30"));
        Control.setTransferKeepLevel(51);check(Control.transferKeepLevel()==30);
        Control.setTransferKeepLevel(0);check(Control.transferKeepIvConfig().equals("K1|90"));
        check(Control.evolveTransferConfig().startsWith("2|0|0|1|0|"));
        Control.setEvolveTransferMaxCandy(25);check(Control.evolveTransferConfig().startsWith("2|0|0|1|25|"));
        Control.setEvolveTransferMaxCandy(30);check(Control.evolveTransferMaxCandy()==25);
        Control.setEvolveTransferMaxCandy(0);
        int[] defaultOrder={0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19};
        check(java.util.Arrays.equals(Control.quickMenuOrder(),defaultOrder));
        Control.setQuickMenuOrder(new int[]{14,3,3,99,-1,0});
        check(java.util.Arrays.equals(Control.quickMenuOrder(),new int[]{14,3,0,1,2,4,5,6,7,8,9,10,11,12,13,15,16,17,18,19}));
        check(java.util.Arrays.equals(Control.parseQuickMenuOrder("2, x,2,1"),new int[]{2,1,0,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19}));
        Control.setQuickMenuOrder(null);check(java.util.Arrays.equals(Control.quickMenuOrder(),defaultOrder));
        check(Control.quickMenuExpandedCategory()==-1);
        Control.setQuickMenuExpandedCategory(3);check(Control.quickMenuExpandedCategory()==3);
        Control.setQuickMenuExpandedCategory(4);check(Control.quickMenuExpandedCategory()==3);
        Control.setQuickMenuExpandedCategory(-1);check(Control.quickMenuExpandedCategory()==-1);
        Control.setQuickMenuScalePercent(130);check(Control.quickMenuScalePercent()==130);
        Control.setQuickMenuScalePercent(110);check(Control.quickMenuScalePercent()==130);
        Control.setQuickMenuScalePercent(100);check(Control.quickMenuScalePercent()==100);
        Control.setQuickMenuOpacityPercent(60);check(Control.quickMenuOpacityPercent()==60);
        Control.setQuickMenuOpacityPercent(55);check(Control.quickMenuOpacityPercent()==60);
        Control.setQuickMenuOpacityPercent(100);check(Control.quickMenuOpacityPercent()==100);
        Control.setHudStatsVisibleMask(0);check(Control.hudStatsVisibleMask()==0);
        Control.setHudStatsVisibleMask(128);check(Control.hudStatsVisibleMask()==0);
        Control.setHudStatsVisibleMask((1<<Control.HUD_STATS_METRIC_COUNT)-1);
        check(!Control.hudStatsExpanded());
        Control.setHudStatsExpanded(true);check(Control.hudStatsExpanded());
        Control.setHudStatsExpanded(false);check(!Control.hudStatsExpanded());
        Control.setHudStatsExpanded(true);check(Control.hudStatsExpanded());
        Control.setAutoThrowOnMap(true);
        String[] wire=Control.catchChanceConfig().split("\\|",-1);
        check(wire[6].equals("0")&&wire[8].equals("1")); // The child never enables its parent.
        Control.setAutoThrow(true);
        wire=Control.catchChanceConfig().split("\\|",-1);
        check(wire[6].equals("1")&&wire[8].equals("1"));
        Control.setAutoThrow(false);
        check(Control.autoThrowOnMap()); // Preserve preference while parent is off.
        Control.setAreaCatch(50);check(Control.catchChanceConfig().endsWith("|50|0|1"));
        Control.setRadiusSpin(true);check(Control.catchChanceConfig().endsWith("|50|80|1"));Control.setShowRewards(false);check(Control.catchChanceConfig().endsWith("|50|80|0"));Control.setShowRewards(true);Control.setRadiusSpin(false);check(!Control.radiusSpin());
        Control.setAreaCatch(20);check(Control.areaCatch()==0&&Control.catchChanceConfig().endsWith("|0|0|1")); // only offered radii
        MapCatchStatus badge=new MapCatchStatus();
        badge.event("ready",0,100);check(badge.label(100).isEmpty());
        badge.event("tap",0,100);check(badge.label(100).equals("CATCH"));
        badge.event("catch-result",2,200);check(badge.label(200).equals("RETRY"));
        badge.event("throw",1,1400);check(badge.label(1400).equals("CATCH"));
        badge.event("caught",0,1600);check(badge.label(1700).equals("CAUGHT"));
        check(badge.label(3100).isEmpty());
        badge.event("tap",0,4000);badge.event("busy",0,23000);check(badge.label(24000).isEmpty());
        badge.event("throw",1,25000);badge.clear();check(badge.label(25000).isEmpty());
        badge.event("queued",0,30000);check(badge.label(30100).equals("WAIT")&&!badge.catching(30100));
        badge.event("tap",0,31000);check(badge.label(31000).equals("CATCH")&&badge.catching(31000));
        badge.event("gone",0,31500);check(!badge.catching(31600));
        badge.event("queued",0,40000);check(badge.label(48100).isEmpty()); // a lost event cannot leave WAIT up
        badge.event("tap",0,49000);badge.event("no-balls",0,49100);check(badge.label(51900).equals("NO BALLS")&&badge.label(52200).isEmpty()&&!badge.catching(49100));
        // Several catches at once: each finishes on its own, and quick catches are counted.
        badge.clear();for(String id:new String[]{"a","b","c"})badge.event(id,"tap",0,50000);
        badge.event("a","catch-result",1,50300);check(badge.label(50300).equals("CAUGHT")&&badge.catching(50300)&&badge.streak(50300)==1);
        badge.event("a","caught",0,50400);check(badge.label(51900).equals("CATCH"));
        badge.event("b","catch-result",1,52000);check(badge.label(52000).equals("×2"));
        badge.event("c","catch-result",2,52100);check(badge.label(52200).equals("×2")&&badge.catching(52200));
        badge.event("c","catch-result",1,53000);check(badge.label(53000).equals("×3")&&!badge.catching(53000));
        check(badge.label(55600).isEmpty()&&badge.streak(57001)==0);
        badge.event("d","catch-result",1,60000);check(badge.label(60000).equals("CAUGHT"));
        System.out.println("PASS Go Wild independent wire flags; base features remain off");
    }
}
