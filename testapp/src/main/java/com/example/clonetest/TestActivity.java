package com.example.clonetest;

import android.app.Activity;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;

/** Shows package identity, a per-copy launch counter, and whether its own provider/permissions resolve. */
public class TestActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences p = getSharedPreferences("s", 0);
        int runs = p.getInt("runs", 0) + 1;
        p.edit().putInt("runs", runs).apply();
        String type = getContentResolver().getType(Uri.parse("content://" + getPackageName() + ".data/x"));
        int perm = checkSelfPermission(getPackageName() + ".PRIVATE");
        TextView t = new TextView(this);
        t.setPadding(60, 300, 60, 60);
        t.setTextSize(20);
        t.setText("pkg=" + getPackageName() + "\nruns=" + runs + "\nprovider=" + type + "\nperm=" + perm + "\nres=" + getString(R.string.app_name));
        setContentView(t);
    }
}