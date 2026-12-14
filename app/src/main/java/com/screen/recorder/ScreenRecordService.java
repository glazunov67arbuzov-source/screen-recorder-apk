package com.screen.recorder;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.WindowManager;
import android.content.pm.ServiceInfo;
import android.widget.Toast;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public class ScreenRecordService extends Service {

    public static final String ACTION_PREPARE = "com.screen.recorder.PREPARE";
    public static final String ACTION_BEGIN_CAPTURE = "com.screen.recorder.BEGIN_CAPTURE";
    public static final String ACTION_PAUSE = "com.screen.recorder.PAUSE";
    public static final String ACTION_RESUME = "com.screen.recorder.RESUME";
    public static final String ACTION_STOP = "com.screen.recorder.STOP";

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_DATA = "data";

    private static final String CHANNEL_ID = "screen_record_channel";
    private static final int NOTIF_ID = 202;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private Surface inputSurface;

    private MediaCodec videoCodec;
    private MediaCodec audioCodec;
    private MediaMuxer muxer;

    private int videoTrackIndex = -1;
    private int audioTrackIndex = -1;
    private boolean muxerStarted = false;
    private final Object muxerLock = new Object();

    private final AtomicBoolean isRecording = new AtomicBoolean(false);
    private final AtomicBoolean isPaused = new AtomicBoolean(false);
    private boolean hasAudio = false;

    private File tempFile;
    private Thread videoThread;
    private Thread audioThread;

    private int width = 1080;
    private int height = 1920;
    private int dpi = 320;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        switch (intent.getAction()) {
            case ACTION_PREPARE:
                createNotificationChannel();
                int fgType = Build.VERSION.SDK_INT >= 29
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    : 0;
                ServiceCompat.startForeground(this, NOTIF_ID, buildNotification("Подготовка к записи..."), fgType);
                int code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
                Intent data = Build.VERSION.SDK_INT >= 33
                    ? intent.getParcelableExtra(EXTRA_DATA, Intent.class)
                    : intent.getParcelableExtra(EXTRA_DATA);
                if (data != null) {
                    MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                    mediaProjection = mgr.getMediaProjection(code, data);
                    if (mediaProjection != null) {
                        mediaProjection.registerCallback(new MediaProjection.Callback() {
                            @Override
                            public void onStop() {
                                if (isRecording.get()) {
                                    stopCaptureAndSave();
                                }
                            }
                        }, new Handler(Looper.getMainLooper()));
                    }
                }
                break;
            case ACTION_BEGIN_CAPTURE:
                startCapture();
                break;
            case ACTION_PAUSE:
                pauseCapture();
                break;
            case ACTION_RESUME:
                resumeCapture();
                break;
            case ACTION_STOP:
                stopCaptureAndSave();
                break;
        }
        return START_NOT_STICKY;
    }

    private void startCapture() {
        if (mediaProjection == null) return;
        resolveDimensions();

        int fps = RecorderPrefs.getFps(this);
        String q = RecorderPrefs.getQuality(this);
        int bitrate = RecorderPrefs.QUALITY_NATIVE.equals(q) ? 20_000_000
            : (RecorderPrefs.QUALITY_720.equals(q) ? 8_000_000 : 16_000_000);

        String mime = RecorderPrefs.FORMAT_HEVC.equals(RecorderPrefs.getFormat(this))
            ? MediaFormat.MIMETYPE_VIDEO_HEVC
            : MediaFormat.MIMETYPE_VIDEO_AVC;

        String audioMode = RecorderPrefs.getAudio(this);
        hasAudio = !RecorderPrefs.AUDIO_NONE.equals(audioMode);

        try {
            tempFile = new File(getCacheDir(), "rec_" + System.currentTimeMillis() + ".mp4");
            muxer = new MediaMuxer(tempFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            videoTrackIndex = -1;
            audioTrackIndex = -1;
            muxerStarted = false;

            MediaFormat vFormat = MediaFormat.createVideoFormat(mime, width, height);
            vFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            vFormat.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            vFormat.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            vFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

            videoCodec = MediaCodec.createEncoderByType(mime);
            videoCodec.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            inputSurface = videoCodec.createInputSurface();
            videoCodec.start();

            if (hasAudio) {
                MediaFormat aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 1);
                aFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                aFormat.setInteger(MediaFormat.KEY_BIT_RATE, 128_000);
                aFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
                audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                audioCodec.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                audioCodec.start();
            }

            virtualDisplay = mediaProjection.createVirtualDisplay(
                "ScreenRecorderDisplay",
                width, height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface, null, null
            );

            isRecording.set(true);
            isPaused.set(false);
            updateNotification("Идёт запись экрана");

            videoThread = new Thread(this::drainVideoLoop);
            videoThread.start();
            if (hasAudio) {
                audioThread = new Thread(() -> recordAndDrainAudioLoop(mediaProjection, audioMode));
                audioThread.start();
            }
        } catch (Exception e) {
            new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(this, "Ошибка запуска записи: " + e.getMessage(), Toast.LENGTH_LONG).show()
            );
            stopCaptureAndSave();
        }
    }

    private void resolveDimensions() {
        WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        dpi = dm.densityDpi;
        int nativeW = dm.widthPixels;
        int nativeH = dm.heightPixels;

        String q = RecorderPrefs.getQuality(this);
        int targetShort = RecorderPrefs.QUALITY_720.equals(q) ? 720
            : (RecorderPrefs.QUALITY_1080.equals(q) ? 1080 : Math.min(nativeW, nativeH));
        int shortSide = Math.min(nativeW, nativeH);
        float scale = shortSide > targetShort ? ((float) targetShort / shortSide) : 1f;
        width = ((int) (nativeW * scale)) & ~1;
        height = ((int) (nativeH * scale)) & ~1;
    }

    private void drainVideoLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (isRecording.get()) {
            int outIdx = videoCodec.dequeueOutputBuffer(info, 10_000);
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    videoTrackIndex = muxer.addTrack(videoCodec.getOutputFormat());
                    tryStartMuxer();
                }
            } else if (outIdx >= 0) {
                ByteBuffer buf = videoCodec.getOutputBuffer(outIdx);
                if (buf != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                    synchronized (muxerLock) {
                        if (muxerStarted) {
                            buf.position(info.offset);
                            buf.limit(info.offset + info.size);
                            muxer.writeSampleData(videoTrackIndex, buf, info);
                        }
                    }
                }
                videoCodec.releaseOutputBuffer(outIdx, false);
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void recordAndDrainAudioLoop(MediaProjection proj, String audioMode) {
        int sampleRate = 44100;
        int minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(minBuf * 2, 4096);

        AudioRecord internalRec = null;
        AudioRecord micRec = null;

        try {
            if (Build.VERSION.SDK_INT >= 29 &&
                (RecorderPrefs.AUDIO_INTERNAL.equals(audioMode) || RecorderPrefs.AUDIO_BOTH.equals(audioMode))) {
                AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(proj)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
                internalRec = new AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(cfg)
                    .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build())
                    .setBufferSizeInBytes(bufSize)
                    .build();
                internalRec.startRecording();
            }

            if (RecorderPrefs.AUDIO_BOTH.equals(audioMode) || (internalRec == null && RecorderPrefs.AUDIO_INTERNAL.equals(audioMode))) {
                micRec = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                if (micRec.getState() == AudioRecord.STATE_INITIALIZED) {
                    micRec.startRecording();
                } else {
                    micRec.release();
                    micRec = null;
                }
            }

            int pcmSamples = 1024;
            short[] intShorts = new short[pcmSamples];
            short[] micShorts = new short[pcmSamples];
            byte[] outBytes = new byte[pcmSamples * 2];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long totalSamples = 0L;

            while (isRecording.get()) {
                int n1 = internalRec != null ? internalRec.read(intShorts, 0, pcmSamples) : 0;
                int n2 = micRec != null ? micRec.read(micShorts, 0, pcmSamples) : 0;
                int count = Math.max(0, Math.max(n1, n2));

                if (isPaused.get() || count == 0) {
                    drainAudioCodec(info);
                    continue;
                }

                for (int i = 0; i < count; i++) {
                    int s1 = i < n1 ? intShorts[i] : 0;
                    int s2 = i < n2 ? micShorts[i] : 0;
                    int mixed = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, s1 + s2));
                    outBytes[i * 2] = (byte) (mixed & 0xFF);
                    outBytes[i * 2 + 1] = (byte) ((mixed >> 8) & 0xFF);
                }

                int inIdx = audioCodec.dequeueInputBuffer(10_000);
                if (inIdx >= 0) {
                    ByteBuffer inBuf = audioCodec.getInputBuffer(inIdx);
                    if (inBuf != null) {
                        inBuf.clear();
                        inBuf.put(outBytes, 0, count * 2);
                    }
                    long ptsUs = totalSamples * 1_000_000L / sampleRate;
                    totalSamples += count;
                    audioCodec.queueInputBuffer(inIdx, 0, count * 2, ptsUs, 0);
                }

                drainAudioCodec(info);
            }
        } catch (Exception ignored) {
        } finally {
            try { if (internalRec != null) { internalRec.stop(); internalRec.release(); } } catch (Exception ignored) {}
            try { if (micRec != null) { micRec.stop(); micRec.release(); } } catch (Exception ignored) {}
        }
    }

    private void drainAudioCodec(MediaCodec.BufferInfo info) {
        while (true) {
            int outIdx = audioCodec.dequeueOutputBuffer(info, 0);
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (muxerLock) {
                    audioTrackIndex = muxer.addTrack(audioCodec.getOutputFormat());
                    tryStartMuxer();
                }
            } else if (outIdx >= 0) {
                ByteBuffer buf = audioCodec.getOutputBuffer(outIdx);
                if (buf != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                    synchronized (muxerLock) {
                        if (muxerStarted) {
                            buf.position(info.offset);
                            buf.limit(info.offset + info.size);
                            muxer.writeSampleData(audioTrackIndex, buf, info);
                        }
                    }
                }
                audioCodec.releaseOutputBuffer(outIdx, false);
            } else {
                break;
            }
        }
    }

    private void tryStartMuxer() {
        if (muxerStarted) return;
        boolean ready = videoTrackIndex >= 0 && (!hasAudio || audioTrackIndex >= 0);
        if (ready) {
            muxer.start();
            muxerStarted = true;
        }
    }

    private void pauseCapture() {
        isPaused.set(true);
        if (virtualDisplay != null) virtualDisplay.setSurface(null);
        updateNotification("Запись на паузе");
    }

    private void resumeCapture() {
        isPaused.set(false);
        if (virtualDisplay != null) virtualDisplay.setSurface(inputSurface);
        updateNotification("Идёт запись экрана");
    }

    private void stopCaptureAndSave() {
        isRecording.set(false);
        try { if (videoThread != null) videoThread.join(1500); } catch (Exception ignored) {}
        try { if (audioThread != null) audioThread.join(1500); } catch (Exception ignored) {}

        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Exception ignored) {}
        try { if (videoCodec != null) { videoCodec.stop(); videoCodec.release(); } } catch (Exception ignored) {}
        try { if (audioCodec != null) { audioCodec.stop(); audioCodec.release(); } } catch (Exception ignored) {}
        try { if (inputSurface != null) inputSurface.release(); } catch (Exception ignored) {}
        try {
            if (muxer != null) {
                if (muxerStarted) muxer.stop();
                muxer.release();
            }
        } catch (Exception ignored) {}
        try { if (mediaProjection != null) mediaProjection.stop(); } catch (Exception ignored) {}

        boolean saved = saveToGallery(tempFile);
        if (tempFile != null) tempFile.delete();

        new Handler(Looper.getMainLooper()).post(() -> {
            Toast.makeText(
                this,
                saved ? "Видео сохранено в Галерею!" : "Не удалось сохранить видео",
                Toast.LENGTH_LONG
            ).show();
            startService(new Intent(this, FloatingControlService.class).setAction(FloatingControlService.ACTION_RECORDING_STOPPED));
        });
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private boolean saveToGallery(File file) {
        if (file == null || !file.exists() || file.length() == 0L) return false;
        String name = "ScreenRec_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
                values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ScreenRecorder");
                values.put(MediaStore.Video.Media.IS_PENDING, 1);

                android.net.Uri uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return false;
                try (OutputStream out = getContentResolver().openOutputStream(uri);
                     FileInputStream in = new FileInputStream(file)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                }
                values.clear();
                values.put(MediaStore.Video.Media.IS_PENDING, 0);
                getContentResolver().update(uri, values, null, null);
                return true;
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "ScreenRecorder");
                dir.mkdirs();
                File dest = new File(dir, name);
                try (FileInputStream in = new FileInputStream(file);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                }
                return true;
            }
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Запись экрана", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    private void updateNotification(String text) {
        getSystemService(NotificationManager.class).notify(NOTIF_ID, buildNotification(text));
    }

    private Notification buildNotification(String text) {
        PendingIntent stopIntent = PendingIntent.getService(
            this, 0,
            new Intent(this, ScreenRecordService.class).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        );
        return new NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Запись экрана")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .addAction(android.R.drawable.ic_media_pause, "Стоп", stopIntent)
            .setOngoing(true)
            .build();
    }
}
