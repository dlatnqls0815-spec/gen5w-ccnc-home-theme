package io.github.k8home.bridge.net;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Settings;

/**
 * Read-only observer for Gen5W stock passenger privacy mode
 * (content://com.android.contacts_bt/profile_privacy_mode + ACTION_PRIVACY_MODE_CHANGED_ALERT).
 * Reflects the car's own "passenger seat occupied + privacy setting ON" state and k8home phone
 * privacy toggle with zero vehicle writes.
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

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || !ACTION_PRIVACY_CHANGED.equals(intent.getAction())) return;
            Boolean queried = queryProvider();
            boolean next = queried != null
                    ? queried.booleanValue()
                    : intent.getBooleanExtra("privacy_mode", false);
            update(next);
        }
    };

    StockPrivacyMonitor(Context context, Listener listener) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        if (registered) return;
        try {
            ctx.registerReceiver(receiver, new IntentFilter(ACTION_PRIVACY_CHANGED));
            registered = true;
        } catch (RuntimeException ignored) { }
        refresh();
    }

    void stop() {
        if (!registered) return;
        try {
            ctx.unregisterReceiver(receiver);
        } catch (RuntimeException ignored) { }
        registered = false;
    }

    boolean isActive() {
        return active;
    }

    /** Re-queries the stock provider if available; keeps current state on emulators without contacts_bt. */
    boolean refresh() {
        Boolean queried = queryProvider();
        if (queried != null) update(queried.booleanValue());
        return active;
    }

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
