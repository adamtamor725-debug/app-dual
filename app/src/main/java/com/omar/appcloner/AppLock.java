package com.omar.appcloner;

import android.app.Activity;
import android.app.KeyguardManager;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;

/** Fingerprint / face check done by the system, with the phone's own PIN or pattern as the way back in. */
final class AppLock {
    /** True while the system's prompt is up; it may cover the app with a screen of its own. */
    static boolean asking;

    private AppLock() {}

    static boolean available(Activity a) { return a.getSystemService(KeyguardManager.class).isDeviceSecure(); }

    static void ask(Activity a, String title, Runnable onOk) {
        if (asking) return;
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(a).setTitle(title).setConfirmationRequired(false);
        if (Build.VERSION.SDK_INT >= 30) {
            // "Weak" also admits the face unlock of phones that do not rate it as strong.
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                    | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        } else {
            b.setDeviceCredentialAllowed(true);
        }
        asking = true;
        b.build().authenticate(new CancellationSignal(), a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                asking = false;
                if (!a.isDestroyed()) onOk.run();
            }

            @Override public void onAuthenticationError(int code, CharSequence msg) { asking = false; }
        });
    }
}
