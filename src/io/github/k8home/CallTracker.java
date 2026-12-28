package io.github.k8home;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1.0.198(#38): 통화를 출처(블루투스·Apple CarPlay·Kia Connect)마다 따로 기억한다.
 * 예전엔 마지막 출처 하나만 기억해, 카플레이와 블루투스가 같은 통화를 번갈아 알리면 먼저 온 종료 신호를 "다른 출처"로
 * 버렸고 그 뒤 종료 신호가 없으면 '통화 중' 배너가 남았다. 안드로이드 클래스를 쓰지 않아 PC 에서 바로 시험한다
 * (tools/test_v198_calls.py). 메인 스레드·applyCallState 락 안에서만 쓴다.
 */
final class CallTracker {
    static final String BLUETOOTH = "블루투스", CARPLAY = "Apple CarPlay";
    /** 카플레이 1초 신호가 이만큼 끊기면 끝난 것으로 본다(3번 이상 규칙적으로 받은 통화만). */
    static final long TICK_SILENCE_MS = 10000L;
    /** callstatus 0 뒤 이 시간 안에 온 '통화 중' 은 순정이 200ms 늦게 보내는 지난 통화의 신호다. */
    static final long LATE_TICK_MS = 1500L;
    private static final long TICK_MAX_GAP_MS = 2500L;
    private static final int TICKS_NEEDED = 3;
    private static final int IDLE_READS_CONNECTED = 2, IDLE_READS_SETUP = 4;

    static final class Call {
        final String source;
        int code;
        String who = "";
        long startedAt, seenAt;
        int ticks, idleReads;
        boolean liveRead;
        Call(String source) { this.source = source; }
    }

    private final Map<String, Call> calls = new LinkedHashMap<String, Call>();
    private String shown = "";
    private long carplayEndedAt = -1L;

    static boolean connected(int code) { return code != 1 && code != 6 && code != 9; }

    boolean active() { return !calls.isEmpty(); }
    Call get(String source) { return calls.get(source); }

    /** 화면에 보일 통화(없으면 null). 마지막으로 새로 생기거나 상태가 바뀐 출처. */
    Call current() {
        Call c = calls.get(shown);
        if (c != null) return c;
        for (Call other : calls.values()) c = other;
        if (c != null) shown = c.source;
        return c;
    }

    void update(String source, int code, String who, long now) {
        Call c = calls.get(source);
        boolean changed = c == null || c.code != code;
        if (c == null) {
            c = new Call(source);
            calls.put(source, c);
        }
        c.ticks = !changed && now - c.seenAt <= TICK_MAX_GAP_MS ? c.ticks + 1 : 0;
        c.seenAt = now;
        c.code = code;
        c.who = who;
        c.idleReads = 0;
        if (!connected(code)) c.startedAt = 0L;
        else if (c.startedAt == 0L) c.startedAt = now;
        if (changed) shown = source;
    }

    boolean end(String source) { return calls.remove(source) != null; }
    void clear() { calls.clear(); shown = ""; }

    /** 순정 DiPO endCallProcess(): 카플레이 통화가 모두 끝났다. */
    boolean carplayFinished(long now) {
        carplayEndedAt = now;
        return end(CARPLAY);
    }
    void carplayStarted() { carplayEndedAt = -1L; }

    boolean lateCarplayTick(int code, long now) {
        return connected(code) && carplayEndedAt >= 0 && now - carplayEndedAt <= LATE_TICK_MS && get(CARPLAY) == null;
    }

    /** 통화 중 1초마다 오던 카플레이 신호가 끊겼으면 정리한다(원래 한 번만 보내는 유선은 해당 없음). */
    boolean expireSilentCarplay(long now) {
        Call c = calls.get(CARPLAY);
        return c != null && c.ticks >= TICKS_NEEDED && now - c.seenAt > TICK_SILENCE_MS && end(CARPLAY);
    }

    /**
     * 순정 블루투스 스택에 직접 물은 값(-1 = 모름). 이 통화에서 한 번이라도 '통화 중' 을 준 적이 있을 때만 0 을 믿는다.
     * 그렇지 않은 차에서는 멀쩡한 통화 배너를 끄면 안 된다.
     */
    boolean bluetoothRead(int code) {
        Call c = calls.get(BLUETOOTH);
        if (c == null || code < 0) return false;
        if (code > 0) {
            c.liveRead = true;
            c.idleReads = 0;
            return false;
        }
        if (!c.liveRead) return false;
        return ++c.idleReads >= (connected(c.code) ? IDLE_READS_CONNECTED : IDLE_READS_SETUP) && end(BLUETOOTH);
    }
}
