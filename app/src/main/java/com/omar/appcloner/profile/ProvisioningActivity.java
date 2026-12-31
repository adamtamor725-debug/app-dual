package com.omar.appcloner.profile;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.Intent;
import android.os.Bundle;

/** Answers the two questions Android 12+ asks while creating a work profile. */
public class ProvisioningActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent result = new Intent();
        if ("android.app.action.GET_PROVISIONING_MODE".equals(getIntent().getAction())) {
            result.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_MODE,
                    DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE);
        } else {
            ProfileSetup.run(this);
        }
        setResult(RESULT_OK, result);
        finish();
    }
}