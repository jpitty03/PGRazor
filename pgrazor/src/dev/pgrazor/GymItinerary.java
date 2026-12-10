package dev.pgrazor;

import java.util.ArrayList;
import java.util.Locale;

/** An imported list retains the Auto Gym area in effect when it was pasted. */
final class GymItinerary {
    static final long FOLLOW_UP_MS=8*60*60_000L;
    static final int MAX_LINES=200,MAX_CHARS=65536;
    final ArrayList<Entry> entries=new ArrayList<>();
    final ArrayList<String> rejected=new ArrayList<>();
    static final class Entry {
        final double lat,lon;
        final String name;
        Entry(double lat,double lon,String name){this.lat=lat;this.lon=lon;this.name=name;}
        String coordinates(){return String.format(Locale.US,"%.6f, %.6f",lat,lon);}
        String label(){return name.isEmpty()?coordinates():name;}
        double metersFrom(double a,double b){return 1000*CooldownState.distance(a,b,lat,lon);}
    }
    static GymItinerary parse(String text,double originLat,double originLon,int radius){
        if(!CooldownState.valid(originLat,originLon)||!AutoGymPreferences.validRadius(radius))
            throw new IllegalArgumentException("A known location and Auto Gym area are required.");
        String[] lines=text.split("\\r?\\n");
        if(lines.length>MAX_LINES)throw new IllegalArgumentException("Paste at most "+MAX_LINES+" lines.");
        GymItinerary list=new GymItinerary();
        for(int i=0;i<lines.length;i++){
            if(lines[i].trim().isEmpty())continue;
            String[] cols=lines[i].split(",",3);
            String reason;
            try{
                if(cols.length<2)throw new NumberFormatException();
                double lat=Double.parseDouble(cols[0].trim()),lon=Double.parseDouble(cols[1].trim());
                if(!CooldownState.valid(lat,lon))throw new NumberFormatException();
                Entry entry=new Entry(lat,lon,cols.length==3?cols[2].trim():"");
                double meters=entry.metersFrom(originLat,originLon);
                if(meters<=radius){list.entries.add(entry);continue;}
                reason=entry.label()+" is "+Math.round(meters)+" m from the list origin (radius "+radius+" m)";
            }catch(NumberFormatException e){reason="expected latitude −90…90 and longitude −180…180";}
            list.rejected.add("Line "+(i+1)+": "+reason);
        }
        return list;
    }
    String encode(){
        StringBuilder text=new StringBuilder();
        for(Entry e:entries)text.append(e.lat).append(',').append(e.lon).append(',').append(e.name).append('\n');
        return text.toString();
    }
    Entry next(int i){return i>=0&&i+1<entries.size()?entries.get(i+1):null;}
}
