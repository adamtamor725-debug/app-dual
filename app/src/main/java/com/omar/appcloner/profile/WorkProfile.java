package com.omar.appcloner.profile;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.os.Process;
import android.os.UserHandle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The personal side's view of the work profile. */
public final class WorkProfile {
    private WorkProfile() {}

    /** The profile this app manages, or null. */
    public static UserHandle find(Context c) {
        LauncherApps la = c.getSystemService(LauncherApps.class);
        for (UserHandle u : la.getProfiles()) {
            if (!u.equals(Process.myUserHandle()) && !la.getActivityList(c.getPackageName(), u).isEmpty()) return u;
        }
        return null;
    }

    public static boolean isInside(Context c) {
        return c.getSystemService(DevicePolicyManager.class).isProfileOwnerApp(c.getPackageName());
    }

    /** User-installed apps inside the profile. */
    public static List<LauncherActivityInfo> apps(Context c) {
        UserHandle u = find(c);
        if (u == null) return Collections.emptyList();
        List<LauncherActivityInfo> out = new ArrayList<>();
        for (LauncherActivityInfo a : c.getSystemService(LauncherApps.class).getActivityList(null, u)) {
            boolean system = (a.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
            if (!system && !a.getComponentName().getPackageName().equals(c.getPackageName())) out.add(a);
        }
        return out;
    }

    public static boolean canCreate(Context c) {
        return c.getSystemService(DevicePolicyManager.class)
                .isProvisioningAllowed(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE);
    }

    public static void create(Activity a, int requestCode) {
        a.startActivityForResult(new Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)
                .putExtra(DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME,
                        new ComponentName(a, AdminReceiver.class)), requestCode);
    }

    public static void install(Activity a, String pkg, List<String> apkPaths) {
        a.startActivity(new Intent(ProfileSetup.INSTALL)
                .putExtra("pkg", pkg).putExtra("paths", apkPaths.toArray(new String[0])));
    }

    public static void remove(Activity a) { a.startActivity(new Intent(ProfileSetup.REMOVE)); }
}