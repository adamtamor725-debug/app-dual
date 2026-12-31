package com.omar.appcloner.profile;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;

public class AdminReceiver extends DeviceAdminReceiver {
    @Override public void onProfileProvisioningComplete(Context c, Intent i) { ProfileSetup.run(c); }
}