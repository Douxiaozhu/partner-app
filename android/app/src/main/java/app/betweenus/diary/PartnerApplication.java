package app.betweenus.diary;

import android.app.Application;
import android.content.Context;

/** Only the asset packaged in the signed APK can opt this build into the direct service. */
public final class PartnerApplication extends Application {
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        // Runs before content providers, activities, receivers and Application.onCreate.
        SyncPilot.Installation.load(name -> base.getAssets().open(name));
    }
}
