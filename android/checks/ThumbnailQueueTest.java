package app.betweenus.diary;
import java.util.*;
public final class ThumbnailQueueTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        List<Runnable> scheduled=new ArrayList<>();
        List<String> events=new ArrayList<>();
        ThumbnailQueue queue=new ThumbnailQueue(scheduled::add,2,1);
        queue.offer(()->true,()->events.add("expired"),()->events.add("retry"));
        queue.offer(()->false,()->events.add("detached"),()->events.add("wrong retry"));
        queue.offer(()->true,()->events.add("visible"),()->events.add("new retry"));
        check(scheduled.size()==1&&events.equals(Collections.singletonList("retry")));
        scheduled.remove(0).run();
        check(events.equals(Arrays.asList("retry","visible")));
        queue.offer(()->true,()->events.add("again"),()->{});
        scheduled.remove(0).run();
        check(events.equals(Arrays.asList("retry","visible","again")));
        System.out.println("PASS bounded thumbnail priority, explicit retry and detached cancellation");
    }
}
