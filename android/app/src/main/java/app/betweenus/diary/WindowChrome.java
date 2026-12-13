package app.betweenus.diary;

import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

import java.util.function.Consumer;

/** Applies system bar styling without relying on PhoneWindow's decor creation order. */
@SuppressWarnings("deprecation")
final class WindowChrome {
    private WindowChrome() {}

    static void appearance(Window window, boolean darkSurface) {
        if (window == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            Api30.appearance(window, darkSurface);
        } else {
            View decor = window.getDecorView();
            if (decor == null) return;
            int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility((decor.getSystemUiVisibility() & ~mask) | (darkSurface ? 0 : mask));
        }
    }

    static void immersive(Window window) {
        if (window == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            Api30.immersive(window);
        } else {
            View decor = window.getDecorView();
            if (decor == null) return;
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                    View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        }
    }

    private static final class Api30 {
        static void appearance(Window window, boolean darkSurface) {
            withController(window, controller -> {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS |
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(darkSurface ? 0 : mask, mask);
            });
        }

        static void immersive(Window window) {
            withController(window, controller -> {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            });
        }

        private static WindowInsetsController safeInsetsController(Window window) {
            if (window == null) return null;
            View decor = window.getDecorView();
            return decor == null ? null : decor.getWindowInsetsController();
        }

        private static void withController(Window window, Consumer<WindowInsetsController> apply) {
            WindowInsetsController controller = safeInsetsController(window);
            if (controller != null) {
                apply.accept(controller);
                return;
            }
            View decor = window.getDecorView();
            if (decor == null) return;
            // On an unattached decor, post queues the retry until the window is attached.
            decor.post(() -> {
                if (!decor.isAttachedToWindow()) return;
                WindowInsetsController attached = safeInsetsController(window);
                if (attached != null) apply.accept(attached);
            });
        }
    }
}
