package dev.pgrazor;

import android.os.Handler;
import android.os.SystemClock;

/**
 * Exercises the real {@link AutoRaid} controller against the narrow boundary
 * shells under {@code auto_raid_stubs/} (Android handler/clock and a flat JSON
 * parser). {@link AutoRaidPreferences} and {@link MotionEngine} are the real
 * classes, compiled unmodified.
 *
 * <p>The controller keeps its lifecycle state private, so tests observe it
 * through {@link AutoRaid#config()} (which carries the session token and the
 * frozen settings), {@link AutoRaid#status()}, {@link AutoRaid#running()}, the
 * deferred main-thread runnables queued on the {@code Handler} shell, and the
 * side effects recorded on the {@code Control} shell (walks, teleports, saves,
 * events, VGP state, and the engine itself).
 */
public final class AutoRaidControllerTest {
    private static int checks, setups;

    /** A deferred assertion body that may throw the controller's checked exceptions. */
    private interface Action { void run() throws Exception; }

    private static void require(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static void requireThrows(Action action, String needle, String what) {
        checks++;
        try {
            action.run();
        } catch (Throwable thrown) {
            String message = thrown.getMessage() == null ? "" : thrown.getMessage();
            if (!message.contains(needle))
                throw new AssertionError(what + ": wrong message \"" + message + "\" (wanted \"" + needle + "\")");
            return;
        }
        throw new AssertionError(what + ": expected an exception containing \"" + needle + "\"");
    }

    /** Default, valid, launchable preferences (free pass on, teleport mode). */
    private static AutoRaidPreferences prefs() {
        return new AutoRaidPreferences();
    }

    /** Clean controller + shell state for an independent scenario. */
    private static void setup() {
        AutoRaid.reset();
        // Raid logs tell runs apart by their start millisecond, and two cases can start within the same one.
        Control.logDirectory = new java.io.File("case-" + ++setups);
        if (!Control.logDirectory.mkdir()) throw new AssertionError("log directory not created");
        Control.engine = new MotionEngine();
        Control.ready = true;
        Control.battle = 1;
        Control.gameRoute = false;
        Control.planning = false;
        Control.walkUnavailable = false;
        Control.vgp = true;
        Control.saves = Control.walks = Control.teleports = Control.events = 0;
        Control.lastEvent = "";
        OneShotAutomation.active = false;
        GiftBatchSettings.active = false;
        BatchEvolutionSettings.active = false;
        ShundoSniper.active = false;
        GymAutomationSettings.active = false;
        SystemClock.now = 100000;
        Cooldown.remaining = 0;
        Handler.queue.clear();
    }

    /** The private session token, read back from {@link AutoRaid#config()}. */
    private static long token() {
        String config = AutoRaid.config();
        if (config == null) throw new AssertionError("expected an active session");
        return Long.parseLong(config.split("\\|")[1]);
    }

    private static String[] config() {
        String config = AutoRaid.config();
        if (config == null) throw new AssertionError("expected an active session");
        return config.split("\\|");
    }

    // Numbers are emitted as bare tokens and coordinates via Double.toString so the
    // boundary JSON shell parses them and no locale turns a decimal point into a comma.
    private static String travelEvent(long token, long serial, double lat, double lon) {
        return "{\"token\":" + token + ",\"phase\":\"travel\",\"travel\":" + serial
            + ",\"latitude\":" + Double.toString(lat) + ",\"longitude\":" + Double.toString(lon) + "}";
    }

    private static String phaseEvent(long token, String phase) {
        return "{\"token\":" + token + ",\"phase\":\"" + phase + "\"}";
    }

    private static String phaseEvent(long token, String phase, int completed, String message) {
        return "{\"token\":" + token + ",\"phase\":\"" + phase + "\",\"completed\":" + completed
            + ",\"message\":\"" + message + "\"}";
    }

    /** Readiness, battle-option, competition, and busy-movement refusals at start(). */
    private static void testStartPreflight() {
        setup();
        Control.ready = false;
        requireThrows(() -> AutoRaid.start(prefs()), "ready", "start refused when game/location not ready");
        require(!AutoRaid.running(), "no session after not-ready refusal");
        Control.ready = true;

        Control.battle = 0;
        AutoRaid.start(prefs(), false);
        require(AutoRaid.battleOptions() == 3, "multi-account session supplies both raid attacks");
        AutoRaid.stop();
        require(AutoRaid.battleOptions() == 3, "current raid keeps its attacks while stopping");
        AutoRaid.publish(phaseEvent(token(), "stopped"));
        require(AutoRaid.battleOptions() == 0 && Control.battle == 0, "session releases both attacks");

        OneShotAutomation.active = true;
        requireThrows(() -> AutoRaid.start(prefs()), "current automation", "start refused with one-shot running");
        OneShotAutomation.active = false;

        GymAutomationSettings.active = true;
        requireThrows(() -> AutoRaid.start(prefs()), "current automation", "start refused with gym automation running");
        GymAutomationSettings.active = false;

        Control.gameRoute = true;
        requireThrows(() -> AutoRaid.start(prefs()), "walk or Route", "start refused during a game Route");
        Control.gameRoute = false;

        Control.engine.walkRoute(new double[][]{{10.0, 10.0}});
        require(Control.engine.walking, "engine walking precondition");
        requireThrows(() -> AutoRaid.start(prefs()), "walk or Route", "start refused while the engine walks");
        Control.engine = new MotionEngine();

        Control.planning = true;
        requireThrows(() -> AutoRaid.start(prefs()), "walk or Route", "start refused while planning");
        Control.planning = false;

        require(AutoRaid.config() == null, "no session survived the refusals");
        require(Control.saves == 0, "a refused start never persists settings");
        require(Control.vgp, "a refused start never disables VGP");
    }

    /** A clean start freezes a session copy; the caller's object and later edits can't reach it. */
    private static void testStartAndImmutableSession() {
        setup();
        AutoRaidPreferences caller = prefs();
        caller.tierMask = AutoRaidPreferences.TIER_FIVE_STAR; // 4
        caller.maxRaids = 7;
        caller.minPlayers = 2;
        caller.waitSeconds = 30;
        caller.walk = false;
        caller.premiumPass = true;
        caller.stopOnShiny = true;
        caller.bosses = "150,151";
        caller.bossLimits = "150:2";
        caller.goldenRazzBerry = true; // Golden preferred -> berry mode 706 frozen into the session
        AutoRaid.start(caller);

        require(AutoRaid.running(), "running after a clean start");
        require(Control.vgp, "start preserves the saved VGP preference; readiness gates pause it");
        require(Control.saves == 1, "start persists the chosen settings once");
        require(Control.events == 1, "start emits one session event");
        require(Control.lastEvent.equals("auto-raid-session"), "start event tag");

        String[] f = config();
        require(f[0].equals("R4"), "config header");
        require(f.length == 16, "R4 carries sixteen fields");
        require(f[15].equals("150:2"), "per-boss limits frozen into session");
        require(f[14].equals("0"), "no distance limit by default");
        require(f[2].equals("1"), "running flag in config");
        require(f[3].equals("4"), "tier mask frozen into session");
        require(f[4].equals("7"), "max raids frozen into session");
        require(f[5].equals("2"), "min players frozen into session");
        require(f[6].equals("30"), "wait seconds frozen into session");
        require(f[9].equals("1"), "premium pass frozen into session");
        require(f[10].equals("1"), "stop-on-shiny frozen into session");
        require(f[11].equals("150,151"), "boss list frozen into session");
        require(f[13].equals("706"), "Golden-preferred berry mode frozen into session");

        // Mutating the caller's object must not reach the frozen session.
        caller.maxRaids = 99;
        caller.bosses = "1";
        require(config()[4].equals("7"), "caller mutation cannot change a running session");

        // Reconfiguring mid-session is rejected outright.
        requireThrows(() -> AutoRaid.configure(prefs()), "Stop Auto-Raid", "configure blocked while running");

        require(AutoRaid.status().contains("0/7 raids"), "status reports completion over the frozen max");
    }

    /** An event carrying a stale token is ignored silently, with no diagnostic and no state change. */
    private static void testStaleToken() {
        setup();
        AutoRaid.start(prefs());
        long tok = token();
        int eventsBefore = Control.events;

        AutoRaid.publish(travelEvent(tok + 999, 1, 10.0, 20.0));

        require(Control.events == eventsBefore, "a stale-token event produces no diagnostic");
        require(Handler.queue.isEmpty(), "a stale-token travel posts nothing");
        require(AutoRaid.running(), "a stale-token event leaves the session running");
        require(AutoRaid.status().startsWith("Checking raid support"), "a stale-token event leaves the status untouched");
    }

    /** Equal or older travel serials never re-issue a move; they still feed the watchdog. */
    private static void testDuplicateTravel() {
        setup();
        AutoRaidPreferences p = prefs();
        p.walk = false; // teleport mode
        AutoRaid.start(p);
        long tok = token();

        AutoRaid.publish(travelEvent(tok, 3, 10.0, 20.0));
        require(Handler.queue.size() == 1, "fresh travel serial posts a move");
        Handler.drain();
        require(Control.teleports == 1, "fresh travel serial teleports once");

        AutoRaid.publish(travelEvent(tok, 3, 30.0, 40.0));
        require(Handler.queue.isEmpty(), "an equal travel serial posts nothing");
        AutoRaid.publish(travelEvent(tok, 2, 50.0, 60.0));
        require(Handler.queue.isEmpty(), "an older travel serial posts nothing");
        require(Control.teleports == 1, "duplicate travel serials never teleport again");
        require(AutoRaid.running(), "duplicate travel keeps the session alive");
    }

    /** A move posted before stop() is a no-op once it runs: the session is no longer running. */
    private static void testQueuedTravelAfterStop() {
        setup();
        AutoRaidPreferences p = prefs();
        p.walk = false;
        AutoRaid.start(p);
        long tok = token();

        AutoRaid.publish(travelEvent(tok, 5, 11.0, 22.0));
        require(Handler.queue.size() == 1, "travel queued before stop");
        AutoRaid.stop();
        Handler.drain();

        require(Control.teleports == 0, "a travel queued before stop never moves");
        require(AutoRaid.running(), "stop() leaves the session in a stopping state until acknowledged");
        require(AutoRaid.status().startsWith("Stopping"), "stop() status");
    }

    /** A move posted before reset() is a no-op: reset() rotates the token the runnable checks. */
    private static void testQueuedTravelAfterReset() {
        setup();
        AutoRaidPreferences p = prefs();
        p.walk = false;
        AutoRaid.start(p);
        long tok = token();

        AutoRaid.publish(travelEvent(tok, 5, 11.0, 22.0));
        require(Handler.queue.size() == 1, "travel queued before reset");
        AutoRaid.reset();
        Handler.drain();

        require(Control.teleports == 0, "a travel queued before reset never moves");
        require(!AutoRaid.running(), "reset() ends the session");
        require(AutoRaid.config() == null, "reset() clears the session so config() is null");
    }

    /** A done/stopped/error phase while stopping acknowledges the stop and clears the session. */
    private static void testStopAck() {
        setup();
        AutoRaidPreferences p = prefs();
        p.walk = false;
        AutoRaid.start(p);
        long tok = token();

        AutoRaid.stop();
        require(AutoRaid.running(), "running() stays true across the stopping window");

        AutoRaid.publish(phaseEvent(tok, "stopped", 2, "Stopped by controller"));

        require(!AutoRaid.running(), "a stop acknowledgement ends the session");
        require(AutoRaid.config() == null, "config() is null once stopping is acknowledged");
        require(AutoRaid.status().contains("2/5 raids"), "a stop acknowledgement records completed raids");
        require(AutoRaid.status().startsWith("Stopped by controller"), "a stop acknowledgement adopts its message");
    }

    /** No events for too long trips the watchdog on the next tick; the boundary is strict. */
    private static void testWatchdog() {
        setup();
        AutoRaid.start(prefs());

        SystemClock.now = 100000 + 45000; // exactly the limit, not past it
        AutoRaid.tick(false);
        require(AutoRaid.running(), "the watchdog tolerates a silence of exactly its limit");

        SystemClock.now = 100000 + 45001;
        AutoRaid.tick(false);
        require(!AutoRaid.running(), "the watchdog stops a session gone silent past its limit");
        require(AutoRaid.status().contains("stopped responding"), "the watchdog explains why it stopped");
    }

    /** Manual movement during a session hands control back to the user and begins stopping. */
    private static void testManualMovement() {
        setup();
        AutoRaid.start(prefs());

        AutoRaid.tick(true);

        require(AutoRaid.running(), "manual movement enters the stopping state");
        require(AutoRaid.status().startsWith("Stopping: movement changed"), "manual movement explains the stop");
    }

    /** Walk-mode travel starts a real planned route and captures its ownership token. */
    private static void testNormalRouteArrival() {
        setup();
        AutoRaidPreferences p = prefs();
        p.walk = true;
        AutoRaid.start(p);
        long tok = token();

        AutoRaid.publish(travelEvent(tok, 1, 40.0, -70.0));
        require(Handler.queue.size() == 1, "walk-mode travel posts a move");
        Handler.drain();

        require(Control.walks == 1, "walk-mode travel starts a walk route");
        require(Control.teleports == 0, "walk-mode travel never teleports");
        require(Control.engine.walking, "the engine is walking after a walk-mode travel");
        require(Control.engine.routeGeneration() != 0, "the engine owns a live route generation");

        AutoRaid.tick(false);
        require("1".equals(config()[2]), "an unchanged route keeps the session running");
        Control.engine.enabled = true;
        Control.engine.position(40.0, -70.0);
        Control.engine.step(.25);
        require(!Control.engine.walking, "the real engine completed the route");
        AutoRaid.tick(false);
        require("1".equals(config()[2]), "arriving at the raid does not cancel the session");
    }

    /** Giving up on a raid ends the walk to it, also one still waiting to start, and the next raid is walked to. */
    private static void testAbandonedRaidStopsWalk() {
        setup();
        AutoRaidPreferences p = prefs();
        p.walk = true;
        AutoRaid.start(p);
        long tok = token();

        AutoRaid.publish(travelEvent(tok, 1, 40.0, -70.0));
        Handler.drain();
        require(Control.engine.walking, "walking to the first raid");
        AutoRaid.publish(phaseEvent(tok, "leaving"));
        require(!Control.engine.walking, "giving up on a raid stops the walk to it");
        AutoRaid.tick(false);
        require("1".equals(config()[2]), "our own stop is not taken for manual movement");

        AutoRaid.publish(travelEvent(tok, 2, 41.0, -71.0));
        AutoRaid.publish(phaseEvent(tok, "leaving"));
        Handler.drain();
        require(!Control.engine.walking, "a walk given up before it started never starts");

        AutoRaid.publish(travelEvent(tok, 3, 42.0, -72.0));
        Handler.drain();
        require(Control.engine.walking && Control.walks == 2, "the next raid is walked to");
        AutoRaid.tick(false);
        require("1".equals(config()[2]), "the session carries on");
    }

    /** If something replaces our route, the next tick sees the changed generation and stops. */
    private static void testReplacedRoute() {
        setup();
        AutoRaidPreferences p = prefs();
        p.walk = true;
        AutoRaid.start(p);
        long tok = token();

        AutoRaid.publish(travelEvent(tok, 1, 40.0, -70.0));
        Handler.drain();
        require(Control.engine.walking, "walking before the route is replaced");

        // An external walk replaces ours and bumps the engine's route generation.
        Control.engine.walkRoute(new double[][]{{10.0, 10.0}});

        AutoRaid.tick(false);
        require(AutoRaid.running(), "a replaced route enters the stopping state");
        require(AutoRaid.status().startsWith("Stopping: movement changed"), "a replaced route explains the stop");
    }

    private static void testCooldownAndManualTeleport() {
        setup(); AutoRaid.start(prefs());
        require("0".equals(config()[13]),"default session sends no berry");
        Cooldown.remaining=12345;
        require("12345".equals(config()[12]),"current cooldown travels with command");
        Cooldown.remaining=Long.MAX_VALUE;
        require("7200000".equals(config()[12]),"cooldown bounded on wire");
        AutoRaid.publish(travelEvent(token(),1,10,20)); Handler.drain();
        AutoRaid.tick(false);
        require("1".equals(config()[2]),"owned teleport keeps session active");
        Control.teleport(30,40); AutoRaid.tick(false);
        require("0".equals(config()[2]),"manual teleport cancels even without an owned walk");
    }

    private static void testInvalidTravelDoesNotConsumeSerial() {
        setup(); AutoRaid.start(prefs()); long tok=token();
        AutoRaid.publish(travelEvent(tok,1,91,20));
        require(Handler.queue.isEmpty(),"invalid coordinates cannot move");
        AutoRaid.publish(travelEvent(tok,1,10,20)); Handler.drain();
        require(Control.teleports==1,"corrected travel can reuse rejected serial");
        SystemClock.now+=45001;
        AutoRaid.publish(travelEvent(tok,2,91,20)); AutoRaid.tick(false);
        require(!AutoRaid.running(),"invalid traffic cannot keep watchdog alive");
    }

    private static void pollRun() { SystemClock.now+=1100; MultiAccount.tick(); }

    private static void testTrainerTeams() {
        setup();
        AccountSwitcher.account="first";
        MultiAccount.Kind raid=MultiAccount.Kind.RAID, gym=MultiAccount.Kind.GYM;
        int[] starts={0};
        for(MultiAccount.Kind k:new MultiAccount.Kind[]{raid,gym}){
            TrainerTeam t=TrainerTeam.begin(k,TrainerTeam.Mode.BLUE,()->starts[0]++);
            TrainerTeam.publish("stale|BLUE");pollRun();
            require(t.state==TrainerTeam.State.CHECK,"stale team response");
            TrainerTeam.publish(t.token+"|UNSET");pollRun();
            SystemClock.now+=300000;pollRun();
            require(t.state==TrainerTeam.State.CHOOSE,"must ask for single, no prompt timeout");
            t.choose(TrainerTeam.Mode.YELLOW);
            require(TrainerTeam.config().endsWith("|YELLOW"),"chosen team");
            pollRun();require(t.state==TrainerTeam.State.JOIN,"wait for confirmation");
            TrainerTeam.publish(t.token+"|YELLOW");pollRun();pollRun();
            require(TrainerTeam.pending()==null,"completed check");
        }
        require(starts[0]==2,"one confirmed start per automation");
        TrainerTeam t=TrainerTeam.begin(raid,TrainerTeam.Mode.ASK,()->starts[0]++);
        TrainerTeam.publish(t.token+"|UNSET");pollRun();AccountSwitcher.account="second";
        t.choose(TrainerTeam.Mode.RED);pollRun();
        require(TrainerTeam.config()==null&&starts[0]==2,"no assignment after account switch");
        AccountSwitcher.account="first";
        t=TrainerTeam.begin(gym,TrainerTeam.Mode.ASK,()->starts[0]++);
        SystemClock.now+=31000;pollRun();
        require(TrainerTeam.pending()==null&&starts[0]==2,"unknown team never starts or joins");
        MultiAccount.setSelected(raid,java.util.Arrays.asList("first","second"));
        MultiAccount.setSwitchedOn(raid,true);
        java.util.Properties p=new java.util.Properties();prefs().write(p);
        MultiAccount.setTeamMode(raid,TrainerTeam.Mode.SKIP);
        MultiAccount.start(raid,p);pollRun();
        TrainerTeam.publish(TrainerTeam.pending().token+"|UNSET");pollRun();pollRun();
        require(!AutoRaid.running()&&"second".equals(AccountSwitcher.target),"skip unassigned");
        MultiAccount.stop(raid);
        MultiAccount.setTeamMode(raid,TrainerTeam.Mode.BLUE);
        MultiAccount.start(raid,p);MultiAccount.setTeamMode(raid,TrainerTeam.Mode.ASK);pollRun();
        TrainerTeam.publish(TrainerTeam.pending().token+"|UNSET");pollRun();
        require(!AutoRaid.running()&&TrainerTeam.config().endsWith("|BLUE"),"frozen per-run choice");
        TrainerTeam.publish(TrainerTeam.pending().token+"|RED");pollRun();
        require(!AutoRaid.running()&&!MultiAccount.running(),"mismatched confirmation stops run");
        MultiAccount.start(raid,p);pollRun();
        t=TrainerTeam.pending();TrainerTeam.publish(t.token+"|UNSET");pollRun();
        require(t.state==TrainerTeam.State.CHOOSE,"multi ask");
        MultiAccount.stop(raid);t.choose(TrainerTeam.Mode.BLUE);
        require(TrainerTeam.config()==null&&!AutoRaid.running(),"stop invalidates picker");
        MultiAccount.setSelected(gym,java.util.Arrays.asList("first","second"));
        MultiAccount.setSwitchedOn(gym,true);
        MultiAccount.setTeamMode(gym,TrainerTeam.Mode.RED);
        require(MultiAccount.teamMode(raid)==TrainerTeam.Mode.ASK,"separate choices");
        p.setProperty("maxGyms","2");
        MultiAccount.start(gym,p);pollRun();
        t=TrainerTeam.pending();TrainerTeam.publish(t.token+"|UNSET");pollRun();
        require(TrainerTeam.config().endsWith("|RED")&&!AutoGym.active,"wait for gym join");
        TrainerTeam.publish(t.token+"|ERROR|team join declined");pollRun();
        require(!MultiAccount.running()&&AutoGym.starts==0,"rejected join never starts gym");
        MultiAccount.start(gym,p);pollRun();
        t=TrainerTeam.pending();TrainerTeam.publish(t.token+"|UNSET");pollRun();
        TrainerTeam.publish(t.token+"|RED");pollRun();pollRun();
        require(AutoGym.active&&AutoGym.starts==1,"confirmed gym starts once");
        MultiAccount.stop(gym);
        MultiAccount.start(gym,p);pollRun();
        t=TrainerTeam.pending();TrainerTeam.publish(t.token+"|BLUE");pollRun();
        require(AutoGym.active&&TrainerTeam.config()==null&&AutoGym.starts==2,"existing gym team preserved");
        MultiAccount.stop(gym);
    }

    private static void testAccountRotation() throws Exception {
        MultiAccount.Kind raid=MultiAccount.Kind.RAID;
        MultiAccount.setSelected(raid,java.util.Arrays.asList("first","second"));
        MultiAccount.setSwitchedOn(raid,true);
        java.util.Properties p=new java.util.Properties();
        prefs().write(p);
        for(String outcome:new String[]{"unresolved","gym-return","unknown","reset","watchdog","caught","fled","lost","none","open"}) {
            setup();
            AccountSwitcher.switches=0;
            MultiAccount.start(raid,p);
            pollRun();
            require(!AutoRaid.running()&&TrainerTeam.config().endsWith("|READ"),"no raid before checking team");
            TrainerTeam.publish(TrainerTeam.pending().token+"|RED");pollRun();
            require(AutoRaid.running(),"first account started");
            long id=token();
            boolean gymReturn=outcome.equals("gym-return");
            AutoRaid.publish(phaseEvent(id,gymReturn?"battle":"catching"));
            if(gymReturn){
                AutoRaid.publish("{\"token\":"+id+",\"phase\":\"error\",\"outcome\":\"unresolved\",\"message\":\"Back at the raid gym without a result. No retry sent.\"}");
                require(!AutoRaid.running()&&!AutoRaid.rotationSafe(),"gym return needs review");
            } else if(outcome.equals("reset")){
                AutoRaid.reset();
            } else if(outcome.equals("watchdog")){
                SystemClock.now+=45001;
                AutoRaid.tick(false);
            } else {
                Control.encounter=outcome.equals("open");
                String result=Control.encounter?"caught":outcome;
                AutoRaid.publish("{\"token\":"+id+",\"phase\":\"error\",\"outcome\":\""+result+"\",\"message\":\"check game\"}");
            }
            pollRun();pollRun();
            if (java.util.Arrays.asList("caught","fled","lost","none").contains(outcome)) {
                require(AccountSwitcher.switches==1 && AccountSwitcher.target.equals("second"),"safe rotation "+outcome);
            } else {
                require(MultiAccount.raidPaused() && AccountSwitcher.switches==0,"held "+outcome);
                // Reload from the same preferences as after a cold start.
                java.lang.reflect.Field loaded=MultiAccount.class.getDeclaredField("loaded");
                loaded.setAccessible(true);loaded.setBoolean(null,false);
                AutoRaid.reset();SystemClock.now+=600000;pollRun();
                require(MultiAccount.raidPaused() && !AutoRaid.running() && AccountSwitcher.switches==0,"persisted hold");
                java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                try(java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(bytes)){
                    MultiAccount.lastRaidLog().addTo(zip);
                }
                try(java.util.zip.ZipInputStream zip=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))){
                    require(zip.getNextEntry().getName().equals("multi-raid/account-1.txt"),"history for first account");
                    String history=new String(zip.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                    require(history.contains(gymReturn?"battle":"catching") && history.contains("manual review"),"history survives a restart");
                    if(gymReturn) require(history.contains("Back at the raid gym"),"gym return reason retained");
                    require(zip.getNextEntry()==null,"no entries for unvisited accounts");
                }
                Control.encounter=true;
                requireThrows(MultiAccount::continueAfterRaid,"map","no switch while encounter open");
                Control.encounter=false;Control.map=false;
                requireThrows(MultiAccount::continueAfterRaid,"map","no switch until map returns");
                Control.map=true;
                if (outcome.equals("watchdog")) {
                    MultiAccount.stop(raid);pollRun();
                    require(!MultiAccount.running() && AccountSwitcher.switches==0,"stop leaves account in place");
                    continue;
                }
                AccountSwitcher.account="second";
                requireThrows(MultiAccount::continueAfterRaid,"map","no switch from another account");
                AccountSwitcher.account="first";
                MultiAccount.continueAfterRaid();pollRun();
                require(AccountSwitcher.switches==1 && AccountSwitcher.target.equals("second"),"manual continuation");
            }
            MultiAccount.stop(raid);
        }
    }

    private static void testAccountLimits() {
        java.util.Properties p=new java.util.Properties();
        p.setProperty("cap.first","2");
        for(MultiAccount.Kind kind:new MultiAccount.Kind[]{MultiAccount.Kind.GYM,MultiAccount.Kind.ROCKET,MultiAccount.Kind.MAX}){
            String key=kind==MultiAccount.Kind.GYM?"autoGymMaxGyms":kind==MultiAccount.Kind.MAX?"autoMaxMaxBattles":"autoRocketMaxBattles";
            p.setProperty(key,"5");
            require(MultiAccount.limited(kind,p,"second").getProperty(key).equals("5"),"uncapped account uses common limit");
            require(MultiAccount.limited(kind,p,"first").getProperty(key).equals("2"),"trainer limit "+kind);
        }
        p.setProperty("autoRaidMaxRaids","1");
        require(MultiAccount.limited(MultiAccount.Kind.RAID,p,"first").getProperty("autoRaidMaxRaids").equals("1"),"personal cap never raises the shared limit");
        p.setProperty("autoRaidMaxRaids","5");
        require(MultiAccount.limited(MultiAccount.Kind.RAID,new java.util.Properties(p),"first").getProperty("autoRaidMaxRaids").equals("2"),"raid limit");
        require(p.getProperty("autoRaidMaxRaids").equals("5"),"shared raid count preserved");
        p.setProperty("cap.first","0");
        requireThrows(()->MultiAccount.limited(MultiAccount.Kind.GYM,p,"first"),"account limits","invalid limit cannot start");
    }

    private static void testBirdRotation() {
        setup();
        MultiAccount.Kind daily=MultiAccount.Kind.DAILIES;
        MultiAccount.setSelected(daily,java.util.Arrays.asList("first","second"));
        MultiAccount.setSwitchedOn(daily,true);
        AccountSwitcher.switches=0;
        Control.birdAuto=true;
        EzDailies.selectedMeters=250;
        require("-1".equals(MultiAccount.dailies(256).getProperty("incenseHeading")),"default follows current heading");
        EzDailies.selectedHeading=137;
        require("false".equals(MultiAccount.dailies(8).getProperty("ezIncludeMaxMegas")),"default excludes Max Level Megas");
        require("false".equals(MultiAccount.dailies(8).getProperty("ezBuddyBattle")),"default excludes background buddy battle");
        require("false".equals(MultiAccount.dailies(8).getProperty("ezLeaderFast")),"default excludes fast leader training");
        require("1".equals(MultiAccount.dailies(128).getProperty("ezLeaderBattles")),"default trains once");
        EzDailies.selectedMax=true;
        EzDailies.selectedBattle=true;
        EzDailies.selectedLeaderFast=true;
        EzDailies.selectedLeaderBattles=5;
        MultiAccount.start(daily,MultiAccount.dailies(256 | 128 | 16 | 8));
        EzDailies.selectedLeaderBattles=2;
        EzDailies.selectedMax=false;
        EzDailies.selectedBattle=false;
        EzDailies.selectedLeaderFast=false;
        EzDailies.selectedMeters=0;
        EzDailies.selectedHeading=270;
        EzDailies.selectedRoutes=false;
        Control.birdAuto=false;
        pollRun();
        require(EzDailies.active&&EzDailies.birds,"bird setting belongs to the run");
        require(EzDailies.runMeters==250,"pass walking limit belongs to the run");
        require(EzDailies.runHeading==137,"incense heading belongs to the run");
        require(EzDailies.runRoutes,"incense Route choice belongs to the run");
        require(EzDailies.runMax,"Max Level Megas option belongs to the run");
        require(EzDailies.runBattle,"background buddy battle option belongs to the run");
        require(EzDailies.runLeaderFast,"fast leader training option belongs to the run");
        require(EzDailies.runLeaderBattles==5,"leader battle count belongs to the run");
        pollRun();
        require(AccountSwitcher.switches==0,"no account switch while Auto Throw owns the walk");
        EzDailies.active=false;OneShotAutomation.bird=true;
        pollRun();pollRun();
        require(AccountSwitcher.switches==0,"manual bird blocks rotation");
        OneShotAutomation.bird=false;pollRun();pollRun();
        require(AccountSwitcher.switches==1&&AccountSwitcher.target.equals("second"),"rotate after map returns");
        EzDailies.runHeading=-1;
        EzDailies.runLeaderBattles=0;
        EzDailies.runRoutes=false;
        AccountSwitcher.account="second";AccountSwitcher.target="";EzDailies.birds=false;EzDailies.runMeters=0;EzDailies.runMax=false;EzDailies.runBattle=false;EzDailies.runLeaderFast=false;
        pollRun();pollRun();
        require(EzDailies.active&&EzDailies.birds&&!Control.birdAuto,"second account inherits run choice only");
        require(EzDailies.runMeters==250&&EzDailies.selectedMeters==0,"same walking limit without changing account settings");
        require(EzDailies.runHeading==137&&EzDailies.incenseHeading()==270,"same heading without changing account settings");
        require(EzDailies.runRoutes&&!EzDailies.incenseRoutes(),"same Route choice without changing account settings");
        require(EzDailies.runMax&&!EzDailies.selectedMax,"second account keeps its own Mega preference");
        require(EzDailies.runBattle&&!EzDailies.selectedBattle,"second account keeps its own buddy battle preference");
        require(EzDailies.runLeaderFast&&!EzDailies.selectedLeaderFast,"second account keeps its own leader training preference");
        require(EzDailies.runLeaderBattles==5&&EzDailies.leaderBattles()==2,"second account keeps its own battle count preference");
        MultiAccount.stop(daily);
    }

    public static void main(String[] args) throws Exception {
        testStartPreflight();
        testStartAndImmutableSession();
        testStaleToken();
        testDuplicateTravel();
        testQueuedTravelAfterStop();
        testQueuedTravelAfterReset();
        testStopAck();
        testWatchdog();
        testManualMovement();
        testNormalRouteArrival();
        testAbandonedRaidStopsWalk();
        testReplacedRoute();
        testCooldownAndManualTeleport();
        testInvalidTravelDoesNotConsumeSerial();
        testTrainerTeams();
        testAccountRotation();
        testAccountLimits();
        testBirdRotation();
        System.out.println("PASS AutoRaid: " + checks + " checks");
    }
}
