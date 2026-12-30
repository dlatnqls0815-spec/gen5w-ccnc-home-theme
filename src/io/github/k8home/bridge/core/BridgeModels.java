package io.github.k8home.bridge.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shared immutable data models and JSON codecs for ccNC Media Bridge protocol v1. */
public final class BridgeModels {
    public static final String PKG_YT_MUSIC = "com.google.android.apps.youtube.music";
    public static final String PKG_MELON = "com.iloen.melon";
    public static final String PKG_GENIE = "com.ktmusic.geniemusic";
    public static final String PKG_SPOTIFY = "com.spotify.music";
    public static final String PKG_FLO = "skplanet.musicmate";
    public static final String PKG_BUGS = "com.neowiz.android.bugs";
    public static final String PKG_VIBE = "com.naver.vibe";
    public static final String PKG_SAMSUNG_MUSIC = "com.sec.android.app.music";
    public static final String PKG_APPLE_MUSIC = "com.apple.android.music";
    public static final String PKG_YOUTUBE = "com.google.android.youtube";

    public static final String MODE_BROWSE = "BROWSE";
    public static final String MODE_QUEUE_ONLY = "QUEUE_ONLY";
    public static final String MODE_SEARCH_ONLY = "SEARCH_ONLY";

    public static final String LAYOUT_CARDS = "cards";
    public static final String LAYOUT_TRACKS = "tracks";
    public static final String PREFIX_SEARCH_BROWSE = "search:";

    private BridgeModels() {}

    /** Priority rank for left rail ordering (YouTube Music, Melon, Genie, Spotify first). */
    public static int priorityRank(String pkg) {
        if (PKG_YT_MUSIC.equals(pkg)) return 0;
        if (PKG_MELON.equals(pkg)) return 1;
        if (PKG_GENIE.equals(pkg)) return 2;
        if (PKG_SPOTIFY.equals(pkg)) return 3;
        if (PKG_FLO.equals(pkg)) return 4;
        if (PKG_BUGS.equals(pkg)) return 5;
        if (PKG_VIBE.equals(pkg)) return 6;
        if (PKG_SAMSUNG_MUSIC.equals(pkg)) return 7;
        if (PKG_APPLE_MUSIC.equals(pkg)) return 8;
        if (PKG_YOUTUBE.equals(pkg)) return 9;
        return 100;
    }

    public static String defaultAppLabel(String pkg) {
        if (PKG_YT_MUSIC.equals(pkg)) return "유튜브 뮤직";
        if (PKG_MELON.equals(pkg)) return "멜론";
        if (PKG_GENIE.equals(pkg)) return "지니";
        if (PKG_SPOTIFY.equals(pkg)) return "스포티파이";
        if (PKG_FLO.equals(pkg)) return "플로";
        if (PKG_BUGS.equals(pkg)) return "벅스";
        if (PKG_VIBE.equals(pkg)) return "바이브";
        if (PKG_SAMSUNG_MUSIC.equals(pkg)) return "삼성 뮤직";
        if (PKG_APPLE_MUSIC.equals(pkg)) return "애플 뮤직";
        if (PKG_YOUTUBE.equals(pkg)) return "유튜브";
        return pkg == null ? "" : pkg;
    }

    private static String nn(String s) { return s == null ? "" : s; }

    public static final class Hello {
        public final String role; // "car" or "phone"
        public final String deviceName;
        public final int protocolVersion;
        public final int capabilities;
        public final String appVersion;

        public Hello(String role, String deviceName, int protocolVersion, int capabilities, String appVersion) {
            this.role = nn(role);
            this.deviceName = nn(deviceName);
            this.protocolVersion = protocolVersion;
            this.capabilities = capabilities;
            this.appVersion = nn(appVersion);
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("role", role);
            m.put("deviceName", deviceName);
            m.put("protocolVersion", protocolVersion);
            m.put("capabilities", capabilities);
            m.put("appVersion", appVersion);
            return MiniJson.stringify(m);
        }

        public static Hello fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new Hello(
                MiniJson.str(m, "role", ""),
                MiniJson.str(m, "deviceName", ""),
                MiniJson.numInt(m, "protocolVersion", 1),
                MiniJson.numInt(m, "capabilities", 0),
                MiniJson.str(m, "appVersion", "")
            );
        }
    }

    public static final class AppEntry {
        public final String pkg;
        public final String label;
        public final boolean canBrowse;
        public final boolean hasQueue;
        public final boolean active;
        public final String mode;

        public AppEntry(String pkg, String label, boolean canBrowse, boolean hasQueue, boolean active, String mode) {
            this.pkg = nn(pkg);
            this.label = label == null || label.isEmpty() ? defaultAppLabel(pkg) : label;
            this.canBrowse = canBrowse;
            this.hasQueue = hasQueue;
            this.active = active;
            this.mode = mode == null || mode.isEmpty()
                ? (canBrowse ? MODE_BROWSE : hasQueue ? MODE_QUEUE_ONLY : MODE_SEARCH_ONLY) : mode;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("pkg", pkg);
            m.put("label", label);
            m.put("canBrowse", canBrowse);
            m.put("hasQueue", hasQueue);
            m.put("active", active);
            m.put("mode", mode);
            return m;
        }

        public static AppEntry fromMap(Map<String, Object> m) {
            return new AppEntry(
                MiniJson.str(m, "pkg", ""),
                MiniJson.str(m, "label", ""),
                MiniJson.bool(m, "canBrowse", false),
                MiniJson.bool(m, "hasQueue", false),
                MiniJson.bool(m, "active", false),
                MiniJson.str(m, "mode", "")
            );
        }

        public static String listToJson(List<AppEntry> apps) {
            List<Object> arr = new ArrayList<Object>();
            if (apps != null) {
                for (AppEntry a : apps) arr.add(a.toMap());
            }
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("apps", arr);
            return MiniJson.stringify(m);
        }

        public static List<AppEntry> listFromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            List<Object> arr = MiniJson.arr(m, "apps");
            List<AppEntry> out = new ArrayList<AppEntry>(arr.size());
            for (Object o : arr) out.add(fromMap(MiniJson.obj(o)));
            return out;
        }
    }

    public static final class BrowseItem {
        public final String mediaId;
        public final String title;
        public final String subtitle;
        public final String artHash;
        public final boolean browsable;
        public final boolean playable;
        public final long durationMs;

        public BrowseItem(String mediaId, String title, String subtitle, String artHash,
                boolean browsable, boolean playable, long durationMs) {
            this.mediaId = nn(mediaId);
            this.title = nn(title);
            this.subtitle = nn(subtitle);
            this.artHash = nn(artHash);
            this.browsable = browsable;
            this.playable = playable;
            this.durationMs = Math.max(0L, durationMs);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("mediaId", mediaId);
            m.put("title", title);
            m.put("subtitle", subtitle);
            m.put("artHash", artHash);
            m.put("browsable", browsable);
            m.put("playable", playable);
            m.put("durationMs", durationMs);
            return m;
        }

        public static BrowseItem fromMap(Map<String, Object> m) {
            return new BrowseItem(
                MiniJson.str(m, "mediaId", ""),
                MiniJson.str(m, "title", ""),
                MiniJson.str(m, "subtitle", ""),
                MiniJson.str(m, "artHash", ""),
                MiniJson.bool(m, "browsable", false),
                MiniJson.bool(m, "playable", false),
                MiniJson.numLong(m, "durationMs", 0L)
            );
        }
    }

    public static final class BrowseReq {
        public final String pkg;
        public final String parentId; // "" means root
        public final int offset;
        public final int limit;

        public BrowseReq(String pkg, String parentId, int offset, int limit) {
            this.pkg = nn(pkg);
            this.parentId = nn(parentId);
            this.offset = Math.max(0, offset);
            this.limit = limit <= 0 ? 50 : Math.min(limit, 100);
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("pkg", pkg);
            m.put("parentId", parentId);
            m.put("offset", offset);
            m.put("limit", limit);
            return MiniJson.stringify(m);
        }

        public static BrowseReq fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new BrowseReq(
                MiniJson.str(m, "pkg", ""),
                MiniJson.str(m, "parentId", ""),
                MiniJson.numInt(m, "offset", 0),
                MiniJson.numInt(m, "limit", 50)
            );
        }
    }

    public static final class BrowseFilter {
        public final String id;
        public final String label;
        public final boolean active;

        public BrowseFilter(String id, String label, boolean active) {
            this.id = nn(id);
            this.label = nn(label);
            this.active = active;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", id);
            m.put("label", label);
            m.put("active", active);
            return m;
        }

        public static BrowseFilter fromMap(Map<String, Object> m) {
            return new BrowseFilter(
                MiniJson.str(m, "id", ""),
                MiniJson.str(m, "label", ""),
                MiniJson.bool(m, "active", false)
            );
        }
    }

    public static final class BrowseSection {
        public final String title;
        public final String layout; // LAYOUT_CARDS ("cards") or LAYOUT_TRACKS ("tracks")
        public final List<BrowseItem> items;

        public BrowseSection(String title, String layout, List<BrowseItem> items) {
            this.title = nn(title);
            this.layout = LAYOUT_CARDS.equals(layout) ? LAYOUT_CARDS : LAYOUT_TRACKS;
            this.items = items == null ? Collections.<BrowseItem>emptyList()
                : Collections.unmodifiableList(new ArrayList<BrowseItem>(items));
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("title", title);
            m.put("layout", layout);
            List<Object> arr = new ArrayList<Object>(items.size());
            for (BrowseItem it : items) arr.add(it.toMap());
            m.put("items", arr);
            return m;
        }

        public static BrowseSection fromMap(Map<String, Object> m) {
            List<Object> arr = MiniJson.arr(m, "items");
            List<BrowseItem> list = new ArrayList<BrowseItem>(arr.size());
            for (Object o : arr) list.add(BrowseItem.fromMap(MiniJson.obj(o)));
            return new BrowseSection(
                MiniJson.str(m, "title", ""),
                MiniJson.str(m, "layout", LAYOUT_TRACKS),
                list
            );
        }
    }

    public static final class BrowseResp {
        public final String pkg;
        public final String parentId;
        public final String parentTitle;
        public final boolean ok;
        public final String error;
        public final int total;
        public final int offset;
        public final List<BrowseItem> items;
        public final List<BrowseFilter> filters;
        public final List<BrowseSection> sections;

        public BrowseResp(String pkg, String parentId, String parentTitle, boolean ok, String error,
                int total, int offset, List<BrowseItem> items) {
            this(pkg, parentId, parentTitle, ok, error, total, offset, items, null, null);
        }

        public BrowseResp(String pkg, String parentId, String parentTitle, boolean ok, String error,
                int total, int offset, List<BrowseItem> items,
                List<BrowseFilter> filters, List<BrowseSection> sections) {
            this.pkg = nn(pkg);
            this.parentId = nn(parentId);
            this.parentTitle = nn(parentTitle);
            this.ok = ok;
            this.error = nn(error);
            this.total = Math.max(0, total);
            this.offset = Math.max(0, offset);
            this.items = items == null ? Collections.<BrowseItem>emptyList() : Collections.unmodifiableList(new ArrayList<BrowseItem>(items));
            this.filters = filters == null ? Collections.<BrowseFilter>emptyList() : Collections.unmodifiableList(new ArrayList<BrowseFilter>(filters));
            this.sections = sections == null ? Collections.<BrowseSection>emptyList() : Collections.unmodifiableList(new ArrayList<BrowseSection>(sections));
        }

        public boolean hasSections() { return !sections.isEmpty(); }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("pkg", pkg);
            m.put("parentId", parentId);
            m.put("parentTitle", parentTitle);
            m.put("ok", ok);
            m.put("error", error);
            m.put("total", total);
            m.put("offset", offset);
            List<Object> arr = new ArrayList<Object>(items.size());
            for (BrowseItem it : items) arr.add(it.toMap());
            m.put("items", arr);
            if (!filters.isEmpty()) {
                List<Object> farr = new ArrayList<Object>(filters.size());
                for (BrowseFilter f : filters) farr.add(f.toMap());
                m.put("filters", farr);
            }
            if (!sections.isEmpty()) {
                List<Object> sarr = new ArrayList<Object>(sections.size());
                for (BrowseSection s : sections) sarr.add(s.toMap());
                m.put("sections", sarr);
            }
            return MiniJson.stringify(m);
        }

        public static BrowseResp fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            List<Object> arr = MiniJson.arr(m, "items");
            List<BrowseItem> list = new ArrayList<BrowseItem>(arr.size());
            for (Object o : arr) list.add(BrowseItem.fromMap(MiniJson.obj(o)));
            List<Object> farr = MiniJson.arr(m, "filters");
            List<BrowseFilter> flist = new ArrayList<BrowseFilter>(farr.size());
            for (Object o : farr) flist.add(BrowseFilter.fromMap(MiniJson.obj(o)));
            List<Object> sarr = MiniJson.arr(m, "sections");
            List<BrowseSection> slist = new ArrayList<BrowseSection>(sarr.size());
            for (Object o : sarr) slist.add(BrowseSection.fromMap(MiniJson.obj(o)));
            return new BrowseResp(
                MiniJson.str(m, "pkg", ""),
                MiniJson.str(m, "parentId", ""),
                MiniJson.str(m, "parentTitle", ""),
                MiniJson.bool(m, "ok", false),
                MiniJson.str(m, "error", ""),
                MiniJson.numInt(m, "total", list.size()),
                MiniJson.numInt(m, "offset", 0),
                list,
                flist,
                slist
            );
        }
    }

    public static final class QueueEntry {
        public final long queueId;
        public final String mediaId;
        public final String title;
        public final String artist;
        public final String artHash;
        public final long durationMs;

        public QueueEntry(long queueId, String mediaId, String title, String artist, String artHash, long durationMs) {
            this.queueId = queueId;
            this.mediaId = nn(mediaId);
            this.title = nn(title);
            this.artist = nn(artist);
            this.artHash = nn(artHash);
            this.durationMs = Math.max(0L, durationMs);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("queueId", queueId);
            m.put("mediaId", mediaId);
            m.put("title", title);
            m.put("artist", artist);
            m.put("artHash", artHash);
            m.put("durationMs", durationMs);
            return m;
        }

        public static QueueEntry fromMap(Map<String, Object> m) {
            return new QueueEntry(
                MiniJson.numLong(m, "queueId", -1L),
                MiniJson.str(m, "mediaId", ""),
                MiniJson.str(m, "title", ""),
                MiniJson.str(m, "artist", ""),
                MiniJson.str(m, "artHash", ""),
                MiniJson.numLong(m, "durationMs", 0L)
            );
        }
    }

    public static final class QueueList {
        public final String pkg;
        public final long activeQueueId;
        public final List<QueueEntry> items;

        public QueueList(String pkg, long activeQueueId, List<QueueEntry> items) {
            this.pkg = nn(pkg);
            this.activeQueueId = activeQueueId;
            this.items = items == null ? Collections.<QueueEntry>emptyList() : Collections.unmodifiableList(new ArrayList<QueueEntry>(items));
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("pkg", pkg);
            m.put("activeQueueId", activeQueueId);
            List<Object> arr = new ArrayList<Object>(items.size());
            for (QueueEntry e : items) arr.add(e.toMap());
            m.put("items", arr);
            return MiniJson.stringify(m);
        }

        public static QueueList fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            List<Object> arr = MiniJson.arr(m, "items");
            List<QueueEntry> list = new ArrayList<QueueEntry>(arr.size());
            for (Object o : arr) list.add(QueueEntry.fromMap(MiniJson.obj(o)));
            return new QueueList(
                MiniJson.str(m, "pkg", ""),
                MiniJson.numLong(m, "activeQueueId", -1L),
                list
            );
        }
    }

    public static final class NowPlaying {
        public final String pkg;
        public final String appLabel;
        public final String title;
        public final String artist;
        public final String album;
        public final String artHash;
        public final long posMs;
        public final long durMs;
        public final boolean playing;
        public final long updatedAtMs;
        public final int shuffle; // 0=off, 1=on
        public final int repeat;  // 0=off, 1=one, 2=all
        public final String browseMode;
        public final boolean liked;
        public final boolean canLike;
        public final String likeLabel; // e.g. "좋아요", "별표", "즐겨찾기"

        public NowPlaying(String pkg, String appLabel, String title, String artist, String album,
                String artHash, long posMs, long durMs, boolean playing, long updatedAtMs,
                int shuffle, int repeat, String browseMode) {
            this(pkg, appLabel, title, artist, album, artHash, posMs, durMs, playing, updatedAtMs,
                shuffle, repeat, browseMode, false, false, "");
        }

        public NowPlaying(String pkg, String appLabel, String title, String artist, String album,
                String artHash, long posMs, long durMs, boolean playing, long updatedAtMs,
                int shuffle, int repeat, String browseMode, boolean liked, boolean canLike, String likeLabel) {
            this.pkg = nn(pkg);
            this.appLabel = appLabel == null || appLabel.isEmpty() ? defaultAppLabel(pkg) : appLabel;
            this.title = nn(title);
            this.artist = nn(artist);
            this.album = nn(album);
            this.artHash = nn(artHash);
            this.posMs = Math.max(0L, posMs);
            this.durMs = Math.max(0L, durMs);
            this.playing = playing;
            this.updatedAtMs = updatedAtMs;
            this.shuffle = shuffle;
            this.repeat = repeat;
            this.browseMode = nn(browseMode);
            this.liked = liked;
            this.canLike = canLike;
            this.likeLabel = nn(likeLabel);
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("pkg", pkg);
            m.put("appLabel", appLabel);
            m.put("title", title);
            m.put("artist", artist);
            m.put("album", album);
            m.put("artHash", artHash);
            m.put("posMs", posMs);
            m.put("durMs", durMs);
            m.put("playing", playing);
            m.put("updatedAtMs", updatedAtMs);
            m.put("shuffle", shuffle);
            m.put("repeat", repeat);
            m.put("browseMode", browseMode);
            if (liked) m.put("liked", true);
            if (canLike) m.put("canLike", true);
            if (!likeLabel.isEmpty()) m.put("likeLabel", likeLabel);
            return MiniJson.stringify(m);
        }

        public static NowPlaying fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new NowPlaying(
                MiniJson.str(m, "pkg", ""),
                MiniJson.str(m, "appLabel", ""),
                MiniJson.str(m, "title", ""),
                MiniJson.str(m, "artist", ""),
                MiniJson.str(m, "album", ""),
                MiniJson.str(m, "artHash", ""),
                MiniJson.numLong(m, "posMs", 0L),
                MiniJson.numLong(m, "durMs", 0L),
                MiniJson.bool(m, "playing", false),
                MiniJson.numLong(m, "updatedAtMs", 0L),
                MiniJson.numInt(m, "shuffle", 0),
                MiniJson.numInt(m, "repeat", 0),
                MiniJson.str(m, "browseMode", ""),
                MiniJson.bool(m, "liked", false),
                MiniJson.bool(m, "canLike", false),
                MiniJson.str(m, "likeLabel", "")
            );
        }
    }

    public static final class PlayItem {
        public final String pkg;
        public final String mediaId;
        public final long queueId; // >=0 means queue item
        public final String once;  // one ticket per tap; "" from older cars

        public PlayItem(String pkg, String mediaId, long queueId) { this(pkg, mediaId, queueId, ""); }

        public PlayItem(String pkg, String mediaId, long queueId, String once) {
            this.pkg = nn(pkg);
            this.mediaId = nn(mediaId);
            this.queueId = queueId;
            this.once = nn(once);
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("pkg", pkg);
            m.put("mediaId", mediaId);
            m.put("queueId", queueId);
            if (!once.isEmpty()) m.put("once", once);
            return MiniJson.stringify(m);
        }

        public static PlayItem fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new PlayItem(
                MiniJson.str(m, "pkg", ""),
                MiniJson.str(m, "mediaId", ""),
                MiniJson.numLong(m, "queueId", -1L),
                MiniJson.str(m, "once", "")
            );
        }
    }

    public static final class SearchPlay {
        public final String pkg;
        public final String query;

        public SearchPlay(String pkg, String query) {
            this.pkg = nn(pkg);
            this.query = nn(query);
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("pkg", pkg);
            m.put("query", query);
            return MiniJson.stringify(m);
        }

        public static SearchPlay fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new SearchPlay(MiniJson.str(m, "pkg", ""), MiniJson.str(m, "query", ""));
        }
    }

    public static final class ControlCmd {
        public final String action; // play|pause|toggle|next|prev|seekTo|shuffle|repeat|selectApp|refresh
        public final String pkg;
        public final long value;

        public ControlCmd(String action, String pkg, long value) {
            this.action = nn(action);
            this.pkg = nn(pkg);
            this.value = value;
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("action", action);
            m.put("pkg", pkg);
            m.put("value", value);
            return MiniJson.stringify(m);
        }

        public static ControlCmd fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new ControlCmd(
                MiniJson.str(m, "action", ""),
                MiniJson.str(m, "pkg", ""),
                MiniJson.numLong(m, "value", 0L)
            );
        }
    }

    public static final class WifiOffer {
        public final String host;
        public final int port;
        public final String tokenHex;
        public final int expiresSec;

        public WifiOffer(String host, int port, String tokenHex, int expiresSec) {
            this.host = nn(host);
            this.port = port;
            this.tokenHex = nn(tokenHex);
            this.expiresSec = expiresSec;
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("host", host);
            m.put("port", port);
            m.put("tokenHex", tokenHex);
            m.put("expiresSec", expiresSec);
            return MiniJson.stringify(m);
        }

        public static WifiOffer fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new WifiOffer(
                MiniJson.str(m, "host", ""),
                MiniJson.numInt(m, "port", BridgeProtocol.DEFAULT_TCP_PORT),
                MiniJson.str(m, "tokenHex", ""),
                MiniJson.numInt(m, "expiresSec", 60)
            );
        }
    }

    public static final class WifiAuth {
        public final String tokenHex;
        public final String deviceName;

        public WifiAuth(String tokenHex, String deviceName) {
            this.tokenHex = nn(tokenHex);
            this.deviceName = nn(deviceName);
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("tokenHex", tokenHex);
            m.put("deviceName", deviceName);
            return MiniJson.stringify(m);
        }

        public static WifiAuth fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new WifiAuth(
                MiniJson.str(m, "tokenHex", ""),
                MiniJson.str(m, "deviceName", "")
            );
        }
    }

    public static String artReqJson(String hash) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("hash", nn(hash));
        return MiniJson.stringify(m);
    }

    public static String artReqHash(String json) {
        return MiniJson.str(MiniJson.parseObject(json), "hash", "");
    }

    public static String errorJson(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("code", nn(code));
        m.put("message", nn(message));
        return MiniJson.stringify(m);
    }

    public static final class MirrorStart {
        public final int maxWidth;
        public final int maxHeight;
        public final int fps;
        public final int quality;

        public MirrorStart(int maxWidth, int maxHeight, int fps, int quality) {
            this.maxWidth = Math.max(240, Math.min(1280, maxWidth));
            this.maxHeight = Math.max(240, Math.min(1280, maxHeight));
            this.fps = Math.max(1, Math.min(30, fps));
            this.quality = Math.max(25, Math.min(90, quality));
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("maxWidth", maxWidth);
            m.put("maxHeight", maxHeight);
            m.put("fps", fps);
            m.put("quality", quality);
            return MiniJson.stringify(m);
        }

        public static MirrorStart fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new MirrorStart(
                MiniJson.numInt(m, "maxWidth", 720),
                MiniJson.numInt(m, "maxHeight", 720),
                MiniJson.numInt(m, "fps", 12),
                MiniJson.numInt(m, "quality", 62)
            );
        }
    }

    public static final class MirrorTouch {
        public final String action; // tap|swipe|back|home|launchApp
        public final int x;         // normalized 0..10000
        public final int y;         // normalized 0..10000
        public final int x2;
        public final int y2;
        public final int durationMs;
        public final String pkg;

        public MirrorTouch(String action, int x, int y, int x2, int y2, int durationMs, String pkg) {
            this.action = nn(action);
            this.x = Math.max(0, Math.min(10000, x));
            this.y = Math.max(0, Math.min(10000, y));
            this.x2 = Math.max(0, Math.min(10000, x2));
            this.y2 = Math.max(0, Math.min(10000, y2));
            this.durationMs = Math.max(10, Math.min(2000, durationMs));
            this.pkg = nn(pkg);
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("action", action);
            m.put("x", x);
            m.put("y", y);
            m.put("x2", x2);
            m.put("y2", y2);
            m.put("durationMs", durationMs);
            if (!pkg.isEmpty()) m.put("pkg", pkg);
            return MiniJson.stringify(m);
        }

        public static MirrorTouch fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new MirrorTouch(
                MiniJson.str(m, "action", ""),
                MiniJson.numInt(m, "x", 0),
                MiniJson.numInt(m, "y", 0),
                MiniJson.numInt(m, "x2", 0),
                MiniJson.numInt(m, "y2", 0),
                MiniJson.numInt(m, "durationMs", 120),
                MiniJson.str(m, "pkg", "")
            );
        }
    }

    public static final class LyricsReq {
        public final String title;
        public final String artist;
        public final long durationMs;

        public LyricsReq(String title, String artist, long durationMs) {
            this.title = nn(title);
            this.artist = nn(artist);
            this.durationMs = Math.max(0L, durationMs);
        }

        public String cacheKey() { return title.trim() + "\n" + artist.trim(); }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("title", title);
            m.put("artist", artist);
            m.put("durationMs", durationMs);
            return MiniJson.stringify(m);
        }

        public static LyricsReq fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new LyricsReq(
                MiniJson.str(m, "title", ""),
                MiniJson.str(m, "artist", ""),
                MiniJson.numLong(m, "durationMs", 0L)
            );
        }
    }

    public static final class LyricsResp {
        public final String key;
        public final String title;
        public final String artist;
        public final String syncedLrc;
        public final String plain;
        public final String source;
        public final boolean found;

        public LyricsResp(String key, String title, String artist, String syncedLrc,
                String plain, String source, boolean found) {
            this.key = nn(key);
            this.title = nn(title);
            this.artist = nn(artist);
            this.syncedLrc = nn(syncedLrc);
            this.plain = nn(plain);
            this.source = nn(source);
            this.found = found;
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("key", key);
            m.put("title", title);
            m.put("artist", artist);
            if (!syncedLrc.isEmpty()) m.put("syncedLrc", syncedLrc);
            if (!plain.isEmpty()) m.put("plain", plain);
            if (!source.isEmpty()) m.put("source", source);
            m.put("found", found);
            return MiniJson.stringify(m);
        }

        public static LyricsResp fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new LyricsResp(
                MiniJson.str(m, "key", ""),
                MiniJson.str(m, "title", ""),
                MiniJson.str(m, "artist", ""),
                MiniJson.str(m, "syncedLrc", ""),
                MiniJson.str(m, "plain", ""),
                MiniJson.str(m, "source", ""),
                MiniJson.bool(m, "found", false)
            );
        }
    }

    public static final class MirrorStatus {
        public final boolean active;
        public final boolean touchReady;
        public final int width;
        public final int height;
        public final String message;

        public MirrorStatus(boolean active, boolean touchReady, int width, int height, String message) {
            this.active = active;
            this.touchReady = touchReady;
            this.width = Math.max(0, width);
            this.height = Math.max(0, height);
            this.message = nn(message);
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("active", active);
            m.put("touchReady", touchReady);
            m.put("width", width);
            m.put("height", height);
            m.put("message", message);
            return MiniJson.stringify(m);
        }

        public static MirrorStatus fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new MirrorStatus(
                MiniJson.bool(m, "active", false),
                MiniJson.bool(m, "touchReady", false),
                MiniJson.numInt(m, "width", 0),
                MiniJson.numInt(m, "height", 0),
                MiniJson.str(m, "message", "")
            );
        }
    }

    public static final class PhoneNotification {
        public final String key;
        public final String pkg;
        public final String appLabel;
        public final String title;
        public final String text;
        public final long timeMs;
        public final boolean privateMode;
        public final int accentColor;
        public final boolean canReply;

        public PhoneNotification(String key, String pkg, String appLabel, String title, String text,
                long timeMs, boolean privateMode, int accentColor) {
            this(key, pkg, appLabel, title, text, timeMs, privateMode, accentColor, false);
        }

        public PhoneNotification(String key, String pkg, String appLabel, String title, String text,
                long timeMs, boolean privateMode, int accentColor, boolean canReply) {
            this.key = nn(key);
            this.pkg = nn(pkg);
            this.appLabel = nn(appLabel);
            this.title = nn(title);
            this.text = nn(text);
            this.timeMs = Math.max(0L, timeMs);
            this.privateMode = privateMode;
            this.accentColor = accentColor;
            this.canReply = canReply;
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("key", key);
            m.put("pkg", pkg);
            if (!appLabel.isEmpty()) m.put("appLabel", appLabel);
            if (!title.isEmpty()) m.put("title", title);
            if (!text.isEmpty()) m.put("text", text);
            m.put("timeMs", timeMs);
            m.put("privateMode", privateMode);
            if (accentColor != 0) m.put("accentColor", accentColor);
            if (canReply) m.put("canReply", true);
            return MiniJson.stringify(m);
        }

        public static PhoneNotification fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new PhoneNotification(
                MiniJson.str(m, "key", ""),
                MiniJson.str(m, "pkg", ""),
                MiniJson.str(m, "appLabel", ""),
                MiniJson.str(m, "title", ""),
                MiniJson.str(m, "text", ""),
                MiniJson.numLong(m, "timeMs", 0L),
                MiniJson.bool(m, "privateMode", false),
                MiniJson.numInt(m, "accentColor", 0),
                MiniJson.bool(m, "canReply", false)
            );
        }
    }

    public static final class NotifReply {
        public final String key;
        public final String text;

        public NotifReply(String key, String text) {
            this.key = nn(key);
            this.text = nn(text);
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("key", key);
            m.put("text", text);
            return MiniJson.stringify(m);
        }

        public static NotifReply fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new NotifReply(MiniJson.str(m, "key", ""), MiniJson.str(m, "text", ""));
        }
    }

    public static String notifDismissJson(String key) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("key", nn(key));
        return MiniJson.stringify(m);
    }

    public static String parseNotifDismissKey(String json) {
        return MiniJson.str(MiniJson.parseObject(json), "key", "");
    }

    public static final class NotifConfig {
        public final boolean enabled;
        public final boolean privacyMode;
        public final boolean hideAppName;
        public final int durationSec;

        public NotifConfig(boolean enabled, boolean privacyMode, boolean hideAppName, int durationSec) {
            this.enabled = enabled;
            this.privacyMode = privacyMode;
            this.hideAppName = hideAppName;
            this.durationSec = Math.max(2, Math.min(15, durationSec <= 0 ? 5 : durationSec));
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("enabled", enabled);
            m.put("privacyMode", privacyMode);
            m.put("hideAppName", hideAppName);
            m.put("durationSec", durationSec);
            return MiniJson.stringify(m);
        }

        public static NotifConfig fromJson(String json) {
            Map<String, Object> m = MiniJson.parseObject(json);
            return new NotifConfig(
                MiniJson.bool(m, "enabled", true),
                MiniJson.bool(m, "privacyMode", false),
                MiniJson.bool(m, "hideAppName", false),
                MiniJson.numInt(m, "durationSec", 5)
            );
        }
    }
}
