package android.view;
public final class WindowInsetsController {
    public static final int APPEARANCE_LIGHT_STATUS_BARS = 8;
    public static final int APPEARANCE_LIGHT_NAVIGATION_BARS = 16;
    public static final int BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE = 2;
    public int appearance = 2, mask, behavior, hidden, changes;
    public void setSystemBarsAppearance(int value, int selected) {
        appearance = (appearance & ~selected) | (value & selected);
        mask = selected;
        changes++;
    }
    public void setSystemBarsBehavior(int value) { behavior = value; }
    public void hide(int value) { hidden = value; }
}
