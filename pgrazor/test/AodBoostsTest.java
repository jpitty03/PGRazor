package dev.pgrazor;

public class AodBoostsTest {
    public static void main(String[] args){
        AodBoosts b=new AodBoosts();
        String schedule="B3|30|2|30|1|60|1";
        assert !b.request(0,1);
        b.accept("10|0|6|0|12|0|-1|0|0|0",2);
        for(int i=0;i<4;i++)assert !b.available(i,3);
        assert b.status(3,3).equals("Waiting for map");
        b.accept("10|0|6|0|12|0|1|0|0|1",4);
        for(int i=0;i<4;i++)assert b.available(i,5);
        b.reset();
        b.accept("3|0|0|0|1|0|1|0|0",100);
        assert b.name(0,100).endsWith("× 3");
        assert !b.request(1,101);
        assert b.request(0,102)&&!b.request(0,103)&&!b.request(3,104);
        assert b.config(schedule,105).equals("B4|1|102|"+schedule);
        b.accept("2|3601|0|0|1|0|1|0|0",200);
        assert b.status(0,1200).equals("Active")&&b.timer(0,1200).equals("60:00");
        assert !b.available(0,1200)&&b.available(3,1200);
        assert b.request(3,1201);
        b.accept("2|3599|0|0|1|0|0|900|1",2200);
        assert !b.available(2,2300)&&!b.available(3,2300);
        assert b.timer(3,3200).equals("14:59")&&b.timer(0,3200).equals("59:58");
        assert b.config(schedule,3200).equals("B4|0|0|"+schedule);
        b.accept("2|0|2|-1|1|0|0|0|0",4000);
        assert !b.available(1,4100)&&!b.available(3,4100);
        assert !b.available(2,4050);
        b.accept("2|0|2|-1|1|0|0|0|0",4100);
        assert b.request(2,4100);
        assert b.status(2,16100).equals("Start unconfirmed");
        assert !b.available(2,20000);
        b.accept("2|600|1|120|1|1800|0|0|1",21000);
        assert b.timer(0,21000).equals("10:00")&&b.timer(1,21000).equals("2:00");
        assert b.timer(2,21000).equals("30:00")&&b.timer(3,21000).isEmpty();
        assert b.name(0,55000).endsWith("× 2")&&!b.available(0,55000);
        b.accept("-1|-2|-1|-1|1|-1|-1|0|1|0",56000);
        assert b.timer(0,56000).equals("9:25")&&b.timer(2,56000).equals("29:25");
        assert b.name(0,56000).endsWith("× 2");
        b.accept("2|0|1|0|1|0|0|0|0|0",57000);
        assert b.timer(2,57000).equals("29:24")&&!b.available(2,57000);
        b.accept("2|0|1|0|1|-1|0|0|1|1",58000);
        assert b.timer(0,58000).isEmpty()&&b.timer(2,58000).equals("29:23");
        assert b.timer(1,141000).isEmpty();
        assert b.name(1,141000).endsWith("× 1")&&!b.available(1,141000);
        b.accept("2|0|1|0|1|0|0|-1|1|1",142000);
        assert b.timer(2,142000).isEmpty()&&b.timer(3,180000).equals("—");
        b.reset();
        assert b.timer(0,22000).isEmpty();
        assert !b.available(0,20001);
        System.out.println("Dashboard boost checks passed");
    }
}
