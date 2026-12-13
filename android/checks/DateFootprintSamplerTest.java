package app.betweenus.diary;
import java.util.UUID;
public class DateFootprintSamplerTest {
 static void yes(boolean condition){if(!condition)throw new AssertionError();}
 public static void main(String[] args){
  DateFootprintSampler draft=new DateFootprintSampler();UUID date=UUID.randomUUID();
  DateFootprintSampler.Point first=new DateFootprintSampler.Point(37,120,10,1_800_000);
  yes(!draft.offer(first,date,300_000,1_800_000)); yes(draft.start(date,0));
  yes(!draft.offer(first,date,299_999,1_800_000)); yes(!draft.offer(first,UUID.randomUUID(),300_000,1_800_000));
  yes(draft.offer(first,date,300_000,1_800_000));
  DateFootprintSampler.Point second=new DateFootprintSampler.Point(37.01,120,12,2_100_000);
  yes(!draft.offer(second,date,599_999,2_100_000));
  yes(!draft.offer(second,date,600_000,2_130_001));
  yes(draft.offer(second,date,2_000_000,2_100_000)); // resume does not invent missed samples
  yes(!draft.offer(new DateFootprintSampler.Point(37.02,120,10,2_100_001),date,2_000_001,2_100_001));
  draft.stop();
  yes(!draft.offer(new DateFootprintSampler.Point(37.02,120,10,2_600_000),date,2_500_000,2_600_000));
  yes(draft.points().size()==2);
  System.out.println("PASS private date samples: explicit start, five-minute spacing, stale and wrong-date rejection, no backfill, stop");
 }
}
