package io.github.k8home.bridge.net;

import java.net.*;
import java.util.Collections;

public final class WifiAddressFinder {
    private WifiAddressFinder() {}

    public static String find() {
        for (String name : new String[]{"wlan0", "ap0", "wlan1"}) {
            try {
                NetworkInterface nic = NetworkInterface.getByName(name);
                if (nic == null || !nic.isUp()) continue;
                for (InetAddress ip : Collections.list(nic.getInetAddresses())) {
                    if (ip instanceof Inet4Address && !ip.isLoopbackAddress() &&
                            !ip.isLinkLocalAddress() && !ip.isAnyLocalAddress())
                        return ip.getHostAddress();
                }
            } catch (SocketException | SecurityException ignored) {}
        }
        return null;
    }
}
