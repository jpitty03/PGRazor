package dev.pgrazor;

import java.io.ByteArrayInputStream;

public final class WalkRecorderTest {
    static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    static double deg(double meters){return Math.toDegrees(meters/6371008.8);}
    static void line(WalkRecorder r,int n){
        for(int i=0;i<n;i++)r.sample(0,deg(i),0,deg(i+1));
    }
    public static void main(String[] args)throws Exception{
        WalkRecorder r=new WalkRecorder();
        check(!r.present(),"opt in");
        try{r.start(Double.NaN,20);throw new AssertionError("invalid start");}
        catch(IllegalArgumentException expected){check(!r.present()&&!r.active(),"invalid start rejected");}
        r.start(0,0);long session=r.session();
        check(r.mark()&&!r.mark(),"one marker at rest");
        for(int i=0;i<3000;i++)r.sample(0,0,0,0);
        check(r.size()==1&&r.distance()==0,"no drift");
        line(r,11);
        for(int i=0;i<8;i++)r.sample(deg(i),deg(11),deg(i+1),deg(11));
        check(r.mark(),"second marker");
        for(int i=11;i>0;i--)r.sample(deg(8),deg(i),deg(8),deg(i-1));
        r.finish("Stopped");
        GpxRoute full=r.route(false,false),reverse=r.route(true,false),marked=r.route(true,true);
        check(Math.abs(r.distance()-30)<.01&&full.size()==4,"corner retained");
        check(full.points()[1][1]==deg(11)&&full.points()[1][0]==0,"turn vertex");
        check(reverse.points()[0][0]==deg(8)&&reverse.pointName(3).equals("Stop 1"),"reverse ends at origin");
        check(marked.size()==2&&marked.pointName(0).equals("Stop 2"),"marks only");
        GpxRoute back=GpxCodec.read(new ByteArrayInputStream(GpxCodec.encode(reverse)),"return").get(0);
        check(back.size()==4&&back.pointName(1).equals("Stop 2"),"GPX round trip");
        GpxRoute saved=reverse.renamed("Evening walk");
        check(saved.pointName(3).equals("Stop 1")&&saved.pointName(1).equals("Stop 2"),"rename keeps marks");
        java.util.List<GpxRoute.Stop> draft=marked.stops();
        draft.add(new GpxRoute.Stop(0,0,""));
        draft.add(new GpxRoute.Stop(0,0,"Last & first"));
        draft.remove(2);
        GpxRoute edited=GpxRoute.fromStops("Edited",draft);
        draft.clear();
        back=GpxCodec.read(new ByteArrayInputStream(GpxCodec.encode(edited)),"edited").get(0);
        check(back.size()==3&&back.pointName(0).equals("Stop 2")&&back.pointName(1).equals("Stop 1")
            &&back.pointName(2).equals("Last & first"),"map preview edits and repeated positions preserve marks");
        check(marked.size()==2&&marked.pointName(1).equals("Stop 1"),"map edits leave recording intact");
        WalkRecorder.Preview original=new WalkRecorder.Preview(session,marked,false);
        WalkRecorder.Preview preview=r.rememberPreview(original,edited,true);
        check(r.savedPreview()==preview&&preview.loop&&preview.route.pointName(2).equals("Last & first"),"picker retains edit and loop");
        check(r.route(true,true).size()==2&&original.route.size()==2,"preview leaves the recording alone");
        r.forgetPreview(original);
        check(r.savedPreview()==preview,"unrelated draft cannot discard edits");
        r.forgetPreview(preview);
        check(r.savedPreview()==null,"start or clear releases preview");
        r.rememberPreview(original,edited,false);
        r.clearSaved(session);r.start(0,0);line(r,100);r.sample(0,deg(100),24,52);
        check(!r.active()&&r.size()<=6&&r.distance()<101,"jump excluded");
        check(r.route(false,false).points()[r.size()-1][1]==deg(100),"last real endpoint");
        check(r.savedPreview()==null&&r.rememberPreview(preview,edited,true)==null,"discard and new session reject old edits");
        r.clearSaved(session);check(r.present(),"stale discard");
        r.clear();r.start(0,0);line(r,4);r.sample(0,deg(5),0,deg(6));
        check(!r.active()&&r.distance()<4.01,"outside position update");
        r.clear();r.start(0,179.999995);r.sample(0,179.999995,0,-179.999995);
        check(r.active()&&r.distance()>1&&r.distance()<2,"date line");
        r.clear();r.start(0,0);
        for(int i=0;i<5100;i++){r.sample(0,deg(i),0,deg(i+1));r.mark();}
        check(r.size()==5000&&!r.active()&&r.route(false,false).size()==5000,"hard limit");
        System.out.println("PASS walk recorder: turns, idle, marks, reverse, GPX round trip, discontinuities, date line, stale actions and 5000 points");
    }
}
