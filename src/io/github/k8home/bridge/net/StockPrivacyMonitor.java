package io.github.k8home.bridge.net;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.provider.Settings;

/**
 * Read-only observer for Gen5W stock passenger privacy mode
 * (content://com.android.contacts_bt/profile_privacy_mode + ACTION_PRIVACY_MODE_CHANGED_ALERT).
 * Reflects the car's own "passenger seat occupied + privacy setting ON" state and k8home phone
 * privacy toggle with zero vehicle writes.
 *
 * The provider lives in another process and can be slow, so it is asked on one background thread only.
 * {@link #isActive()} never waits. The listener may be called on that thread or on the main thread.
 */
final class StockPrivacyMonitor {
    static final String ACTION_PRIVACY_CHANGED =
            "android.bluetooth.intent.action.ACTION_PRIVACY_MODE_CHANGED_ALERT";
    private static final Uri PRIVACY_URI =
            Uri.parse("content://com.android.contacts_bt/profile_privacy_mode");

    interface Listener {
        void onStockPrivacyChanged(boolean active);
    }

    private final Context ctx;
    private final Listener listener;
    private boolean registered;
    private volatile boolean active;
    private HandlerThread thread;
    private Handler worker;
    /** Raised by every broadcast and by stop(): an answer asked for before that is out of date. */
    private int generation;

    private final Runnable query = new Runnable() {
        @Override public void run() {
            int asked;
            synchronized (StockPrivacyMonitor.this) { asked = generation; }
            Boolean queried = queryProvider();
            synchronized (StockPrivacyMonitor.this) {
                if (queried != null && worker != null && asked == generation) update(queried.booleanValue());
            }
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || !ACTION_PRIVACY_CHANGED.equals(intent.getAction())) return;
            synchronized (StockPrivacyMonitor.this) {
                if (worker == null) return;
                generation++;
                if (intent.hasExtra("privacy_mode")) update(intent.getBooleanExtra("privacy_mode", false));
            }
            refreshAsync();
        }
    };

    StockPrivacyMonitor(Context context, Listener listener) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        synchronized (this) {
            if (worker == null) {
                thread = new HandlerThread("stock-privacy", Process.THREAD_PRIORITY_BACKGROUND);
                thread.start();
                worker = new Handler(thread.getLooper());
            }
        }
        if (registered) return;
        try {
            ctx.registerReceiver(receiver, new IntentFilter(ACTION_PRIVACY_CHANGED));
            registered = true;
        } catch (RuntimeException ignored) { }
        refreshAsync();
    }

    void stop() {
        synchronized (this) {
            generation++;
            if (worker != null) worker.removeCallbacksAndMessages(null);
            if (thread != null) thread.quit();
            worker = null;
            thread = null;
        }
        if (!registered) return;
        try {
            ctx.unregisterReceiver(receiver);
        } catch (RuntimeException ignored) { }
        registered = false;
    }

    /** Last known state; returns at once. */
    boolean isActive() {
        return active;
    }

    /**
     * Asks the stock provider again in the background; requests still waiting are merged into one.
     * Keeps the current state on emulators without contacts_bt.
     */
    synchronized void refreshAsync() {
        if (worker == null) return;
        worker.removeCallbacks(query);
        worker.post(query);
    }

    /** Called with the lock held so that two changes can never reach the listener in the wrong order. */
    private void update(boolean next) {
        boolean changed = (active != next);
        active = next;
        if (changed && listener != null) listener.onStockPrivacyChanged(next);
    }

    /** Returns null when the stock BluetoothContactsProvider is unavailable (e.g. emulator). */
    private Boolean queryProvider() {
        Cursor cursor = null;
        try {
            String user = String.valueOf(Settings.System.getInt(
                    ctx.getContentResolver(), "user_profile_driver", 1));
            cursor = ctx.getContentResolver().query(
                    PRIVACY_URI, null, null, new String[] {user, "1", "read"}, null);
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getInt(0) == 1;
            }
        } catch (RuntimeException ignored) {
            // Provider absent or permission unavailable on non-stock / emulator environments.
        } finally {
            if (cursor != null) {
                try { cursor.close(); } catch (RuntimeException ignored) { }
            }
        }
        return null;
    }
}
