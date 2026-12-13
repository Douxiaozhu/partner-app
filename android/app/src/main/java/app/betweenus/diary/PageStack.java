package app.betweenus.diary;

import java.util.ArrayList;
import java.util.List;

/** Per-Activity stack; identity prevents an old callback from dismissing a newer page. */
final class PageStack<T> {
    private final List<T> pages = new ArrayList<>();
    T top() { return pages.isEmpty() ? null : pages.get(pages.size()-1); }
    void push(T page) {
        if(page==null || contains(page))throw new IllegalArgumentException("Each route must have its own handle.");
        pages.add(page);
    }
    boolean contains(T page) {
        for(T item:pages)if(item==page)return true;
        return false;
    }
    boolean remove(T page) {
        for(int i=pages.size()-1;i>=0;i--)if(pages.get(i)==page){pages.remove(i);return true;}
        return false;
    }
    List<T> takeAll() {
        List<T> old=new ArrayList<>();
        for(int i=pages.size()-1;i>=0;i--)old.add(pages.get(i));
        pages.clear();
        return old;
    }
}
