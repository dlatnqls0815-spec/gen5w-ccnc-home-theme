package io.github.k8home.bridge.net;

import io.github.k8home.bridge.core.*;
import io.github.k8home.bridge.core.BridgeModels.*;
import static io.github.k8home.bridge.core.BridgeProtocol.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;

/** One listening socket and one successful authentication per BT offer. */
final class WifiTcpServer implements Closeable {
    private final ServerSocket server;
    private final ScheduledExecutorService timer;
    private final long expires;
    private volatile Socket pending;
    final WifiOffer offer;
    String device;

    WifiTcpServer(String host, int port, ScheduledExecutorService timer) throws IOException {
        this.timer = timer;
        String token = SessionToken.generateHex();
        server = new ServerSocket(port, 3, InetAddress.getByName(host));
        offer = new WifiOffer(host, server.getLocalPort(), token, 60);
        expires = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
    }

    Socket authenticate() throws IOException {
        while (!server.isClosed()) {
            long remaining = expires - System.nanoTime();
            if (remaining <= 0) return null;
            server.setSoTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
            Socket s;
            try { s = server.accept(); }
            catch (SocketTimeoutException expired) { return null; }
            pending = s;
            boolean accepted = false;
            ScheduledFuture<?> deadline = null;
            try {
                if (server.isClosed()) break;
                // SO_TIMEOUT alone would allow a peer to trickle one byte per read.
                long start = System.nanoTime();
                long budget = Math.min(expires - start, TimeUnit.SECONDS.toNanos(5));
                if (budget <= 0) break;
                deadline = timer.schedule(new Runnable() {
                    public void run() { closeQuietly(s); }
                }, budget, TimeUnit.NANOSECONDS);
                Frame f = readFrame(s.getInputStream());
                if (f == null || f.type != TYPE_WIFI_AUTH) continue;
                WifiAuth a = WifiAuth.fromJson(f.payloadString());
                long now = System.nanoTime();
                if (now >= expires || now - start >= 5000000000L ||
                        !SessionToken.constantTimeEquals(offer.tokenHex, a.tokenHex)) continue;
                writeFrame(s.getOutputStream(), Frame.ofJson(TYPE_WIFI_AUTH_OK, f.reqId, "{}"));
                device = a.deviceName;
                accepted = true;
                return s;
            } catch (IOException | IllegalArgumentException ignored) {
                // A rejected peer must not consume the offer.
            } finally {
                if (deadline != null) deadline.cancel(false);
                pending = null;
                if (!accepted) closeQuietly(s);
            }
        }
        return null;
    }

    public void close() {
        closeQuietly(server);
        closeQuietly(pending);
    }

    static void closeQuietly(Closeable c) {
        try { if (c != null) c.close(); } catch (IOException ignored) {}
    }
}
