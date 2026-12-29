package dev.pgrazor;

/** Dailies run as seen by the account rotation controller. */
public final class EzDailies extends OtherAutomation {
    static boolean active,birds;
    static int selectedMeters,runMeters;
    static int passMeters(){return selectedMeters;}
    static int readPassMeters(java.util.Properties p){return Integer.parseInt(p.getProperty("ezPassMeters","0"));}
    static boolean selectedMax,runMax;
    static boolean selectedBattle,runBattle;
    static boolean selectedLeaderFast,runLeaderFast;
    static boolean includeMaxMegas(){return selectedMax;}
    static boolean buddyBattle(){return selectedBattle;}
    static boolean leaderFast(){return selectedLeaderFast;}
    static void start(int steps,boolean autoBird,int meters,boolean maxMegas){start(steps,autoBird,meters,maxMegas,selectedBattle,selectedLeaderFast);}
    static void start(int steps,boolean autoBird,int meters,boolean maxMegas,boolean battle,boolean leaderFast){active=true;birds=autoBird;runMeters=meters;runMax=maxMegas;runBattle=battle;runLeaderFast=leaderFast;}
    static void stop(){active=false;}
    static String status(){return active?"Walking":"Done";}
    public static boolean running() { return active; }
}
