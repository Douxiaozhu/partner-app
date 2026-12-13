package app.betweenus.diary;

import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;

public final class WindowChromeTest {
    private static int checks;
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    public static void main(String[] args) {
        Window main = new Window();
        WindowChrome.appearance(main, false);
        check(main.decor != null && main.decor.posted.size() == 1, "Startup installs decor and defers missing controller");
        main.decor.attached = true;
        main.decor.controller = new WindowInsetsController();
        main.decor.drainPosts();
        int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        check(main.decor.controller.appearance == (2 | mask), "Light surface uses dark icons after attach");
        WindowChrome.appearance(main, true);
        check(main.decor.controller.appearance == 2 && main.decor.controller.mask == mask, "Dark surface only clears app-owned bits");

        Window sheet = new Window();
        WindowChrome.appearance(sheet, true);
        sheet.decor.attached = true;
        sheet.decor.controller = new WindowInsetsController();
        sheet.decor.drainPosts();
        check(sheet.decor.controller.changes == 1 && sheet.decor.controller.appearance == 2, "Sheet styling reapplies after attach");

        Window viewer = new Window();
        WindowChrome.immersive(viewer);
        check(viewer.decor.posted.size() == 1, "Unattached photo viewer posts one retry");
        viewer.decor.controller = new WindowInsetsController();
        viewer.decor.attached = true;
        viewer.decor.drainPosts();
        check(viewer.decor.controller.behavior == 2 && viewer.decor.controller.hidden == 7, "Viewer hides bars and keeps swipe-to-reveal");

        Window dismissed = new Window();
        WindowChrome.immersive(dismissed);
        dismissed.decor.controller = new WindowInsetsController();
        dismissed.decor.drainPosts();
        check(dismissed.decor.controller.hidden == 0, "A late callback ignores a detached window");
        Window unavailable = new Window();
        WindowChrome.appearance(unavailable, false);
        unavailable.decor.attached = true;
        unavailable.decor.drainPosts();
        check(unavailable.decor.posted.isEmpty(), "Missing controller after retry does not loop");
        WindowChrome.appearance(null, false);
        WindowChrome.immersive(null);
        unavailable.noDecor = true;
        unavailable.decor = null;
        WindowChrome.appearance(unavailable, false);
        WindowChrome.immersive(unavailable);
        check(unavailable.decor == null, "Missing window or decor does not crash");

        Build.VERSION.SDK_INT = 26;
        Window legacy = new Window();
        int layoutFlag = 0x100;
        legacy.getDecorView().flags = layoutFlag;
        int lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        WindowChrome.appearance(legacy, false);
        check(legacy.decor.flags == (layoutFlag | lightFlags), "API 26 light icons mask preserves layout flags");
        WindowChrome.appearance(legacy, true);
        check(legacy.decor.flags == layoutFlag, "API 26 dark surface clears light appearance");
        WindowChrome.immersive(legacy);
        check(legacy.decor.flags == (layoutFlag | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION), "API 26 immersive path");
        System.out.println("WindowChrome lifecycle stubs: " + checks + " checks passed");
    }
}
