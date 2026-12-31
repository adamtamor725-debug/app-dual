package com.omar.appcloner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

import java.util.concurrent.CompletableFuture;

public class InstallReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        CompletableFuture<String> f = Installer.PENDING.get(i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1));
        if (f != null) f.complete(message(status, i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)));
    }

    private static String message(int status, String detail) {
        // Android reports a Play Protect refusal as if the user had cancelled.
        if (detail != null && detail.contains("INSTALL_FAILED_VERIFICATION_FAILURE")) {
            return "منع Play Protect تثبيت النسخة لأن توقيعها جديد. أعد المحاولة، ثم اختر More details ثم Install anyway.";
        }
        String text;
        switch (status) {
            case PackageInstaller.STATUS_SUCCESS: return null;
            case PackageInstaller.STATUS_FAILURE_ABORTED: text = "تم إلغاء التثبيت"; break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED: text = "منع النظام التثبيت"; break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT: text = "تعارض مع تطبيق مثبت"; break;
            case PackageInstaller.STATUS_FAILURE_STORAGE: text = "المساحة غير كافية"; break;
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: text = "التطبيق غير متوافق مع الجهاز"; break;
            default: text = "فشل التثبيت";
        }
        return detail == null ? text : text + "\n" + detail;
    }
}
