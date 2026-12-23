package app.betweenus.diary;

import android.app.Application;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Only the asset packaged in the signed APK can opt this build into the direct service. */
public final class PartnerApplication extends Application {
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        // Runs before content providers, activities, receivers and Application.onCreate.
        SyncPilot.Installation.load(name -> base.getAssets().open(name));
    }
    @Override public void onCreate() {
        super.onCreate();
        // Login can be the only visible screen. Reconsider both route leases even
        // when neither the journal nor the conversation is observing connectivity.
        ConnectivityManager manager=getSystemService(ConnectivityManager.class);
        if(manager==null)return;
        try{
            manager.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback(){
                private final ContactResumePolicy.Network changes=new ContactResumePolicy.Network();
                @Override public void onCapabilitiesChanged(Network network,NetworkCapabilities caps){
                    if(changes.observe(network,caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        &&!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)))SyncPilot.networkChanged();
                }
                @Override public void onLost(Network network){changes.observe(network,false,false);}
            });
        }catch(RuntimeException unavailable){ /* Lease expiry and failed GETs still trigger fallback. */ }
    }
}
