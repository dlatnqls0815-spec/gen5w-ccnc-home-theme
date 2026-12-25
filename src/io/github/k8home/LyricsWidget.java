package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

public final class LyricsWidget extends SplitWidget {
    private StockMedia media;
    private StockLyrics lyrics;
    private boolean listening, enabled;
    private volatile String request;
    private int requestSec;
    private String raw;
    private int offset;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || !listening) return;
            String action = intent.getAction();
            if (PopupGuardService.BT_POSITION.equals(action)) {
                Object p = intent.getExtras() == null ? null : intent.getExtras().get("POSITION");
                if ("bt".equals(media.source) && p instanceof Number && ((Number)p).longValue() >= 0)
                    js("position(" + ((Number)p).longValue() + ")");
                return;
            }
            if (StockMedia.usbTuneCandidate(action, intent.getExtras(), media) != null) return;
            StockMedia next = media.update(action, intent.getExtras());
            if (next != media) {
                media = next;
                refresh();
            }
        }
    };

    private static volatile String cachedTrackKey;

    @Override String page() { return "lyrics"; }
    @Override boolean useJpeg() { return true; }
    @Override long pollIntervalMs() {
        return (media != null && Boolean.TRUE.equals(media.playing) && raw != null) ? 350 : 1500;
    }
    @Override boolean allowInstantCache() {
        StockMedia m = HomeActivity.widgetMedia();
        if (m == null || cachedTrackKey == null) return false;
        return cachedTrackKey.equals(m.title + "\n" + m.artist);
    }
    @Override void startData() {
        media = HomeActivity.widgetMedia();
        if (media != null) cachedTrackKey = key();
        lyrics = new StockLyrics(this);
        StockMedia.syncModeOwnerFromMode(StockRadio.currentMode(this));
        IntentFilter filter = new IntentFilter(PopupGuardService.BT_POSITION);
        StockMedia.addActions(filter);
        registerReceiver(receiver, filter);
        listening = true;
        refresh();
        sendBroadcast(new Intent(StockMedia.REQUEST));
    }
    @Override void stopData() {
        request = null;
        requestSec = 0;
        raw = null;
        if (listening) {
            try { unregisterReceiver(receiver); } catch (IllegalArgumentException ignored) { }
        }
        listening = false;
        media = null;
        lyrics = null;
    }
    private String key() { return media.title + "\n" + media.artist; }
    private void refresh() {
        cachedTrackKey = key();
        enabled = ThemePrefs.lyrics(this);
        js("lyricsEnabled(" + enabled + ")");
        js("media(" + quote(media.title) + "," + quote(media.artist) + "," + Boolean.TRUE.equals(media.playing)
                + "," + media.position + "," + media.duration + "," + quote(media.source) + "," + quote(media.usbAlbum) + ")");
        if (!enabled || media.placeholderTitle || media.title.isEmpty()
                || !media.source.matches("bt|usb|melon|genie|aa|carplay")) {
            request = raw = null;
            requestSec = 0;
            return;
        }
        final String key = key();
        final String track = media.source + "\n" + key;
        final int sec = media.duration > 0 ? (int) (media.duration / 1000) : 0;
        boolean sameTrack = track.equals(request);
        if (sameTrack && (requestSec > 0 || sec <= 0)) return;
        request = track;
        requestSec = sec;
        if (!sameTrack) raw = null;
        // Identity also rejects a late callback after leaving and reopening the same song.
        lyrics.request(key, media.title.trim(), media.artist.trim(), sec,
                new StockLyrics.Visibility() {
                    @Override public boolean active() { return request == track; }
                }, new StockLyrics.Callback() {
                    @Override public void done(final String done, final String json) {
                        ui.post(new Runnable() {
                            @Override public void run() {
                                if (request != track || !key.equals(done)) return;
                                raw = json;
                                publish();
                            }
                        });
                    }
                });
    }
    private void publish() {
        offset = StockLyrics.offset(this, key());
        js("lyrics(" + quote(key()) + "," + quote(StockLyrics.withOffset(this, key(), raw)) + ")");
    }
    @Override void beforeFrame() {
        if (enabled != ThemePrefs.lyrics(this)) refresh();
        else if (raw != null && offset != StockLyrics.offset(this, key())) publish();
    }
}
