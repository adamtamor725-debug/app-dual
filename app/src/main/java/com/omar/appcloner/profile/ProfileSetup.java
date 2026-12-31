package com.omar.appcloner.profile;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.UserManager;

/** Runs inside the new work profile: names it, enables it and opens the channel used to install apps in it. */
public final class ProfileSetup {
    static final String INSTALL = "com.omar.appcloner.PROFILE_INSTALL";
    static final String REMOVE = "com.omar.appcloner.PROFILE_REMOVE";

    private ProfileSetup() {}

    /** Safe to repeat. */
    public static void run(Context c) {
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        if (!dpm.isProfileOwnerApp(c.getPackageName())) return;
        ComponentName admin = new ComponentName(c, AdminReceiver.class);
        dpm.setProfileName(admin, "النسخ");
        dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES);
        c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, ProfileCommandActivity.class),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
        dpm.clearCrossProfileIntentFilters(admin);
        for (String action : new String[]{INSTALL, REMOVE}) {
            IntentFilter f = new IntentFilter(action);
            f.addCategory(Intent.CATEGORY_DEFAULT);
            dpm.addCrossProfileIntentFilter(admin, f, DevicePolicyManager.FLAG_MANAGED_CAN_ACCESS_PARENT);
        }
        dpm.setProfileEnabled(admin);
    }
}