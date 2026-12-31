package com.omar.appcloner.profile;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.widget.FrameLayout;

import com.omar.appcloner.Installer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs inside the work profile on request from the personal side.
 * Any app can send these requests, so nothing happens without the user confirming on screen.
 */
public class ProfileCommandActivity extends Activity {
    private static final int REQ_SOURCES = 1;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!WorkProfile.isInside(this)) { finish(); return; }
        FrameLayout f = new FrameLayout(this);
        f.addView(new ProgressBar(this), new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(f);
        if (b != null) { finish(); return; }

        if (ProfileSetup.REMOVE.equals(getIntent().getAction())) {
            new AlertDialog.Builder(this)
                    .setTitle("حذف ملف العمل؟")
                    .setMessage("ستُحذف كل التطبيقات والحسابات والبيانات داخله نهائيًا، ولا يمكن التراجع.")
                    .setPositiveButton("حذف نهائي", (d, w) -> getSystemService(DevicePolicyManager.class).wipeData(0))
                    .setNegativeButton("إلغاء", (d, w) -> finish())
                    .setOnCancelListener(d -> finish()).show();
        } else if (getPackageManager().canRequestPackageInstalls()) {
            install();
        } else {
            Toast.makeText(this, "فعّل السماح بالتثبيت لملف العمل ثم ارجع", Toast.LENGTH_LONG).show();
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())), REQ_SOURCES);
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (getPackageManager().canRequestPackageInstalls()) install();
        else finish();
    }

    private void install() {
        String pkg = getIntent().getStringExtra("pkg");
        String[] paths = getIntent().getStringArrayExtra("paths");
        if (pkg == null || paths == null) { finish(); return; }
        List<File> apks = new ArrayList<>();
        for (String p : paths) {
            if (!p.startsWith("/data/app/") || p.contains("..")) { finish(); return; }
            apks.add(new File(p));
        }
        new Thread(() -> {
            String msg;
            try {
                msg = Installer.install(getApplicationContext(), pkg, apks);
            } catch (Exception e) {
                msg = "فشل التثبيت: " + e.getMessage();
            }
            String m = msg == null ? "تم التثبيت. ستجده بين تطبيقات الهاتف بعلامة ملف العمل" : msg;
            runOnUiThread(() -> {
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                finish();
            });
        }).start();
    }
}