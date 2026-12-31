package dev.pgrazor;
import java.util.Properties;
public final class BuddyEmotionPreferencesTest {
 static void eq(Object a,Object b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}
 static void isNull(Object a){if(a!=null)throw new AssertionError("expected null but got "+a);}
 static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException ok){return;}throw new AssertionError("accepted invalid setting");}
 public static void main(String[] args){
  Properties history=new Properties();
  String oldHistory="account|42;1;2;3;4;5",extendedHistory=oldHistory+";6";
  history.setProperty("buddyEmotionHistory",extendedHistory);
  eq(extendedHistory,BuddyEmotionPreferences.readHistory(history));
  BuddyEmotionPreferences.writeHistory(history,extendedHistory);
  eq(oldHistory,history.getProperty("buddyEmotionHistory"));
  eq(extendedHistory,BuddyEmotionPreferences.readHistory(history));
  String afterRollback="account|42;1;2;3;8;9";
  history.setProperty("buddyEmotionHistory",afterRollback);
  eq(afterRollback,BuddyEmotionPreferences.readHistory(history));
  BuddyEmotionPreferences.writeHistory(history,"");
  eq("",BuddyEmotionPreferences.readHistory(history));
  // 10-field feeding record: round trips and derives the 6- and 7-field rollback properties.
  String seven="account|11;100;200;300;400;500;600",six="account|11;100;200;300;400;500";
  String feeding=seven+";2;750;9";
  Properties feed=new Properties();BuddyEmotionPreferences.writeHistory(feed,feeding);
  eq(six,feed.getProperty("buddyEmotionHistory"));
  eq(seven,feed.getProperty("buddyEmotionExtendedHistory"));
  eq(feeding,feed.getProperty("buddyEmotionFeedingHistory"));
  eq(feeding,BuddyEmotionPreferences.readHistory(feed));
  // Rollback to 7 fields clears the feeding value but keeps the extended time.
  BuddyEmotionPreferences.writeHistory(feed,seven);
  isNull(feed.getProperty("buddyEmotionFeedingHistory"));
  eq(seven,feed.getProperty("buddyEmotionExtendedHistory"));
  eq(seven,BuddyEmotionPreferences.readHistory(feed));
  // Rollback to 6 fields clears both the extended and feeding values.
  BuddyEmotionPreferences.writeHistory(feed,six);
  isNull(feed.getProperty("buddyEmotionExtendedHistory"));
  isNull(feed.getProperty("buddyEmotionFeedingHistory"));
  eq(six,BuddyEmotionPreferences.readHistory(feed));
  // Malformed feeding tails fall back to the valid older extended time.
  Properties mal=new Properties();BuddyEmotionPreferences.writeHistory(mal,seven);
  mal.setProperty("buddyEmotionFeedingHistory",seven+";2;abc;9");
  eq(seven,BuddyEmotionPreferences.readHistory(mal));
  mal.setProperty("buddyEmotionFeedingHistory",seven+";2;750");
  eq(seven,BuddyEmotionPreferences.readHistory(mal));
  // A stale feeding value whose prefix no longer matches is ignored.
  Properties stale=new Properties();stale.setProperty("buddyEmotionHistory","account|9;9;9;9;9;9");
  stale.setProperty("buddyEmotionFeedingHistory",feeding);
  eq("account|9;9;9;9;9;9",BuddyEmotionPreferences.readHistory(stale));
  // An over-long feeding value is ignored without losing the older time.
  Properties feedOver=new Properties();BuddyEmotionPreferences.writeHistory(feedOver,seven);
  StringBuilder tail=new StringBuilder(seven+";2;");for(int i=0;i<300;i++)tail.append('9');tail.append(";9");
  feedOver.setProperty("buddyEmotionFeedingHistory",tail.toString());
  eq(seven,BuddyEmotionPreferences.readHistory(feedOver));
  // Clearing removes the feeding property too.
  mal.setProperty("buddyEmotionFeedingHistory",feeding);BuddyEmotionPreferences.writeHistory(mal,"");
  isNull(mal.getProperty("buddyEmotionFeedingHistory"));
  eq("",BuddyEmotionPreferences.readHistory(mal));
  // Over-long base is dropped entirely.
  Properties over=new Properties();StringBuilder big=new StringBuilder("account|1");for(int i=0;i<260;i++)big.append(";1");
  over.setProperty("buddyEmotionHistory",big.toString());
  eq("",BuddyEmotionPreferences.readHistory(over));
  eq(6,BuddyEmotionPreferences.historyFields("11;100;200;300;400;500"));
  eq(7,BuddyEmotionPreferences.historyFields("11;100;200;300;400;500;600"));
  eq(10,BuddyEmotionPreferences.historyFields("18446744073709551615;1;2;3;4;5;6;1;999;16"));
  eq(10,BuddyEmotionPreferences.historyFields("11;1;2;3;4;5;6;2;1;0"));
  for(String bad:new String[]{"","0;1;2;3;4;5","00;1;2;3;4;5","1;1;2;0;4;5;6;2;1;0",
          "18446744073709551616;1;2;3;4;5","11;1;2;3;4;5;6;2","11;1;2;3;4","11;1;2;3;4;5;6;7;8;9;10"})
      eq(0,BuddyEmotionPreferences.historyFields(bad));
  BuddyEmotionPreferences.writeHistory(feed,feeding);
  for(String tailValue:new String[]{"0;1;0","3;1;0","2;0;0","2;1000;0","1;1;17","1;1;18446744073709551615","2;1;+1","1;1;"}){
      feed.setProperty("buddyEmotionFeedingHistory",seven+";"+tailValue);
      eq(seven,BuddyEmotionPreferences.readHistory(feed));
  }
  for(String other:new String[]{feeding.replace("account|","other|"),feeding.replace("|11;","|12;")}){
      feed.setProperty("buddyEmotionFeedingHistory",other);
      eq(seven,BuddyEmotionPreferences.readHistory(feed));
  }
  BuddyEmotionPreferences.writeHistory(feed,feeding);
  feed.setProperty("buddyEmotionExtendedHistory",six+";601");
  eq(six+";601",BuddyEmotionPreferences.readHistory(feed));
  feed.setProperty("buddyEmotionHistory",afterRollback);
  eq(afterRollback,BuddyEmotionPreferences.readHistory(feed));
  // formatDelay renders a concise countdown.
  eq("4m 26s",BuddyEmotionPreferences.formatDelay(266));
  eq("26s",BuddyEmotionPreferences.formatDelay(26));
  eq("1m 0s",BuddyEmotionPreferences.formatDelay(60));
  eq("30m 0s",BuddyEmotionPreferences.formatDelay(1800));
  eq("",BuddyEmotionPreferences.formatDelay(0));
  BuddyEmotionPreferences p=new BuddyEmotionPreferences();eq("3;0;703;701;705;0;0;50;0;0",p.config());
  eq(true,p.overlay());eq(false,p.battle());
  p.set("Enabled","true");p.set("Berries","701,708,706");p.set("Reserve","0");p.set("Gifts","true");p.set("Battle","true");eq("3;1;701;708;706;0;0;0;1;1",p.config());eq(true,p.battle());
  String nativeConfig=p.config();p.set("Overlay","false");eq(false,p.overlay());eq(nativeConfig,p.config());
  Properties saved=new Properties();p.write(saved);BuddyEmotionPreferences restored=new BuddyEmotionPreferences();restored.read(saved);eq(p.config(),restored.config());eq(true,restored.battle());restored.read(new Properties());eq("3;0;703;701;705;0;0;50;0;0",restored.config());eq(false,restored.battle());
  eq("false",saved.getProperty("buddyEmotionOverlay"));eq("true",saved.getProperty("buddyEmotionBattle"));restored.read(saved);eq(false,restored.overlay());eq(true,restored.battle());
  restored.set("Enabled","false");String disabledConfig=restored.config();restored.set("Overlay","true");eq(disabledConfig,restored.config());eq(true,restored.overlay());
  restored.set("Overlay","false");restored.read(new Properties());eq(true,restored.overlay());
  reject(()->p.set("Overlay","yes"));eq(false,p.overlay());
  String[][] bad={{"Enabled","yes"},{"Gifts","1"},{"Battle","yes"},{"Battle","1"},{"Berries","701,701"},{"Berries","707"},{"Berries","701,"},{"Berries","0701"},{"Berries","701, 703"},{"Berries","1201"},{"Reserve","-1"},{"Reserve","1001"},{"Reserve"," 50"},{"Unknown","true"}};
  for(String[] v:bad){String before=p.config();reject(()->p.set(v[0],v[1]));eq(before,p.config());}
  p.set("Berries","");p.set("Reserve","1000");p.set("Enabled","false");p.set("Battle","false");eq("3;0;0;0;0;0;0;1000;1;0",p.config());
  Properties legacy=new Properties();legacy.setProperty("buddyBerry","703");p.read(legacy);eq("3;1;703;0;0;0;0;0;0;0",p.config());
  legacy.setProperty("buddyBerry","0");p.read(legacy);eq(false,p.enabled());eq("",p.berries());
  legacy.setProperty("buddyEmotionEnabled","false");legacy.setProperty("buddyEmotionBerry","705");legacy.setProperty("buddyEmotionReserve","37");p.read(legacy);eq("3;0;705;0;0;0;0;37;0;0",p.config());
  legacy.setProperty("buddyEmotionBerries","708,706,703,701,705");p.read(legacy);eq("708,706,703,701,705",p.berries());
  System.out.println("BuddyEmotionPreferences: ordered berries, migration, account reset, reserves and invalid settings passed");
 }
}
