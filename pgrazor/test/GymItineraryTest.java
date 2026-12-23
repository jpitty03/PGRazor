package dev.pgrazor;

public class GymItineraryTest {
    public static void main(String[] args){
        int radius=AutoGymPreferences.RADIUS_DEFAULT_M;
        GymItinerary list=GymItinerary.parse("0.001,0,Station\n0.10,0,Hill",0,0,radius);
        if(list.entries.size()!=1||list.rejected.size()!=1)throw new AssertionError();
        GymItinerary.Entry accepted=list.entries.get(0);
        if(!"Station".equals(accepted.name)||Math.round(accepted.metersFrom(0,0))!=111)throw new AssertionError();
        String reason=list.rejected.get(0);
        if(!reason.contains("Line 2")||!reason.contains("11120 m")||!reason.contains("radius 1000 m"))throw new AssertionError(reason);
        System.out.println("Accepted: "+accepted.label()+" · 111 m\nRejected: "+reason);
        list=GymItinerary.parse("0,0\r\nNaN,0\n91,0\n0,181\n0.002,0,Second, West",0,0,radius);
        if(list.entries.size()!=2||list.rejected.size()!=3)throw new AssertionError();
        GymItinerary restored=GymItinerary.parse(list.encode(),0,0,radius);
        if(!"Second, West".equals(restored.next(0).label())||restored.next(1)!=null)throw new AssertionError();
        list=GymItinerary.parse("0.001,0,Station\n0.10,0,Hill",0,0,0);
        if(GymItinerary.saved(list.encode()).entries.size()!=2||!list.rejected.isEmpty())throw new AssertionError();
        if(GymItinerary.saved(list.encode()+"    ").entries.size()!=2)throw new AssertionError("indented newline");
        try{GymItinerary.saved("0.0,0.0,Valid\ninvalid");throw new AssertionError();}catch(IllegalArgumentException expected){}
        if(GymItinerary.FOLLOW_UP_MS!=28_800_000L)throw new AssertionError();
    }
}
