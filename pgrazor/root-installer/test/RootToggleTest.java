package dev.pgrazor.root;

import java.util.HashMap;
import java.util.Map;

/** Real state parser and command builder, with scripts exported for executable shell fixtures. */
public final class RootToggleTest {
    private static void check(boolean value) { if (!value) throw new AssertionError("Root toggle state"); }
    public static void main(String[] args) {
        if (args.length > 0) {
            switch(args[0]) {
                case "on": System.out.print(RootToggleCommand.command(true)); return;
                case "off": System.out.print(RootToggleCommand.command(false)); return;
                case "preserve": System.out.print(RootToggleCommand.preserveOffCommand()); return;
                case "probe": System.out.print(RootModuleState.PROBE); return;
                default: throw new AssertionError("Unknown command");
            }
        }
        Map<String,String> values = new HashMap<>();
        check(!RootModuleState.parse(values,true).canToggle());
        check(!RootModuleState.parse(values,true).isActive());
        values.put("MODPENDING","1");
        check(RootModuleState.parse(values,true).rebootNeeded);
        check(!RootModuleState.parse(values,true).canToggle());
        check(!RootModuleState.parse(values,true).isActive());
        values.put("MODVER","v0.2.5-root-fix1");
        check(RootModuleState.parse(values,true).label.contains("update and reboot once"));
        values.put("MODTOGGLE","1");
        check(RootModuleState.parse(values,true).canToggle());
        check(!RootModuleState.parse(values,false).canToggle());
        check(!RootModuleState.parse(values,true).isActive());
        values.put("MODLIVE","1");  // the pending update already runs from the live module
        check(!RootModuleState.parse(values,true).rebootNeeded);
        check(RootModuleState.parse(values,true).isActive());
        check(!RootModuleState.parse(values,true).label.contains("reboot"));
        values.remove("MODPENDING");
        check(!RootModuleState.parse(values,true).rebootNeeded);
        check(RootModuleState.parse(values,true).isActive());
        check(!RootModuleState.parse(values,true).liveApplied);  // stale marker without a staged update
        values.remove("MODLIVE");
        values.put("MODOFF","1");
        check(RootModuleState.parse(values,true).injectionOff);
        check(!RootModuleState.parse(values,true).isActive());
        check(RootModuleState.parse(values,true).label.contains("off (module stays installed)"));
        values.put("MODDISABLED","1"); check(!RootModuleState.parse(values,true).canToggle());
        check(!RootModuleState.parse(values,true).isActive());
        values.remove("MODDISABLED"); values.put("MODREMOVE","1");
        check(!RootModuleState.parse(values,true).canToggle());
        check(!RootModuleState.parse(values,true).isActive());
        check(RootModuleState.parse(values,true).rebootNeeded);
        check(RootToggleCommand.confirmed(false,"PGRAZOR_TOGGLE_OK=off\r\n"));
        check(!RootToggleCommand.confirmed(true,"PGRAZOR_TOGGLE_OK=off\n"));
        check(!RootToggleCommand.confirmed(false,"not PGRAZOR_TOGGLE_OK=off"));
        check(RootToggleCommand.injectionOffFromProbe("MODOFF=1\n"));
        check(!RootToggleCommand.injectionOffFromProbe("MODOFF=10\n"));
        check(RootToggleCommand.gameRunningFromProbe("MODOFF=0\nGAMERUNNING=1\r\n"));
        check(!RootToggleCommand.gameRunningFromProbe("GAMERUNNING=0\n"));
        check(!RootToggleCommand.gameRunningFromProbe("GAMERUNNING=10\n"));
        check(!RootToggleCommand.gameRunningFromProbe(null));
        check(RootModuleState.tileState(false, false, false) == 1 && "No root \u00b7 retry".equals(RootModuleState.tileSubtitle(false, false, false, false)));
        check(RootModuleState.tileState(true, false, true) == 0 && "Not installed".equals(RootModuleState.tileSubtitle(true, false, false, false)));
        check(RootModuleState.tileState(true, false, false) == 0 && "Unavailable".equals(RootModuleState.tileSubtitle(true, true, false, false)));
        check(RootModuleState.tileState(true, true, true) == 1 && "Off".equals(RootModuleState.tileSubtitle(true, true, true, true)));
        check(RootModuleState.tileState(true, true, false) == 2 && "On".equals(RootModuleState.tileSubtitle(true, true, true, false)));
        check(!RootModuleState.tileCacheValid(false, "bc:2", "bc:2", 1000L, 2000L));
        check(!RootModuleState.tileCacheValid(true, "", "", 1000L, 2000L));
        check(!RootModuleState.tileCacheValid(true, null, "bc:2", 1000L, 2000L));
        check(!RootModuleState.tileCacheValid(true, "bc:2", "bc:3", 1000L, 2000L));
        check(!RootModuleState.tileCacheValid(true, "id:abc", "id:def", 1000L, 2000L));
        check(RootModuleState.tileCacheValid(true, "id:abc", "id:abc", 1000L, 2000L));
        check(!RootModuleState.tileCacheValid(true, "bc:2", "bc:2", 0L, 2000L));
        check(!RootModuleState.tileCacheValid(true, "bc:2", "bc:2", 3000L, 2000L));
        check(!RootModuleState.tileCacheValid(true, "bc:2", "bc:2", 1000L, 1000L + RootModuleState.TILE_CACHE_MAX_AGE_MS + 1L));
        check(RootModuleState.tileCacheValid(true, "bc:2", "bc:2", 1000L, 1000L + RootModuleState.TILE_CACHE_MAX_AGE_MS));
        System.out.println("PASS root toggle state");
    }
}
