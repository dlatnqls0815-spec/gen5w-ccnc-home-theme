package io.github.k8home.bridge.net;

import java.util.*;

public final class ArtCache {
    private final LinkedHashMap<String, byte[]> data = new LinkedHashMap<>(16, .75f, true);
    private final Map<String, Long> pending = new HashMap<>();
    private final int limit;
    private int size;

    public ArtCache() { this(4 * 1024 * 1024); }
    public ArtCache(int limit) { this.limit = limit; }

    public synchronized byte[] get(String hash) {
        byte[] value = data.get(hash);
        return value == null ? null : value.clone();
    }

    public synchronized boolean markInFlight(String hash) {
        if (hash == null || hash.isEmpty() || hash.length() > 256 || data.containsKey(hash)) return false;
        long now = System.nanoTime();
        Iterator<Long> it = pending.values().iterator();
        while (it.hasNext()) if (now - it.next() >= 15000000000L) it.remove();
        if (pending.size() >= 128 || pending.containsKey(hash)) return false;
        pending.put(hash, now);
        return true;
    }

    /** Memory pressure: drop the covers. Requests on their way stay marked so they are not sent twice. */
    public synchronized void clear() {
        data.clear();
        size = 0;
    }

    public synchronized void resetPending() { pending.clear(); }
    public synchronized void complete(String hash) { pending.remove(hash); }

    public synchronized void put(String hash, byte[] bytes) {
        complete(hash);
        if (hash == null || hash.isEmpty() || hash.length() > 256 ||
                bytes == null || bytes.length == 0 || bytes.length > limit) return;
        byte[] old = data.remove(hash);
        if (old != null) size -= old.length;
        while (size > limit - bytes.length || data.size() >= 1024)
            size -= data.remove(data.keySet().iterator().next()).length;
        data.put(hash, bytes.clone());
        size += bytes.length;
    }
}
