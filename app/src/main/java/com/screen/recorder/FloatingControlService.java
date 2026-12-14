package com.screen.recorder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.CountDownTimer;
import android.os.IBinder;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.content.pm.ServiceInfo;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

public class FloatingControlService extends Service implements SensorEventListener {

    public static final String ACTION_START_COUNTDOWN = "com.screen.recorder.START_COUNTDOWN";
    public static final String ACTION_CANCEL_COUNTDOWN = "com.screen.recorder.CANCEL_COUNTDOWN";
    public static final String ACTION_RECORDING_STOPPED = "com.screen.recorder.RECORDING_STOPPED";
    private static final String CHANNEL_ID = "floating_controls_channel";
    private static final int NOTIF_ID = 101;

    private WindowManager wm;
    private View rootView;
    private WindowManager.LayoutParams params;

    private LinearLayout pillContainer;
    private FrameLayout btnRecStop;
    private View stopSquare;
    private TextView tvTimer;
    private TextView btnPause;
    private TextView btnSettings;
    private TextView btnClose;
    private View invisibleTapZone;

    private boolean isCountingDown = false;
    private boolean isRecording = false;
    private boolean isPaused = false;
    private CountDownTimer countDownTimer;
    private SensorManager sensorManager;
    private long lastShakeTime = 0L;

    private int initialX, initialY;
    private float touchX, touchY;
    private boolean moved;

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            switch (intent.getAction()) {
                case ACTION_START_COUNTDOWN:
                    startCountdown();
                    break;
                case ACTION_CANCEL_COUNTDOWN:
                case ACTION_RECORDING_STOPPED:
                    resetToIdleUi();
                    break;
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification());

        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        rootView = LayoutInflater.from(this).inflate(R.layout.floating_menu, null);

        pillContainer = rootView.findViewById(R.id.pillContainer);
        btnRecStop = rootView.findViewById(R.id.btnRecStop);
        stopSquare = rootView.findViewById(R.id.stopSquare);
        tvTimer = rootView.findViewById(R.id.tvTimer);
        btnPause = rootView.findViewById(R.id.btnPause);
        btnSettings = rootView.findViewById(R.id.btnSettings);
        btnClose = rootView.findViewById(R.id.btnClose);
        invisibleTapZone = rootView.findViewById(R.id.invisibleTapZone);

        params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 40;
        params.y = 260;

        setupDragAndClicks();
        wm.addView(rootView, params);

        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_START_COUNTDOWN);
        filter.addAction(ACTION_CANCEL_COUNTDOWN);
        filter.addAction(ACTION_RECORDING_STOPPED);
        ContextCompat.registerReceiver(this, stateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);

        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            Sensor accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (accel != null) {
                sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_UI);
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case ACTION_START_COUNTDOWN:
                    startCountdown();
                    break;
                case ACTION_CANCEL_COUNTDOWN:
                case ACTION_RECORDING_STOPPED:
                    resetToIdleUi();
                    break;
            }
        }
        return START_NOT_STICKY;
    }

    private void setupDragAndClicks() {
        pillContainer.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    initialX = params.x;
                    initialY = params.y;
                    touchX = event.getRawX();
                    touchY = event.getRawY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) (event.getRawX() - touchX);
                    int dy = (int) (event.getRawY() - touchY);
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) moved = true;
                    params.x = initialX + dx;
                    params.y = initialY + dy;
                    wm.updateViewLayout(rootView, params);
                    return true;
                default:
                    return moved;
            }
        });

        btnRecStop.setOnClickListener(v -> {
            if (isCountingDown) return;
            if (!isRecording) {
                Intent permIntent = new Intent(this, ProjectionPermissionActivity.class);
                permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(permIntent);
            } else {
                stopRecording();
            }
        });

        btnPause.setOnClickListener(v -> {
            if (!isRecording) return;
            isPaused = !isPaused;
            btnPause.setText(isPaused ? "▶" : "⏸");
            String act = isPaused ? ScreenRecordService.ACTION_PAUSE : ScreenRecordService.ACTION_RESUME;
            startService(new Intent(this, ScreenRecordService.class).setAction(act));
        });

        btnSettings.setOnClickListener(v -> {
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
        });

        btnClose.setOnClickListener(v -> {
            if (isRecording) stopRecording();
            stopSelf();
        });

        invisibleTapZone.setOnClickListener(v -> {
            if (isRecording) {
                invisibleTapZone.setVisibility(View.GONE);
                pillContainer.setVisibility(View.VISIBLE);
            }
        });
    }

    private void startCountdown() {
        isCountingDown = true;
        btnSettings.setVisibility(View.GONE);
        btnClose.setVisibility(View.GONE);
        tvTimer.setVisibility(View.VISIBLE);
        tvTimer.setText("3");

        if (countDownTimer != null) countDownTimer.cancel();
        countDownTimer = new CountDownTimer(3000, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                int sec = Math.max(1, (int) ((millisUntilFinished + 999) / 1000));
                tvTimer.setText(String.valueOf(sec));
            }

            @Override
            public void onFinish() {
                isCountingDown = false;
                isRecording = true;
                isPaused = false;
                tvTimer.setVisibility(View.GONE);
                stopSquare.setVisibility(View.VISIBLE);
                btnPause.setVisibility(View.VISIBLE);
                btnPause.setText("⏸");

                startService(new Intent(FloatingControlService.this, ScreenRecordService.class)
                    .setAction(ScreenRecordService.ACTION_BEGIN_CAPTURE));

                if (RecorderPrefs.isHideInVideo(FloatingControlService.this)) {
                    pillContainer.setVisibility(View.GONE);
                    invisibleTapZone.setVisibility(View.VISIBLE);
                }
            }
        }.start();
    }

    private void stopRecording() {
        startService(new Intent(this, ScreenRecordService.class).setAction(ScreenRecordService.ACTION_STOP));
        resetToIdleUi();
    }

    private void resetToIdleUi() {
        if (countDownTimer != null) countDownTimer.cancel();
        isCountingDown = false;
        isRecording = false;
        isPaused = false;

        pillContainer.setVisibility(View.VISIBLE);
        invisibleTapZone.setVisibility(View.GONE);
        stopSquare.setVisibility(View.GONE);
        tvTimer.setVisibility(View.GONE);
        btnPause.setVisibility(View.GONE);
        btnSettings.setVisibility(View.VISIBLE);
        btnClose.setVisibility(View.VISIBLE);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!isRecording || !RecorderPrefs.isHideInVideo(this) || event == null) return;
        double g = Math.sqrt(
            event.values[0] * event.values[0] +
            event.values[1] * event.values[1] +
            event.values[2] * event.values[2]
        );
        if (g > 24.0) {
            long now = System.currentTimeMillis();
            if (now - lastShakeTime > 1200) {
                lastShakeTime = now;
                if (pillContainer.getVisibility() == View.GONE) {
                    invisibleTapZone.setVisibility(View.GONE);
                    pillContainer.setVisibility(View.VISIBLE);
                }
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (countDownTimer != null) countDownTimer.cancel();
        if (sensorManager != null) sensorManager.unregisterListener(this);
        try { unregisterReceiver(stateReceiver); } catch (Exception ignored) {}
        try { wm.removeView(rootView); } catch (Exception ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Мини-меню", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Запись экрана")
            .setContentText("Мини-меню активно поверх экрана")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setOngoing(true)
            .build();
    }
}
