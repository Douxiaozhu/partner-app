package android.view;
import java.util.ArrayList;
public final class View {
    public static final int SYSTEM_UI_FLAG_LIGHT_STATUS_BAR = 0x2000;
    public static final int SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR = 0x10;
    public static final int SYSTEM_UI_FLAG_IMMERSIVE_STICKY = 0x1000;
    public static final int SYSTEM_UI_FLAG_FULLSCREEN = 4;
    public static final int SYSTEM_UI_FLAG_HIDE_NAVIGATION = 2;
    public final ArrayList<Runnable> posted = new ArrayList<>();
    public WindowInsetsController controller;
    public boolean attached;
    public int flags;
    public WindowInsetsController getWindowInsetsController() { return controller; }
    public boolean isAttachedToWindow() { return attached; }
    public boolean post(Runnable task) { return posted.add(task); }
    public int getSystemUiVisibility() { return flags; }
    public void setSystemUiVisibility(int value) { flags = value; }
    public void drainPosts() {
        ArrayList<Runnable> queued = new ArrayList<>(posted);
        posted.clear();
        for (Runnable task : queued) task.run();
    }
}
