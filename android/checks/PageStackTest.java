package app.betweenus.diary;

import java.util.List;

public final class PageStackTest {
    static int count;
    public static void main(String[] args) {
        PageStack<String> s=new PageStack<>();
        String parent=new String("title"), child=new String("title"), deep="other";
        check(s.top()==null);
        s.push(parent);s.push(child);check(s.top()==child);
        check(s.remove(parent)&&s.top()==child);
        check(!s.remove(parent)&&s.contains(child));
        s.push(deep);check(s.remove(deep)&&s.top()==child);
        s.push(parent);
        List<String> dismissed=s.takeAll();
        check(dismissed.size()==2 && dismissed.get(0)==parent && dismissed.get(1)==child);
        check(s.top()==null && s.takeAll().isEmpty());
        boolean duplicate=false;s.push(child);try{s.push(child);}catch(IllegalArgumentException e){duplicate=true;}
        check(duplicate);
        System.out.println(count+" page stack checks passed");
    }
    private static void check(boolean passed){if(!passed)throw new AssertionError("page stack check "+count);count++;}
}
