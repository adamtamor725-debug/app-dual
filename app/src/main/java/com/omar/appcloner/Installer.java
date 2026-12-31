package com.omar.appcloner;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Installs a set of APKs (base + splits) in one session and waits for the user's answer. */
public final class Installer {
    static final Map<Integer, CompletableFuture<String>> PENDING = new ConcurrentHashMap<>();

    private Installer() {}

    /** Blocks until done; call off the main thread. Returns null on success, or an error message. */
    public static String install(Context c, String pkg, List<File> apks) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(pkg);
        int id = pi.createSession(params);
        CompletableFuture<String> result = new CompletableFuture<>();
        PENDING.put(id, result);
        try {
            try (PackageInstaller.Session s = pi.openSession(id)) {
                byte[] chunk = new byte[1 << 16];
                for (int i = 0; i < apks.size(); i++) {
                    try (InputStream in = new FileInputStream(apks.get(i));
                         OutputStream out = s.openWrite(i + ".apk", 0, apks.get(i).length())) {
                        ApkCloner.copy(in, out, chunk);
                        s.fsync(out);
                    }
                }
                s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, InstallReceiver.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE).getIntentSender());
            }
            return result.get(10, TimeUnit.MINUTES);
        } catch (IOException | RuntimeException | TimeoutException e) {
            try { pi.abandonSession(id); } catch (RuntimeException ignored) { /* already finished */ }
            throw e;
        } finally {
            PENDING.remove(id);
        }
    }
}
