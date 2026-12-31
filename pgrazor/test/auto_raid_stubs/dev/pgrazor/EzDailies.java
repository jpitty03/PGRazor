package dev.pgrazor;

/** Dailies run as seen by the account rotation controller. */
public final class EzDailies extends OtherAutomation {
    static boolean active,birds;
    static int selectedMeters,runMeters;
    static int selectedHeading=-1,runHeading;
    static boolean selectedRoutes=true,runRoutes;
    static boolean incenseRoutes(){return selectedRoutes;}
    static boolean readIncenseRoutes(java.util.Properties p){return Boolean.parseBoolean(p.getProperty("incenseRoutes","true"));}
    static int incenseHeading(){return selectedHeading;}
    static int readHeading(java.util.Properties p){return Integer.parseInt(p.getProperty("incenseHeading","-1"));}
    static int passMeters(){return selectedMeters;}
    static int readPassMeters(java.util.Properties p){return Integer.parseInt(p.getProperty("ezPassMeters","0"));}
    static boolean selectedMax,runMax;
    static boolean selectedBattle,runBattle;
    static boolean selectedLeaderFast,runLeaderFast;
    static int selectedLeaderBattles=1,runLeaderBattles;
    static int leaderBattles(){return selectedLeaderBattles;}
    static int readLeaderBattles(java.util.Properties p){return Integer.parseInt(p.getProperty("ezLeaderBattles","1"));}
    static boolean includeMaxMegas(){return selectedMax;}
    static boolean buddyBattle(){return selectedBattle;}
    static boolean leaderFast(){return selectedLeaderFast;}
    static void start(int steps,boolean autoBird,int meters,boolean maxMegas,boolean battle,boolean leaderFast,int battles,int heading,boolean routes){active=true;birds=autoBird;runMeters=meters;runMax=maxMegas;runBattle=battle;runLeaderFast=leaderFast;runLeaderBattles=battles;runHeading=heading;runRoutes=routes;}
    static void stop(){active=false;}
    static String status(){return active?"Walking":"Done";}
    public static boolean running() { return active; }
}
