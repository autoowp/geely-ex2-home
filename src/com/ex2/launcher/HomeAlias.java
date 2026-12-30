package com.ex2.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * SIM build only (declared only in the SIM manifest): the emulator's HOME target.
 * Like on the car, LauncherActivity must be an ordinary task: Android 9 cannot put a home task
 * beside a docked app (it minimises the docked side instead). So Home just brings it up.
 */
public class HomeAlias extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        startActivity(new Intent(this, LauncherActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)); // one instance per Home press
        finish();
        overridePendingTransition(0, 0);
    }
}
