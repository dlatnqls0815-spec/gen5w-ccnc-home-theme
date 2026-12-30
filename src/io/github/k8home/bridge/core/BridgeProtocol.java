package io.github.k8home.bridge.core;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.UUID;

/**
 * Shared binary framing protocol between the Android phone companion and the Gen5W car NEMESIS app.
 *
 * Frame layout (big-endian):
 *   [0..1]  Magic: 'K' (0x4B), 'M' (0x4D)
 *   [2]     Version: 1
 *   [3]     Type: 0x01..0xFF
 *   [4..7]  Request ID (signed int, 0 for unsolicited push)
 *   [8..11] Payload length (0 .. MAX_PAYLOAD)
 *   [12..]  Payload bytes (UTF-8 JSON, or binary ArtPacket for TYPE_ART_RESP)
 *
 * Pure Java 8, zero external dependencies: compiles on JDK, Android API 19 (car), and API 35 (phone).
 */
public final class BridgeProtocol {
    public static final UUID SERVICE_UUID = UUID.fromString("c7a49f20-6e31-4b5a-9c82-18f40d2a7e51");
    public static final String SERVICE_NAME = "ccNC Media Bridge";

    public static final byte MAGIC_0 = 0x4B; // 'K'
    public static final byte MAGIC_1 = 0x4D; // 'M'
    public static final int VERSION = 1;
    public static final int HEADER_SIZE = 12;
    public static final int MAX_PAYLOAD = 256 * 1024; // 256 KiB hard ceiling for KitKat memory safety
    public static final int DEFAULT_TCP_PORT = 47821;
    public static final int HEARTBEAT_MS = 15000;
    public static final int LINK_TIMEOUT_MS = 40000;

    public static final int TYPE_HELLO = 0x01;
    public static final int TYPE_PING = 0x02;
    public static final int TYPE_PONG = 0x03;
    public static final int TYPE_ERROR = 0x04;

    public static final int TYPE_APPS_LIST = 0x10;
    public static final int TYPE_NOW_PLAYING = 0x11;
    public static final int TYPE_QUEUE_LIST = 0x12;

    public static final int TYPE_BROWSE_REQ = 0x20;
    public static final int TYPE_BROWSE_RESP = 0x21;
    public static final int TYPE_PLAY_ITEM = 0x22;
    public static final int TYPE_SEARCH_PLAY = 0x23;
    public static final int TYPE_CONTROL = 0x24;

    public static final int TYPE_ART_REQ = 0x30;
    public static final int TYPE_ART_RESP = 0x31;
    public static final int TYPE_LYRICS_REQ = 0x32;
    public static final int TYPE_LYRICS_RESP = 0x33;

    public static final int TYPE_WIFI_OFFER = 0x40;
    public static final int TYPE_WIFI_AUTH = 0x41;
    public static final int TYPE_WIFI_AUTH_OK = 0x42;

    public static final int TYPE_MIRROR_START = 0x50;
    public static final int TYPE_MIRROR_STOP = 0x51;
    public static final int TYPE_MIRROR_FRAME = 0x52;
    public static final int TYPE_MIRROR_TOUCH = 0x53;
    public static final int TYPE_MIRROR_STATUS = 0x54;

    public static final int TYPE_NOTIF_POST = 0x60;
    public static final int TYPE_NOTIF_DISMISS = 0x61;
    public static final int TYPE_NOTIF_CONFIG = 0x62;
    public static final int TYPE_NOTIF_REPLY = 0x63;

    /** Phone to car, Wi-Fi only: a run of 48 kHz 16-bit little-endian stereo PCM starts, continues, ends. */
    public static final int TYPE_AUDIO_START = 0x70;
    public static final int TYPE_AUDIO_DATA = 0x71;
    public static final int TYPE_AUDIO_STOP = 0x72;
    /** Car to phone: {"state","delayMs","gaps","droppedMs"}. */
    public static final int TYPE_AUDIO_STATE = 0x73;

    public static final int CAP_BROWSE = 1 << 0;
    public static final int CAP_QUEUE = 1 << 1;
    public static final int CAP_SEARCH = 1 << 2;
    public static final int CAP_WIFI_TCP = 1 << 3;
    /** Reserved for Phase 2 smartphone screen mirroring over H.264. */
    public static final int CAP_MIRROR_H264 = 1 << 4;
    /** Phase 2 adaptive JPEG screen mirroring + remote touch control over Wi-Fi TCP. */
    public static final int CAP_MIRROR_JPEG = 1 << 5;
    public static final int CAP_LYRICS = 1 << 6;
    public static final int CAP_NOTIFICATIONS = 1 << 7;
    /** The phone ignores a PLAY_ITEM whose "once" ticket it already ran, so the car may send it again on another link. */
    public static final int CAP_PLAY_ONCE = 1 << 8;
    /** The car can play TYPE_AUDIO_* frames. */
    public static final int CAP_AUDIO_PCM = 1 << 9;

    public static final Charset UTF_8 = Charset.forName("UTF-8");

    private BridgeProtocol() {}

    public static final class ProtocolException extends IOException {
        public ProtocolException(String message) { super(message); }
    }

    public static final class Frame {
        public final int type;
        public final int reqId;
        public final byte[] payload;

        public Frame(int type, int reqId, byte[] payload) {
            this.type = type & 0xFF;
            this.reqId = reqId;
            this.payload = payload == null ? new byte[0] : payload;
        }

        public static Frame ofJson(int type, int reqId, String json) {
            byte[] data = json == null ? new byte[0] : json.getBytes(UTF_8);
            return new Frame(type, reqId, data);
        }

        public String payloadString() {
            return payload.length == 0 ? "" : new String(payload, UTF_8);
        }
    }

    public static void writeFrame(OutputStream out, Frame frame) throws IOException {
        if (frame == null) throw new ProtocolException("null frame");
        byte[] payload = frame.payload;
        if (payload.length > MAX_PAYLOAD) {
            throw new ProtocolException("payload too large: " + payload.length);
        }
        byte[] hdr = new byte[HEADER_SIZE];
        hdr[0] = MAGIC_0;
        hdr[1] = MAGIC_1;
        hdr[2] = (byte) VERSION;
        hdr[3] = (byte) (frame.type & 0xFF);
        putInt(hdr, 4, frame.reqId);
        putInt(hdr, 8, payload.length);
        out.write(hdr);
        if (payload.length > 0) {
            out.write(payload);
        }
        out.flush();
    }

    /**
     * Reads one complete frame. Returns null on clean EOF at frame boundary.
     * Throws ProtocolException on bad magic/version/oversized payload, or EOFException on mid-frame truncation.
     */
    public static Frame readFrame(InputStream in) throws IOException {
        byte[] hdr = new byte[HEADER_SIZE];
        int first = in.read();
        if (first < 0) return null;
        hdr[0] = (byte) first;
        readFully(in, hdr, 1, HEADER_SIZE - 1);
        if (hdr[0] != MAGIC_0 || hdr[1] != MAGIC_1) {
            throw new ProtocolException("bad magic: 0x" + Integer.toHexString(hdr[0] & 0xFF)
                + " 0x" + Integer.toHexString(hdr[1] & 0xFF));
        }
        int ver = hdr[2] & 0xFF;
        if (ver != VERSION) {
            throw new ProtocolException("unsupported version: " + ver);
        }
        int type = hdr[3] & 0xFF;
        int reqId = getInt(hdr, 4);
        int len = getInt(hdr, 8);
        if (len < 0 || len > MAX_PAYLOAD) {
            throw new ProtocolException("invalid payload length: " + len);
        }
        byte[] payload = new byte[len];
        if (len > 0) {
            readFully(in, payload, 0, len);
        }
        return new Frame(type, reqId, payload);
    }

    private static void readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        int pos = 0;
        while (pos < len) {
            int n = in.read(buf, off + pos, len - pos);
            if (n < 0) throw new EOFException("truncated frame: expected " + len + " got " + pos);
            pos += n;
        }
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v >>> 24);
        b[off + 1] = (byte) (v >>> 16);
        b[off + 2] = (byte) (v >>> 8);
        b[off + 3] = (byte) v;
    }

    private static int getInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
            | ((b[off + 1] & 0xFF) << 16)
            | ((b[off + 2] & 0xFF) << 8)
            | (b[off + 3] & 0xFF);
    }

    /** Binary payload helper for TYPE_ART_RESP: [2B hashLen][UTF-8 hash][raw JPEG bytes]. */
    public static final class ArtPacket {
        public final String hash;
        public final byte[] jpeg;

        public ArtPacket(String hash, byte[] jpeg) {
            this.hash = hash == null ? "" : hash;
            this.jpeg = jpeg == null ? new byte[0] : jpeg;
        }

        public byte[] encode() throws IOException {
            byte[] hb = hash.getBytes(UTF_8);
            if (hb.length > 256) throw new ProtocolException("art hash too long");
            if (2 + hb.length + jpeg.length > MAX_PAYLOAD) throw new ProtocolException("art too large");
            ByteArrayOutputStream out = new ByteArrayOutputStream(2 + hb.length + jpeg.length);
            out.write((hb.length >>> 8) & 0xFF);
            out.write(hb.length & 0xFF);
            out.write(hb);
            out.write(jpeg);
            return out.toByteArray();
        }

        public static ArtPacket decode(byte[] data) throws ProtocolException {
            if (data == null || data.length < 2) throw new ProtocolException("art packet too short");
            int hlen = ((data[0] & 0xFF) << 8) | (data[1] & 0xFF);
            if (hlen > 256 || 2 + hlen > data.length) throw new ProtocolException("bad art hash len: " + hlen);
            String hash = new String(data, 2, hlen, UTF_8);
            byte[] jpeg = new byte[data.length - 2 - hlen];
            System.arraycopy(data, 2 + hlen, jpeg, 0, jpeg.length);
            return new ArtPacket(hash, jpeg);
        }
    }

    /** Binary payload helper for TYPE_MIRROR_FRAME: [2B width][2B height][1B codec][raw frame bytes]. */
    public static final class MirrorFramePacket {
        public static final int CODEC_JPEG = 1;
        public final int width;
        public final int height;
        public final int codec;
        public final byte[] data;

        public MirrorFramePacket(int width, int height, int codec, byte[] data) {
            this.width = Math.max(0, Math.min(65535, width));
            this.height = Math.max(0, Math.min(65535, height));
            this.codec = codec & 0xFF;
            this.data = data == null ? new byte[0] : data;
        }

        public byte[] encode() throws IOException {
            if (5 + data.length > MAX_PAYLOAD) throw new ProtocolException("mirror frame too large: " + data.length);
            byte[] out = new byte[5 + data.length];
            out[0] = (byte) ((width >>> 8) & 0xFF);
            out[1] = (byte) (width & 0xFF);
            out[2] = (byte) ((height >>> 8) & 0xFF);
            out[3] = (byte) (height & 0xFF);
            out[4] = (byte) (codec & 0xFF);
            if (data.length > 0) System.arraycopy(data, 0, out, 5, data.length);
            return out;
        }

        public static MirrorFramePacket decode(byte[] raw) throws ProtocolException {
            if (raw == null || raw.length < 5) throw new ProtocolException("mirror frame too short");
            int w = ((raw[0] & 0xFF) << 8) | (raw[1] & 0xFF);
            int h = ((raw[2] & 0xFF) << 8) | (raw[3] & 0xFF);
            int c = raw[4] & 0xFF;
            byte[] body = new byte[raw.length - 5];
            if (body.length > 0) System.arraycopy(raw, 5, body, 0, body.length);
            return new MirrorFramePacket(w, h, c, body);
        }
    }
}
