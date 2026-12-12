package dev.pgrazor;
public class CooldownTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
 check(CooldownState.duration(10)==420000);check(CooldownState.duration(1350)==7200000);check(CooldownState.duration(10000)==7200000);check(CooldownState.duration(0)==0);
 check(CooldownState.duration(15)==540000);check(CooldownState.duration(0.5)==30000);check(CooldownState.duration(0.1)==6000);check(CooldownState.duration(0.04)==0);
 check(CooldownState.duration(15,120000)==660000);check(CooldownState.duration(0.04,120000)==0);
 check(CooldownState.distance(0,179.99,0,-179.99)<3);
 CooldownState s=new CooldownState();long now=100000000;check(s.remaining(now,45,45)==0);s.add(new CooldownState.Entry(1,now,0,0,"Ball throw"));
 check(s.remaining(now,0,0)==0);check(s.remaining(now,45,45)==7200000);check(s.remaining(now+3600000,45,45)==3600000);
 s.add(new CooldownState.Entry(2,now+1000,45,45,"Spin"));check(s.remaining(now+1000,45,45)==7199000);
 CooldownState restored=new CooldownState();restored.decode(s.encode());check(restored.rows.size()==2);check(restored.remaining(now+1000,45,45)==7199000);check(restored.remaining(now+7200000,45,45)==0);
 check(restored.remaining(now+7200000,45,45,300000)==300000);check(restored.remaining(now+7200000,45,45,-5)==0);CooldownState near=new CooldownState();near.add(new CooldownState.Entry(9,now,10,10,"Spin"));check(near.remaining(now,10.0001,10,300000)==0);{long w=near.remaining(now,10.1,10,300000);check(w>300000+420000&&w<300000+480000);}
 check(restored.remaining(now-1000,45,45)<=7200000);restored.decode("corrupt\n"+s.encode());check(restored.rows.size()==2);
 System.out.println("PASS cooldown distance chart (between rows), extra time, dateline, elapsed time, previous-location anchor, persistence, corrupt rows, clock rollback");
 }
}
