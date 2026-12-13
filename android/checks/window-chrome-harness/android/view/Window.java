package android.view;
public final class Window {
    public View decor;
    public boolean noDecor;
    public View getDecorView() {
        if (decor == null && !noDecor) decor = new View();
        return decor;
    }
    public WindowInsetsController getInsetsController() {
        return decor.getWindowInsetsController(); // Reproduces the reported platform failure if decor is absent.
    }
}
