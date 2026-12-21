package dev.pgrazor;

import android.app.Application;
import android.os.SystemClock;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * Owns the VGP runtime-only state that must never persist: the guard reason, status text and the
 * on-screen target marker, plus the enable/cooldown-guard decision and the optional result
 * notification. Extracted from Control so this state has a single owner with explicit injected
 * dependencies.
 *
 * <p>The persistent VGP preferences (overlay, stop-on-cooldown, option mask) and the enabled/ready
 * flags stay as Control fields and are read/written through the accessors passed to the constructor,
 * so the runtime state lives in exactly one place and is never duplicated. The enabled/ready flags
 * remain at the Control bridge boundary, alongside its other feature readiness flags.
 *
 * <p>Locking: {@link #lock} serializes the compound enabled/target/guard decisions. The cooldown
 * clock is always read before the lock is taken, so the controller lock is never nested with
 * Cooldown's. The notification path and {@code saveSettings} run with no lock held. Turning VGP on
 * is refused while a live cooldown is guarded; a live cooldown can auto-resume when it clears.
 * Losing the foreground switches it off; it can optionally resume when foreground returns.
 */
final class VgpController {
    /** Serializes the compound enabled/target/guard decisions; never held across Cooldown. */
    private final Object lock = new Object();
    /** Sticky reason for the current VGP pause/refusal; takes priority over native status when set. */
    private volatile String guardReason = "";
    private static final String LEFT_FOREGROUND = "App left foreground; tap Autopilot to start";
    private static final String LEFT_FOREGROUND_RESUME = "Paused in background; will resume when the app returns";
    /** The foreground reason is only worth forcing into view when VGP was actually on. */
    private volatile boolean suspendedWhileOn;
    private volatile boolean cooldownResumePending, foregroundResumePending;
    private volatile String status = "Waiting for Autopilot support";
    private volatile float targetX, targetY;
    private volatile long targetAt;
    private volatile boolean targetSpin;
    private volatile Application application;
    /** Auto-off timer: minutes from switching on (0 off), and when it ends (elapsedRealtime; 0 none). */
    private volatile int timerMinutes;
    private volatile long offAt;
    private static final String TIMER_ENDED = "Timer ended; tap Autopilot to start";

    private final BooleanSupplier enabled;
    private final Consumer<Boolean> enabledWriter;
    private final BooleanSupplier overlay;
    private final Consumer<Boolean> overlayWriter;
    private final BooleanSupplier stopOnCooldown;
    private final Consumer<Boolean> stopWriter;
    private final BooleanSupplier autoResumeCooldown, resumeOnForeground;
    private final BooleanSupplier foreground;
    private final IntSupplier options;
    private final LongSupplier cooldownRemaining;
    private final Consumer<String> cooldownAction;
    private final BiConsumer<String,String> event;
    private final Runnable save;

    VgpController(BooleanSupplier enabled, Consumer<Boolean> enabledWriter,
                  BooleanSupplier overlay, Consumer<Boolean> overlayWriter,
                  BooleanSupplier stopOnCooldown, Consumer<Boolean> stopWriter,
                  BooleanSupplier autoResumeCooldown, BooleanSupplier resumeOnForeground,
                  BooleanSupplier foreground, IntSupplier options,
                  LongSupplier cooldownRemaining, Consumer<String> cooldownAction,
                  BiConsumer<String,String> event, Runnable save) {
        this.enabled = enabled; this.enabledWriter = enabledWriter;
        this.overlay = overlay; this.overlayWriter = overlayWriter;
        this.stopOnCooldown = stopOnCooldown; this.stopWriter = stopWriter;
        this.autoResumeCooldown = autoResumeCooldown; this.resumeOnForeground = resumeOnForeground;
        this.foreground = foreground; this.options = options;
        this.cooldownRemaining = cooldownRemaining; this.cooldownAction = cooldownAction;
        this.event = event; this.save = save;
    }

    void setApplication(Application app) { application = app; }

    /** The overlay toggle persists; turning it off also clears the runtime enable, target and guard. */
    void setOverlay(boolean value) {
        synchronized(lock) {
            overlayWriter.accept(value);
            if(!value){
                enabledWriter.accept(false);offAt=0;
                cooldownResumePending=false;foregroundResumePending=false;suspendedWhileOn=false;
            }
            targetAt=0;guardReason="";
        }
        save.run();
    }
    /**
     * VGP active state is runtime only (never persisted). Turning it on while the cooldown guard is
     * armed and a cooldown is live is refused with a visible reason; turning it off clears the guard.
     */
    void setEnabled(boolean value) {
        if(!value){synchronized(lock){enabledWriter.accept(false);targetAt=0;guardReason="";status="Off";offAt=0;cooldownResumePending=false;foregroundResumePending=false;suspendedWhileOn=false;}return;}
        // Read Cooldown before taking the lock so the two locks are never nested.
        boolean cooldownActive=stopOnCooldown.getAsBoolean()&&cooldownRemaining.getAsLong()>0;
        boolean refused=false,on=false;
        synchronized(lock){
            if(!overlay.getAsBoolean()||!foreground.getAsBoolean()){enabledWriter.accept(false);targetAt=0;offAt=0;}
            else if(cooldownActive){enabledWriter.accept(false);targetAt=0;offAt=0;cooldownResumePending=autoResumeCooldown.getAsBoolean();guardReason=cooldownRefusalReason();refused=true;}
            else{enabledWriter.accept(true);guardReason="";cooldownResumePending=false;foregroundResumePending=false;suspendedWhileOn=false;on=true;offAt=deadline(timerMinutes);}
        }
        if(refused)event.accept("vgp-cooldown-guard","Enable refused; cooldown active");
        else if(on)event.accept("vgp-enabled","ON; runtime only");
    }
    /**
     * Arms or disarms the optional cooldown safety. Arming it while VGP is already active and a
     * cooldown is live switches VGP off immediately; disarming clears any lingering guard reason.
     */
    void setStopOnCooldown(boolean value) {
        boolean cooldownActive=value&&cooldownRemaining.getAsLong()>0;
        boolean tripped=false;
        synchronized(lock){
            stopWriter.accept(value);
            if(!value){guardReason="";cooldownResumePending=false;}
            else if(enabled.getAsBoolean()&&cooldownActive){enabledWriter.accept(false);targetAt=0;offAt=0;cooldownResumePending=true;guardReason=cooldownReason();tripped=true;}
        }
        save.run();
        event.accept("vgp-stop-on-cooldown",value?(tripped?"ON; switched Autopilot off for active cooldown":"ON"):"OFF");
    }
    void setAutoResumeCooldown(boolean value) {
        synchronized(lock){
            if(value){
                if(guardReason.equals("Paused for active cooldown; tap Autopilot to resume once it clears")
                        ||guardReason.equals("Cooldown active; tap Autopilot after it clears"))cooldownResumePending=true;
                if(guardReason.equals("Paused for active cooldown; tap Autopilot to resume once it clears"))
                    guardReason="Paused for active cooldown; will restart when it clears";
                else if(guardReason.equals("Cooldown active; tap Autopilot after it clears"))
                    guardReason="Cooldown active; will restart when it clears";
            }else{
                cooldownResumePending=false;
                if(guardReason.equals("Paused for active cooldown; will restart when it clears"))
                    guardReason="Paused for active cooldown; tap Autopilot to resume once it clears";
                else if(guardReason.equals("Cooldown active; will restart when it clears"))
                    guardReason="Cooldown active; tap Autopilot after it clears";
            }
        }
    }
    void setResumeOnForeground(boolean value) {
        if(!value)synchronized(lock){foregroundResumePending=false;}
    }
    /**
     * A live guarded cooldown trips VGP off before the next request. When enabled in settings, a
     * VGP pause caused by that guard resumes once the cooldown clears and the app is foregrounded.
     * The auto-off timer is guarded first and wins over a pending cooldown resume.
     */
    void guardCooldown() {
        guardTimer();
        boolean wasEnabled=enabled.getAsBoolean();
        if(!(wasEnabled&&stopOnCooldown.getAsBoolean())&&!cooldownResumePending)return;
        long remaining=cooldownRemaining.getAsLong();
        boolean tripped=false,resumed=false;
        synchronized(lock){
            if(enabled.getAsBoolean()&&stopOnCooldown.getAsBoolean()&&remaining>0){
                enabledWriter.accept(false);targetAt=0;offAt=0;cooldownResumePending=true;guardReason=cooldownReason();tripped=true;
            }else if(cooldownResumePending&&autoResumeCooldown.getAsBoolean()&&!enabled.getAsBoolean()
                    &&overlay.getAsBoolean()&&foreground.getAsBoolean()&&remaining<=0&&offAt==0){
                enabledWriter.accept(true);cooldownResumePending=false;foregroundResumePending=false;suspendedWhileOn=false;guardReason="";offAt=deadline(timerMinutes);resumed=true;
            }
        }
        if(tripped)event.accept("vgp-cooldown-guard","Autopilot switched off; cooldown active");
        if(resumed)event.accept("vgp-cooldown-resume","Autopilot restarted after cooldown");
    }
    private String cooldownReason() {
        return autoResumeCooldown.getAsBoolean()
            ?"Paused for active cooldown; will restart when it clears"
            :"Paused for active cooldown; tap Autopilot to resume once it clears";
    }
    private String cooldownRefusalReason() {
        return autoResumeCooldown.getAsBoolean()
            ?"Cooldown active; will restart when it clears"
            :"Cooldown active; tap Autopilot after it clears";
    }
    /** Resume only an Autopilot that was running when the app left the foreground. */
    void resumeForeground() {
        if(!foregroundResumePending||!resumeOnForeground.getAsBoolean())return;
        long remaining=cooldownRemaining.getAsLong();
        boolean cooldownActive=stopOnCooldown.getAsBoolean()&&remaining>0;
        boolean resumed=false;
        synchronized(lock){
            if(!foregroundResumePending||!resumeOnForeground.getAsBoolean()||!foreground.getAsBoolean())return;
            foregroundResumePending=false;
            if(!overlay.getAsBoolean())return;
            if(cooldownActive){
                cooldownResumePending=autoResumeCooldown.getAsBoolean();
                guardReason=cooldownReason();
            }else{
                enabledWriter.accept(true);cooldownResumePending=false;suspendedWhileOn=false;guardReason="";offAt=deadline(timerMinutes);resumed=true;
            }
        }
        if(resumed)event.accept("vgp-foreground-resume","Autopilot restarted on foreground return");
    }
    private static long deadline(int minutes) { return minutes>0?SystemClock.elapsedRealtime()+minutes*60000L:0; }
    /** A new timer length restarts the countdown of a running Autopilot; 0 cancels it. */
    void setTimer(int minutes) {
        synchronized(lock) { timerMinutes=Math.max(0,minutes); offAt=enabled.getAsBoolean()?deadline(timerMinutes):0; }
    }
    /** The auto-off timer: switches Autopilot off once, with a reason that stays until it is turned on again. */
    void guardTimer() {
        long end=offAt;
        if(end<=0||SystemClock.elapsedRealtime()<end)return;
        boolean tripped=false;
        synchronized(lock){
            if(offAt>0&&SystemClock.elapsedRealtime()>=offAt){offAt=0;if(enabled.getAsBoolean()){enabledWriter.accept(false);targetAt=0;guardReason=TIMER_ENDED;cooldownResumePending=false;foregroundResumePending=false;tripped=true;}}
        }
        if(tripped)event.accept("vgp-timer","Autopilot switched off; timer ended");
    }
    /** Minutes left on the auto-off timer while it runs, else 0. */
    int timerMinutesLeft() {
        long end=offAt;if(end<=0||!enabled.getAsBoolean())return 0;
        long left=end-SystemClock.elapsedRealtime();return left<=0?0:(int)((left+59999)/60000);
    }
    void setStatus(String value) { status = value; }
    /** A settings reload always starts with VGP off and must discard stale automatic restarts. */
    void clearResumeIntents() {
        synchronized(lock){cooldownResumePending=false;foregroundResumePending=false;suspendedWhileOn=false;}
    }
    /** A guard reason (cooldown pause/refusal) is shown in place of a generic native status. */
    String status() {
        if(foregroundResumePending&&resumeOnForeground.getAsBoolean())return LEFT_FOREGROUND_RESUME;
        if(cooldownResumePending&&autoResumeCooldown.getAsBoolean()&&cooldownRemaining.getAsLong()<=0&&!foreground.getAsBoolean())
            return "Cooldown cleared; waiting for the app to return";
        String reason=guardReason; if(reason.length()>0)return reason;
        int left=timerMinutesLeft(); return left>0?status+" · off in "+left+" min":status;
    }
    /** A cooldown refusal or pause the player needs to see even with the status pill hidden. */
    boolean hasGuardReason() {
        String reason=guardReason;
        boolean foregroundReason=reason.equals(LEFT_FOREGROUND)||reason.equals(LEFT_FOREGROUND_RESUME);
        return reason.length()>0&&(!foregroundReason||suspendedWhileOn);
    }

    void setTarget(boolean visible,double x,double y,boolean spin) {
        if(!visible){if(targetAt>0)targetAt=Math.min(targetAt,SystemClock.elapsedRealtime()-600);return;}
        if(!Double.isFinite(x)||!Double.isFinite(y)||x<0||x>1||y<0||y>1){targetAt=0;return;}
        targetX=(float)x;targetY=(float)y;targetSpin=spin;targetAt=SystemClock.elapsedRealtime();
    }
    /** Drops any pending target without touching the enable/guard state (used on settings reload). */
    void clearTarget() { targetAt=0; }
    boolean targetVisible(boolean allowed,boolean mapVisible) {
        long age=SystemClock.elapsedRealtime()-targetAt;
        return allowed&&mapVisible&&targetAt>0&&age>=0&&age<1200;
    }
    float targetX() { return targetX; }
    float targetY() { return targetY; }
    boolean targetSpin() { return targetSpin; }

    void result(String action,boolean success) {
        if(success&&action.equals("spin"))cooldownAction.accept("Pokestop spin");
        Application app=application;if(!enabled.getAsBoolean()||(options.getAsInt()&4)==0||app==null)return;
        if(android.os.Build.VERSION.SDK_INT>=33&&app.checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        try{android.app.NotificationManager manager=(android.app.NotificationManager)app.getSystemService(android.content.Context.NOTIFICATION_SERVICE);
            manager.createNotificationChannel(new android.app.NotificationChannel("pgrazor-vgp","PGRazor Autopilot",android.app.NotificationManager.IMPORTANCE_LOW));
            String message=action.equals("catch")?(success?"Pokémon caught":"Pokémon not caught"):(success?"PokéStop spun":"Spin unsuccessful");
            manager.notify(7301,new android.app.Notification.Builder(app,"pgrazor-vgp").setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("PGRazor Autopilot").setContentText(message).setAutoCancel(true).build());
        }catch(RuntimeException error){event.accept("vgp-notification-error",error.toString());}
    }
    /** Losing the foreground switches VGP off and remembers the opted-in foreground resume. */
    void suspend() {
        synchronized(lock){
            boolean wasEnabled=enabled.getAsBoolean();
            foregroundResumePending=wasEnabled&&resumeOnForeground.getAsBoolean();
            suspendedWhileOn=wasEnabled||(suspendedWhileOn&&(LEFT_FOREGROUND.equals(guardReason)||LEFT_FOREGROUND_RESUME.equals(guardReason)));
            enabledWriter.accept(false);targetAt=0;offAt=0;
            if(wasEnabled)guardReason=foregroundResumePending?LEFT_FOREGROUND_RESUME:LEFT_FOREGROUND;
        }
    }
}
