package dev.pgrazor;

/** Dailies run as seen by the account rotation controller. */
public final class EzDailies extends OtherAutomation {
    static boolean active,birds;
    static void start(int steps,boolean autoBird){active=true;birds=autoBird;}
    static void stop(){active=false;}
    static String status(){return active?"Walking":"Done";}
    public static boolean running() { return active; }
}
