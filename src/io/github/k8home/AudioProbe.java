package io.github.k8home;

import android.app.Activity;
import android.app.Dialog;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Five-second STREAM_MUSIC diagnostic. Never changes routing or volume. */
final class AudioProbe extends Dialog implements AudioManager.OnAudioFocusChangeListener {
    private static final int MUSIC = AudioManager.STREAM_MUSIC;
    private final AudioManager audio;
    private final TextView status;
    private AudioTrack track;
    private boolean focused;
    private int rate;
    private long deadline;

    AudioProbe(Activity host) {
        super(host, android.R.style.Theme_Holo_Dialog_NoActionBar);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        audio = (AudioManager) host.getSystemService(Activity.AUDIO_SERVICE);
        LinearLayout panel = new LinearLayout(getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setBackgroundColor(0xff101926);
        panel.setPadding(dp(26), dp(16), dp(26), dp(16));
        label(panel, "오디오 출력 시험", 24, 0xffffffff);
        label(panel, "정차 후 음량을 낮추세요. 440 Hz 시험음이 5초간 나옵니다.", 16, 0xffc5d2df);
        LinearLayout row = new LinearLayout(getContext());
        panel.addView(row, -2, -2);
        button(row, "44.1 kHz", 44100);
        button(row, "48 kHz", 48000);
        button(row, "중지", 0);
        button(row, "닫기", -1);
        status = label(panel, "", 17, 0xff6fe5d2);
        label(panel, "PCM 16 bit 스테레오   ·   스피커에서 소리가 나는지 확인하세요.", 15, 0xffc5d2df);
        setContentView(panel);
    }

    private int dp(int n) { return Math.round(n * getContext().getResources().getDisplayMetrics().density); }

    private TextView label(LinearLayout parent, String text, int size, int color) {
        TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, dp(6), 0, dp(6));
        parent.addView(view, -2, -2);
        return view;
    }

    private void button(LinearLayout row, String text, final int hz) {
        Button button = new Button(getContext());
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(18);
        button.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (hz < 0) dismiss();
                else if (hz == 0) stop("직접 중지");
                else play(hz);
            }
        });
        row.addView(button, dp(122), dp(62));
    }

    protected void onStart() {
        super.onStart();
        status.setText("대기 중   ·   Android 기본 출력 " + AudioTrack.getNativeOutputSampleRate(MUSIC) + " Hz");
    }

    private boolean busy() {
        return PopupGuardService.callActive || audio.getMode() != AudioManager.MODE_NORMAL;
    }

    private void play(int hz) {
        stop("주파수 변경");
        rate = hz;
        try {
            if (busy()) { stop("통화 또는 다른 오디오 사용 중"); return; }
            focused = audio.requestAudioFocus(this, MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            if (!focused) { stop("오디오 포커스 거부"); return; }
            // Repeat 100 ms (44 whole cycles) in memory. Fade both edges over 30 ms.
            int frames = rate * 5;
            short[] pcm = new short[frames * 2];
            int period = rate / 10;
            for (int i = 0; i < frames; i++) {
                short sample = i < period ? (short)(800 * Math.sin(2 * Math.PI * 440 * i / rate))
                        : pcm[2 * (i - period)];
                pcm[2*i] = pcm[2*i+1] = sample;
            }
            int fade = rate * 3 / 100;
            for (int i = 0; i < fade * 2; i++) {
                int j = pcm.length - 1 - i;
                pcm[i] = (short)(pcm[i] * (i/2) / fade);
                pcm[j] = (short)(pcm[j] * (i/2) / fade);
            }
            track = new AudioTrack(MUSIC, rate, AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT, pcm.length * 2, AudioTrack.MODE_STATIC);
            if (track.write(pcm, 0, pcm.length) != pcm.length) { stop("PCM 쓰기 실패"); return; }
            track.play();
            deadline = android.os.SystemClock.elapsedRealtime() + 12000L;
            Log.i("K8Diag", "AudioProbe start stream=music pcm16 stereo rate=" + rate
                    + " native=" + AudioTrack.getNativeOutputSampleRate(MUSIC)
                    + " volume=" + audio.getStreamVolume(MUSIC) + "/" + audio.getStreamMaxVolume(MUSIC));
            status.setText(rate + " Hz   ·   재생 요청");
            status.postDelayed(check, 200);
        } catch (RuntimeException e) { stop("재생 오류 " + e.getClass().getSimpleName()); }
    }

    private final Runnable check = new Runnable() {
        public void run() {
            if (track == null) return;
            if (busy()) { stop("다른 오디오 사용 중"); return; }
            if (track.getPlaybackHeadPosition() >= rate * 5) { stop("시험 종료"); return; }
            if (android.os.SystemClock.elapsedRealtime() >= deadline) { stop("시간 초과"); return; }
            status.postDelayed(this, 200);
        }
    };

    private void stop(String reason) {
        status.removeCallbacks(check);
        int frames = 0;
        if (track != null) {
            frames = track.getPlaybackHeadPosition();
            track.release();
            track = null;
        }
        if (focused) {
            focused = false;
            audio.abandonAudioFocus(this);
        }
        if (rate != 0) {
            Log.i("K8Diag", "AudioProbe stop rate=" + rate + " frames=" + frames + "/" + rate*5 + " " + reason);
            status.setText(reason + "   ·   " + frames + " / " + rate*5 + " 프레임");
            rate = 0;
        }
    }

    public void onAudioFocusChange(int change) {
        if (change < 0) stop("오디오 포커스 변경");
    }

    protected void onStop() { stop("화면 닫힘"); super.onStop(); }
}
