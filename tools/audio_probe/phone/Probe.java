package io.github.k8probe.phone;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import java.util.Locale;

public final class Probe extends Service {
    static final String[] names = {"Spotify", "Apple Music", "자체 신호"};
    static final String[] packages = {"com.spotify.music", "com.apple.android.music", "io.github.k8probe.phone"};
    static volatile Probe current;
    static volatile boolean visible;
    volatile String live = "준비 중";
    volatile float[] peaks = new float[96];
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private volatile boolean done;
    private volatile AudioRecord recorder;
    private int index;
    private long start;
    private String events = "";
    private volatile String summary = "아직 표본 없음";
    private final MediaProjection.Callback callback = new MediaProjection.Callback() {
        public void onStop() { finish("시스템 또는 사용자 종료"); }
    };

    public IBinder onBind(Intent intent) { return null; }

    public int onStartCommand(Intent request, int flags, int id) {
        if (current != null) return START_NOT_STICKY;
        current = this;
        start = SystemClock.elapsedRealtime();
        index = request.getIntExtra("index", 0);
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("measure", "재생 진단", NotificationManager.IMPORTANCE_LOW));
            PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, Main.class),
                    PendingIntent.FLAG_IMMUTABLE);
            Notification note = new Notification.Builder(this, "measure")
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle(names[index] + " 재생 진단 중")
                    .setContentText("눌러서 결과 확인 및 종료").setContentIntent(open).build();
            startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            Intent grant = request.getParcelableExtra("grant");
            projection = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(Activity.RESULT_OK, grant);
            projection.registerCallback(callback, main);
            int uid = getPackageManager().getApplicationInfo(packages[index], 0).uid;
            AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUid(uid).addMatchingUsage(AudioAttributes.USAGE_MEDIA).build();
            new Thread(() -> measure(config), "pcm-probe").start();
            main.postDelayed(() -> finish("30분 제한 도달"), 1800000L);
        } catch (Exception e) { finish(e.getClass().getSimpleName()); }
        return START_NOT_STICKY;
    }

    private String state() {
        return (getSystemService(PowerManager.class).isInteractive() ? "화면 켜짐" : "화면 꺼짐")
                + (getSystemService(KeyguardManager.class).isKeyguardLocked() ? " · 잠금" : "")
                + (visible ? " · 전경" : " · 배경")
                + " · " + getResources().getConfiguration().smallestScreenWidthDp + "dp";
    }

    private long seconds() { return (SystemClock.elapsedRealtime() - start) / 1000; }

    private void measure(AudioPlaybackCaptureConfiguration config) {
        AudioRecord input = null;
        AudioTrack tone = null;
        Meter meter = new Meter();
        String reason = "30분 완료";
        try {
            int rate = 48000;
            AudioFormat format = new AudioFormat.Builder().setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
            short[] data = new short[rate / 5];
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, format.getEncoding());
            input = new AudioRecord.Builder().setAudioPlaybackCaptureConfig(config).setAudioFormat(format)
                    .setBufferSizeInBytes(Math.max(min, data.length * 4)).build();
            input.startRecording();
            recorder = input;
            if (done) return;
            if (index == 2) tone = reference();
            String previous = "";
            while (!done && seconds() < 1800) {
                int n = input.read(data, 0, data.length, AudioRecord.READ_BLOCKING);
                if (n != data.length) { reason = "읽기 중단 (" + n + ")"; break; }
                meter.read(data, n);
                peaks = meter.peaks.clone();
                String state = state();
                if (!previous.equals(state)) {
                    previous = state;
                    events = seconds() + "초 " + state + "\n" + events;
                    if (events.length() > 200) events = events.substring(0, 200);
                }
                summary = meter.summary() + "\n" + events;
                live = String.format(Locale.KOREA, "%s  ·  %d초  ·  %s\nPCM 16 bit  ·  %d Hz  ·  %d채널\n%.1f dBFS  ·  %s\n%s",
                        names[index], seconds(), state, input.getSampleRate(), input.getChannelCount(),
                        meter.db, meter.quiet >= 20 ? "무음 지속" : meter.quiet > 0 ? "낮은 신호" : "신호 감지", meter.summary());
                if (index == 2 && meter.blocks >= 50) { reason = "자체 시험 완료"; break; }
            }
        } catch (RuntimeException e) {
            reason = e.getClass().getSimpleName();
        } finally {
            if (tone != null) tone.release();
            recorder = null;
            if (input != null) input.release();
            final String end = reason;
            main.post(() -> finish(end));
        }
    }

    private AudioTrack reference() {
        short[] tone = new short[48000 * 5];
        for (int i = 0; i < tone.length; i++)
            tone[i] = (short)(800 * Math.sin(2 * Math.PI * 440 * i / 48000));
        AudioTrack track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).build()).setAudioFormat(new AudioFormat.Builder()
                .setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(tone.length * 2).build();
        track.write(tone, 0, tone.length);
        track.play();
        return track;
    }

    void finish(String reason) {
        if (done) return;
        done = true;
        main.removeCallbacksAndMessages(null);
        AudioRecord active = recorder;
        if (active != null) {
            try { active.stop(); } catch (IllegalStateException ignored) { /* Read already ended. */ }
        }
        if (projection != null) {
            projection.unregisterCallback(callback);
            projection.stop();
        }
        getSharedPreferences("measure", 0).edit().putString(packages[index],
                seconds() + "초 · " + reason + "\n" + state() + "\n" + summary).apply();
        current = null;
        stopForeground(true);
        stopSelf();
    }

    public void onDestroy() {
        finish("서비스 종료");
        super.onDestroy();
    }
}
