package io.github.k8home.bridge.net;

import io.github.k8home.bridge.core.BridgeModels;
import java.util.List;

/**
 * Contract between CarBridgeService and its listeners (bridge.ui, bridge.split).
 */
public interface CarBridgeContract {
    public static final String TRANSPORT_NONE = "NONE";
    public static final String TRANSPORT_BT = "BT";
    public static final String TRANSPORT_WIFI = "WIFI";

    /** Broadcast sent by CarBridgeService whenever connection or NowPlaying changes. */
    public static final String ACTION_STATE = "io.github.k8home.bridge.STATE";
    public static final String EXTRA_CONNECTED = "connected";
    public static final String EXTRA_TRANSPORT = "transport";
    public static final String EXTRA_DEVICE = "device";
    public static final String EXTRA_NOW_PLAYING_JSON = "now_playing_json";
    public static final String EXTRA_APPS_JSON = "apps_json";

    /** Broadcast sent by CarBridgeService on phone notification post/dismiss or config change. */
    public static final String ACTION_NOTIFICATION = "io.github.k8home.bridge.NOTIFICATION";
    public static final String ACTION_NOTIF_STATE = "io.github.k8home.bridge.NOTIF_STATE";
    public static final String EXTRA_NOTIF_EVENT = "event";
    public static final String EXTRA_NOTIF_KEY = "key";
    public static final String EXTRA_NOTIF_JSON = "notif_json";
    public static final String EXTRA_NOTIF_CONFIG_JSON = "notif_config_json";

    /** Emulator/dev-only intent extra to open a loopback TCP listener without Bluetooth hardware. */
    public static final String ACTION_START_DEV_TCP = "io.github.k8home.bridge.DEV_TCP";
    public static final String EXTRA_DEV_TCP_PORT = "port";

    /** Delivered on the Android main thread. */
    public interface Listener {
        void onConnectionChanged(boolean connected, String transport, String deviceName);
        void onAppsUpdated(List<BridgeModels.AppEntry> apps);
        void onNowPlaying(BridgeModels.NowPlaying np);
        void onQueueUpdated(BridgeModels.QueueList queue);
        void onBrowseResult(BridgeModels.BrowseResp resp);
        void onArtLoaded(String artHash, byte[] jpeg);
        void onLyricsLoaded(BridgeModels.LyricsResp resp);
        void onNotificationsChanged();
        void onError(String message);
    }

    /** Exposed by CarBridgeService.LocalBinder to bridge.ui and bridge.split. */
    public interface Actions {
        boolean isConnected();
        String getTransport();
        String getDeviceName();
        List<BridgeModels.AppEntry> getApps();
        BridgeModels.NowPlaying getNowPlaying();
        BridgeModels.QueueList getQueue();
        byte[] getCachedArt(String artHash);
        void requestArt(String artHash);
        void requestLyrics(String title, String artist, long durationMs);
        void requestLyrics(String title, String artist, long durationMs, boolean forceRefresh);
        BridgeModels.LyricsResp getCachedLyrics(String key);
        void requestBrowse(String pkg, String parentId, int offset, int limit);
        void playItem(String pkg, String mediaId, long queueId);
        void searchPlay(String pkg, String query);
        void sendControl(String action, String pkg, long value);
        BridgeModels.NotifConfig getNotifConfig();
        void updateNotifConfig(BridgeModels.NotifConfig config);
        boolean isFollowStockPrivacy();
        void setFollowStockPrivacy(boolean follow);
        boolean isStockPrivacyActive();
        void showTestNotification();
        List<BridgeModels.PhoneNotification> getNotificationHistory();
        int getUnreadNotifCount();
        void markNotificationsRead();
        void clearNotificationHistory(String pkgFilter);
        void sendNotifReply(String key, String text);
        void setListener(Listener listener);
        void addListener(Listener listener);
        void removeListener(Listener listener);
    }
}
