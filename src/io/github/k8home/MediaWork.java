package io.github.k8home;

import android.os.Handler;
import android.os.HandlerThread;

import java.util.HashMap;
import java.util.Map;

/** Serializes OEM media commands; each action keeps at most one waiting command. */
final class MediaWork {
    static final Handler HANDLER;

    static {
        HandlerThread thread = new HandlerThread("k8home-media");
        thread.start();
        HANDLER = new Handler(thread.getLooper());
    }

    private final Map<String, Runnable> pending = new HashMap<>();

    synchronized void submit(final String action, Runnable command) {
        if (pending.put(action, command) != null) return;
        HANDLER.post(new Runnable() {
            @Override public void run() {
                final Runnable next;
                synchronized (MediaWork.this) {
                    next = pending.remove(action);
                }
                next.run();
            }
        });
    }
}
