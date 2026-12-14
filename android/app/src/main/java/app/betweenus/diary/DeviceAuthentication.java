package app.betweenus.diary;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.PowerManager;

final class DeviceAuthentication {
    private static boolean watching;
    private DeviceAuthentication(){}
    static void watchScreenOff(Context context){
        if(watching)return;
        Context app=context.getApplicationContext();
        BroadcastReceiver listener=new BroadcastReceiver(){
            @Override public void onReceive(Context c,Intent i){
                if(Intent.ACTION_SCREEN_OFF.equals(i.getAction()))AppLockTrips.PROCESS.screenOff();
            }
        };
        IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if(Build.VERSION.SDK_INT>=33)app.registerReceiver(listener,filter,Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(listener,filter);
        watching=true;
    }
    static boolean interactive(Activity host){
        PowerManager power=host.getSystemService(PowerManager.class);
        KeyguardManager keys=host.getSystemService(KeyguardManager.class);
        return power!=null&&power.isInteractive()&&(keys==null||!keys.isKeyguardLocked());
    }
    static boolean available(Activity host){
        KeyguardManager keys=host.getSystemService(KeyguardManager.class);
        return keys!=null&&keys.isDeviceSecure();
    }
    /** A null cancellation signal means the SDK 26–29 credential Activity handles the request. */
    static CancellationSignal begin(Activity host,String language,int result,Runnable success,Runnable cancelled){
        final String title=LocalCopy.text(language,"验证身份"), name=LocalCopy.text(language,"伴侣");
        if(!available(host))throw new IllegalStateException("device credential unavailable");
        if(Build.VERSION.SDK_INT>=30){
            try{
                CancellationSignal cancel=new CancellationSignal();
                // WEAK is a bitmask which already includes STRONG authenticators.
                int modes=android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK|
                    android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL;
                new BiometricPrompt.Builder(host).setAllowedAuthenticators(modes).setTitle(title).setSubtitle(name)
                    .build().authenticate(cancel,host.getMainExecutor(),new BiometricPrompt.AuthenticationCallback(){
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult ignored){success.run();}
                        @Override public void onAuthenticationError(int code,CharSequence ignored){cancelled.run();}
                    });
                return cancel;
            }catch(RuntimeException promptUnavailable){/* Use device credential on OEM-specific fallback. */}
        }
        KeyguardManager keys=host.getSystemService(KeyguardManager.class);
        Intent request=keys.createConfirmDeviceCredentialIntent(title,name);
        if(request==null)throw new IllegalStateException("device credential unavailable");
        host.startActivityForResult(request,result);
        return null;
    }
}
