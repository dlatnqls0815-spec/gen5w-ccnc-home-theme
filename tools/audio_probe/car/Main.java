package io.github.k8probe.car;

import android.app.Activity;
import android.media.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public final class Main extends Activity implements AudioManager.OnAudioFocusChangeListener {
    private AudioManager manager;
    private AudioTrack track;
    private TextView state;

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        manager = (AudioManager)getSystemService(AUDIO_SERVICE);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        column.setBackgroundColor(0xff101926);
        setContentView(column);
        label(column, "K8    /    AUDIO LAB     +     STREAM_MUSIC", 16, 0xff6fe5d2);
        label(column, "차량 오디오 출력 시험", 30, 0xffffffff);
        label(column, "정차 후 낮은 볼륨에서 사용하세요.  440 Hz 시험음이 5초간 재생됩니다.", 18, 0xffbecbdd);
        LinearLayout row = new LinearLayout(this);
        column.addView(row, -2, -2);
        button(row, "44.1 kHz", 44100);
        button(row, "48 kHz", 48000);
        button(row, "중지", 0);
        state = label(column, "대기 중", 19, 0xff6fe5d2);
        label(column, "기본 출력 " + AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
                + " Hz    ·    스피커 출력은 직접 확인하세요", 16, 0xffbecbdd);
    }

    private TextView label(LinearLayout parent, String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(size);
        view.setPadding(0,12,0,12);
        parent.addView(view, -2, -2);
        return view;
    }

    private void button(LinearLayout row, String text, final int rate) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(20);
        b.setPadding(60,18,60,18);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stop("중지됨");
                if (rate > 0) play(rate);
            }
        });
        row.addView(b);
    }

    private void play(int rate) {
        if (manager.requestAudioFocus(this, AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            state.setText("오디오 포커스 거부");
            return;
        }
        try {
            short[] pcm = new short[rate * 5 * 2];
            int frames = pcm.length / 2;
            for (int i=0; i<frames; i++) {
                double fade = Math.min(1.0, Math.min(i, frames-1-i) / (rate * .03));
                pcm[2*i] = pcm[2*i+1] = (short)(800 * fade * Math.sin(2*Math.PI*440*i/rate));
            }
            track = new AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT, pcm.length * 2, AudioTrack.MODE_STATIC);
            if (track.write(pcm, 0, pcm.length) != pcm.length) {
                stop("PCM 쓰기 실패");
                return;
            }
            final AudioTrack active = track;
            active.play();
            state.setText("재생 요청   ·   " + rate + " Hz   ·   PCM 16 bit 스테레오");
            state.postDelayed(new Runnable() {
                public void run() {
                    if (active == track) stop("종료   ·   재생 헤드 " + active.getPlaybackHeadPosition() + " 프레임");
                }
            }, 5300);
        } catch (RuntimeException e) { stop(e.getClass().getSimpleName()); }
    }

    private void stop(String msg) {
        if (track != null) {
            track.release();
            track = null;
        }
        manager.abandonAudioFocus(this);
        state.setText(msg);
    }

    public void onAudioFocusChange(int focus) {
        if (focus < 0) stop("오디오 포커스 변경으로 중지");
    }
    protected void onPause() { stop("화면 전환으로 중지"); super.onPause(); }
}
