package com.screen.recorder;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private TextView tvPermStatus;

    private final ActivityResultLauncher<String[]> permLauncher =
        registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), res -> {
            updateStatusText();
            tryLaunchOverlayMenu();
        });

    private final ActivityResultLauncher<Intent> overlayLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), res -> {
            updateStatusText();
            if (Settings.canDrawOverlays(this)) {
                tryLaunchOverlayMenu();
            }
        });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvPermStatus = findViewById(R.id.tvPermStatus);
        Button btnOverlayMenu = findViewById(R.id.btnOverlayMenu);

        setupSettingsUi();
        updateStatusText();

        btnOverlayMenu.setOnClickListener(v -> requestPermissionsAndStartOverlay());
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatusText();
    }

    private void setupSettingsUi() {
        RadioGroup rgQuality = findViewById(R.id.rgQuality);
        String q = RecorderPrefs.getQuality(this);
        if (RecorderPrefs.QUALITY_NATIVE.equals(q)) rgQuality.check(R.id.rbQualNative);
        else if (RecorderPrefs.QUALITY_720.equals(q)) rgQuality.check(R.id.rbQual720);
        else rgQuality.check(R.id.rbQual1080);

        rgQuality.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rbQualNative) RecorderPrefs.setQuality(this, RecorderPrefs.QUALITY_NATIVE);
            else if (checkedId == R.id.rbQual720) RecorderPrefs.setQuality(this, RecorderPrefs.QUALITY_720);
            else RecorderPrefs.setQuality(this, RecorderPrefs.QUALITY_1080);
        });

        RadioGroup rgFps = findViewById(R.id.rgFps);
        rgFps.check(RecorderPrefs.getFps(this) == 30 ? R.id.rbFps30 : R.id.rbFps60);
        rgFps.setOnCheckedChangeListener((group, checkedId) ->
            RecorderPrefs.setFps(this, checkedId == R.id.rbFps30 ? 30 : 60)
        );

        RadioGroup rgFormat = findViewById(R.id.rgFormat);
        rgFormat.check(RecorderPrefs.FORMAT_HEVC.equals(RecorderPrefs.getFormat(this)) ? R.id.rbFmtHevc : R.id.rbFmtH264);
        rgFormat.setOnCheckedChangeListener((group, checkedId) ->
            RecorderPrefs.setFormat(this, checkedId == R.id.rbFmtHevc ? RecorderPrefs.FORMAT_HEVC : RecorderPrefs.FORMAT_H264)
        );

        RadioGroup rgAudio = findViewById(R.id.rgAudio);
        String a = RecorderPrefs.getAudio(this);
        if (RecorderPrefs.AUDIO_BOTH.equals(a)) rgAudio.check(R.id.rbAudioBoth);
        else if (RecorderPrefs.AUDIO_NONE.equals(a)) rgAudio.check(R.id.rbAudioNone);
        else rgAudio.check(R.id.rbAudioInternal);

        rgAudio.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rbAudioBoth) RecorderPrefs.setAudio(this, RecorderPrefs.AUDIO_BOTH);
            else if (checkedId == R.id.rbAudioNone) RecorderPrefs.setAudio(this, RecorderPrefs.AUDIO_NONE);
            else RecorderPrefs.setAudio(this, RecorderPrefs.AUDIO_INTERNAL);
        });

        CheckBox cbHide = findViewById(R.id.cbHideInVideo);
        cbHide.setChecked(RecorderPrefs.isHideInVideo(this));
        cbHide.setOnCheckedChangeListener((btn, isChecked) -> RecorderPrefs.setHideInVideo(this, isChecked));
    }

    private void requestPermissionsAndStartOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разрешите показ поверх других окон", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
            overlayLauncher.launch(intent);
            return;
        }

        List<String> needed = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }

        if (!needed.isEmpty()) {
            permLauncher.launch(needed.toArray(new String[0]));
        } else {
            tryLaunchOverlayMenu();
        }
    }

    private void tryLaunchOverlayMenu() {
        if (!Settings.canDrawOverlays(this)) return;
        ContextCompat.startForegroundService(this, new Intent(this, FloatingControlService.class));
        Toast.makeText(this, "Мини-меню добавлено на экран", Toast.LENGTH_SHORT).show();
    }

    private void updateStatusText() {
        boolean overlayOk = Settings.canDrawOverlays(this);
        boolean audioOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean notifOk = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        tvPermStatus.setText(
            "Поверх окон: " + (overlayOk ? "✅" : "❌") +
            "  |  Микрофон: " + (audioOk ? "✅" : "❌") +
            "  |  Уведомления: " + (notifOk ? "✅" : "❌")
        );
    }
}
