package android.hardware.biometrics;

import android.hardware.biometrics.events.*;

public interface AuthenticationStateListener extends android.os.IInterface {
    void onAuthenticationAcquired(AuthenticationAcquiredInfo i);
    void onAuthenticationError(AuthenticationErrorInfo i);
    void onAuthenticationFailed(AuthenticationFailedInfo i);
    void onAuthenticationHelp(AuthenticationHelpInfo i);
    void onAuthenticationStarted(AuthenticationStartedInfo i);
    void onAuthenticationStopped(AuthenticationStoppedInfo i);
    void onAuthenticationSucceeded(AuthenticationSucceededInfo i);

    abstract class Stub extends android.os.Binder implements AuthenticationStateListener {
        @Override public android.os.IBinder asBinder() { return this; }
    }
}
