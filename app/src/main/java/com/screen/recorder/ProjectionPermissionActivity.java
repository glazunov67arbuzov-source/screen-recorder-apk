package com.screen.recorder;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

public class ProjectionPermissionActivity extends AppCompatActivity {

    private final ActivityResultLauncher<Intent> launcher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                Intent svcIntent = new Intent(this, ScreenRecordService.class);
                svcIntent.setAction(ScreenRecordService.ACTION_PREPARE);
                svcIntent.putExtra(ScreenRecordService.EXTRA_RESULT_CODE, result.getResultCode());
                svcIntent.putExtra(ScreenRecordService.EXTRA_DATA, result.getData());
                ContextCompat.startForegroundService(this, svcIntent);
                sendBroadcast(new Intent(FloatingControlService.ACTION_START_COUNTDOWN).setPackage(getPackageName()));
            } else {
                sendBroadcast(new Intent(FloatingControlService.ACTION_CANCEL_COUNTDOWN).setPackage(getPackageName()));
            }
            finish();
        });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        launcher.launch(mgr.createScreenCaptureIntent());
    }
}
