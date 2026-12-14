package app.betweenus.diary;
import java.util.UUID;

public final class DateFootprintSamplerTest {
 static void yes(boolean condition){if(!condition)throw new AssertionError();}
 public static void main(String[] args){
  DateFootprintSampler draft=new DateFootprintSampler();UUID date=UUID.randomUUID();
  DateFootprintSampler.Point first=new DateFootprintSampler.Point(37,120,10,1_800_000);
  yes(!draft.offer(first,date,0,1_800_000));yes(draft.start(date,0));
  yes(!draft.offer(first,UUID.randomUUID(),0,1_800_000));
  yes(draft.offer(first,date,0,1_795_000));
  DateFootprintSampler.Point manual=new DateFootprintSampler.Point(37.01,120,12,1_801_000);
  yes(!draft.offer(manual,date,1000,1_801_000));
  yes(!draft.offer(manual,date,1000,1_795_999,true)); // More than 5 seconds ahead.
  yes(draft.offer(manual,date,1000,1_801_000,true));
  yes(!draft.offer(manual,date,2000,1_802_000,true)); // No repeated fix.
  DateFootprintSampler.Point next=new DateFootprintSampler.Point(37.02,120,10,2_101_000);
  yes(!draft.offer(next,date,300_999,2_101_000));
  yes(!draft.offer(next,date,301_000,2_131_001));
  yes(draft.offer(next,date,301_000,2_131_000));
  draft.stop();
  yes(!draft.offer(new DateFootprintSampler.Point(37.02,120,10,2_600_000),date,2_500_000,2_600_000,true));
  yes(draft.points().size()==3);
  System.out.println("PASS 13 Android footprint checks: immediate, manual, cadence, clock skew, stop");
 }
}
