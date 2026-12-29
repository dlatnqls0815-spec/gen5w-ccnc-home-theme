package io.github.k8home.bridge.split;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Receives PendingIntent taps from the HMG split-screen RemoteViews widget. */
public final class SplitWidgetReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !MediaSplitWidgetService.ACTION_CLICK.equals(intent.getAction())) return;
        String cmd = intent.getStringExtra(MediaSplitWidgetService.EXTRA_CMD);
        if (cmd != null) MediaSplitWidgetService.dispatchClick(context, cmd);
    }
}
