package dev.pgrazor;

/** Dailies run as seen by the account rotation controller. */
public final class EzDailies extends OtherAutomation {
    static boolean active,birds;
    static int selectedMeters,runMeters;
    static int passMeters(){return selectedMeters;}
    static int readPassMeters(java.util.Properties p){return Integer.parseInt(p.getProperty("ezPassMeters","0"));}
    static boolean selectedMax,runMax;
    static boolean includeMaxMegas(){return selectedMax;}
    static void start(int steps,boolean autoBird,int meters,boolean maxMegas){active=true;birds=autoBird;runMeters=meters;runMax=maxMegas;}
    static void stop(){active=false;}
    static String status(){return active?"Walking":"Done";}
    public static boolean running() { return active; }
}
