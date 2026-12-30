package io.github.k8home.bridge.net;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayDeque;

/**
 * Plays the PCM the phone sends over the authenticated Wi-Fi link through the normal music output.
 * The phone keeps playing in real time, so sound that cannot be heard right now is dropped, never saved up.
 */
final class WifiAudioPlayer implements AudioManager.OnAudioFocusChangeListener {
    static final int RATE = 48000, FRAME_BYTES = 4;
    static final String WAITING = "waiting", PLAYING = "playing", YIELD = "yield", CALL = "call", ERROR = "error";
    /** Sound held back before playing, and the most that may pile up after a slow moment. */
    private static final int START_MS = 400, MAX_MS = 1200;
    private static final String TAG = "MediaBridge";

    interface Host {
        /** A call or anything else that must not be played over. */
        boolean busy();
        /** Any thread. */
        void onAudioState(String state, int delayMs, int gaps, long dropped);
    }

    private final AudioManager audio;
    private final Host host;
    private final Object lock = new Object();
    private final ArrayDeque<byte[]> queue = new ArrayDeque<byte[]>();   // guarded by lock
    private int queued;                                                  // guarded by lock
    /** quiet: the phone said its music went silent, so running empty is not a gap. */
    private boolean closed, focused, yielded, held, ducked, quiet;       // guarded by lock
    private volatile String state = WAITING;
    private volatile int delayMs;
    private int gaps;
    private long dropped;
    private final Thread thread;

    WifiAudioPlayer(Context context, Host host) {
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        this.host = host;
        thread = new Thread(new Runnable() { public void run() { loop(); } }, "bridge-audio");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    static int ms(long bytes) { return (int) (bytes * 1000 / FRAME_BYTES / RATE); }

    /** How far the sound in the car runs behind the phone. Zero when nothing is heard. */
    int delayMs() { return PLAYING.equals(state) ? delayMs : 0; }

    /** True while Wi-Fi audio is actively playing through AudioTrack. */
    boolean isPlaying() { return PLAYING.equals(state); }

    /** Called on the link's read thread. Never blocks. An empty block means the phone's music went silent. */
    void data(byte[] pcm) {
        if (pcm.length % FRAME_BYTES != 0) return;
        synchronized (lock) {
            if (closed) return;
            if (pcm.length == 0) { quiet = true; return; }
            // Another source took over: stay quiet until the phone's music stopped and was started again.
            if (quiet) yielded = false;
            quiet = false;
            if (yielded || held) { dropped += pcm.length; return; }
            queue.add(pcm);
            queued += pcm.length;
            if (ms(queued) > MAX_MS) {
                while (ms(queued) > START_MS) {
                    int n = queue.poll().length;
                    queued -= n;
                    dropped += n;
                }
            }
            lock.notifyAll();
        }
    }

    void close() {
        synchronized (lock) {
            closed = true;
            clear();
            lock.notifyAll();
        }
    }

    private void clear() {
        queue.clear();
        queued = 0;
    }

    @Override public void onAudioFocusChange(int change) {
        synchronized (lock) {
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                focused = false;
                yielded = true;
                held = ducked = false;
                clear();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                held = true;
                clear();
            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                ducked = true;
            } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
                held = ducked = false;
            }
            lock.notifyAll();
        }
        Log.i(TAG, "wifi audio focus " + change);
    }

    private void report(String next) {
        if (next.equals(state)) return;
        state = next;
        Log.i(TAG, "wifi audio " + next + " delay=" + delayMs + "ms gaps=" + gaps + " dropped=" + ms(dropped) + "ms");
        host.onAudioState(next, delayMs, gaps, dropped);
    }

    private void loop() {
        AudioTrack track = null;
        long written = 0;
        int trackMs = 0;
        boolean filling = true, wasDucked = false, busy = false;
        long busyAt = 0;
        try {
            while (true) {
                byte[] pcm = null;
                boolean duck, give, hold, needFocus = false, expected;
                synchronized (lock) {
                    if (closed) return;
                    // While the track still has sound left, a late packet is not a gap yet: look again shortly.
                    if (filling && ms(queued) < START_MS) lock.wait();
                    else if (queue.isEmpty()) lock.wait(20);
                    if (closed) return;
                    expected = quiet;
                    give = yielded;
                    hold = held;
                    duck = ducked;
                    if (!give && !hold && (!filling || ms(queued) >= START_MS)) {
                        // Start close to the phone, whatever piled up while waiting.
                        while (filling && ms(queued) > START_MS + 100) {
                            int n = queue.poll().length;
                            queued -= n;
                            dropped += n;
                        }
                        if (!focused) needFocus = !queue.isEmpty();
                        else if ((pcm = queue.poll()) != null) queued -= pcm.length;
                    }
                }
                long now = SystemClock.elapsedRealtime();
                if (now - busyAt >= 200) { busyAt = now; busy = host.busy(); }
                if (busy) {
                    synchronized (lock) { clear(); }
                    if (track != null) { track.pause(); track.flush(); written = 0; }
                    filling = true;
                    report(CALL);
                    Thread.sleep(200);
                    continue;
                }
                if (give || hold) {
                    if (track != null) { track.pause(); track.flush(); written = 0; }
                    filling = true;
                    report(give ? YIELD : WAITING);
                    continue;
                }
                if (needFocus) {
                    boolean ok = audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                            == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
                    synchronized (lock) {
                        focused = ok;
                        if (!ok) clear();
                    }
                    if (!ok) { report(YIELD); Thread.sleep(500); }
                    continue;
                }
                if (pcm == null) {
                    if (!filling && (track == null || written - (track.getPlaybackHeadPosition() & 0xffffffffL) < RATE / 20)) {
                        // Nearly run dry (the mixer never takes the last bit). Collect a little again before going on.
                        filling = true;
                        if (!expected) gaps++;
                        if (track != null) { track.pause(); track.flush(); written = 0; }
                        report(WAITING);
                    }
                    continue;
                }
                if (track == null) {
                    int bytes = Math.max(RATE * FRAME_BYTES / 5, 2 * AudioTrack.getMinBufferSize(RATE,
                            AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT));
                    track = new AudioTrack(AudioManager.STREAM_MUSIC, RATE, AudioFormat.CHANNEL_OUT_STEREO,
                            AudioFormat.ENCODING_PCM_16BIT, bytes, AudioTrack.MODE_STREAM);
                    trackMs = ms(bytes);
                }
                if (filling || duck != wasDucked) {
                    float v = duck ? 0.25f : 1f;
                    track.setStereoVolume(v, v);
                    wasDucked = duck;
                }
                if (filling) {
                    filling = false;
                    track.play();
                }
                int n = track.write(pcm, 0, pcm.length);
                if (n < 0) throw new IllegalStateException("write " + n);
                written += n / FRAME_BYTES;
                int waiting;
                synchronized (lock) { waiting = queued; }
                delayMs = ms(waiting) + trackMs;
                report(PLAYING);
            }
        } catch (InterruptedException ended) {
            // Only close() ends this thread.
        } catch (RuntimeException e) {
            Log.w(TAG, "wifi audio", e);
            synchronized (lock) { closed = true; clear(); }
            report(ERROR);
        } finally {
            if (track != null) track.release();
            audio.abandonAudioFocus(this);
        }
    }
}
