package io.github.k8home;

/**
 * 1.0.142: 분할 칸 · 하단바 · 우측 공조바를 하나의 전환 상태로 묶는다(안드로이드 의존 없음, PC 시험 tools/test_chrome_transition.py).
 *
 * 전에는 분할 칸(순정 전환), 하단바 창 폭(170ms 뒤 줄이기), 공조바(160ms 밀기)를 각자 맞췄다. 분할 열림 신호가 여러 길
 * (우리 손잡이 → 순정 리스너 → split_screen_status 관찰자 → 폴링)로 겹쳐 오면 두 번째 호출이 예약해 둔 줄이기를 지우고
 * 창 폭을 그 자리에서 바꿔, 하단바 애니메이션 도중 폭이 갑자기 바뀌었다. 여기서는
 *  - 목표(공조바 폭)가 같은 신호는 아무 일도 하지 않고(진행 중 전환 유지),
 *  - 목표가 바뀔 때만 한 번 전환을 시작해 공조바 밀기·하단바 비율·창 폭 맞춤의 시작과 끝을 같은 시각으로 계산한다.
 *
 * 음성인식(VoiceHold): 음성 화면이 앞에 있는 동안은 "지도 아님"이라 순정 분할 상태를 읽을 수 없다. 전엔 이때 분할 꺼짐으로
 * 기록해 공조바가 빠지고, 순정 결과 화면(장소 선택) 신호에 하단바를 떼고 1.2초 뒤 세션까지 끝내, 음성이 끝나도 하단바·공조바가
 * 늦게(감시 서비스 재시작) 또는 다른 폭으로 돌아왔다. 음성 세션 동안은 분할 상태를 그대로 두고, 순정 결과 화면에서는 창을 떼지 않고
 * 투명하게만 숨겼다가 음성이 끝나면 같은 창을 그대로 다시 보인다.
 */
final class ChromeTransition {
    /** 공조바 밀기 · 하단바 비율(navbar.html .16s) 공통 길이. */
    static final long MS = 160L;
    /** 하단바 창 폭은 애니메이션이 끝난 다음 프레임에 맞춘다(공조바가 그 자리를 덮고 있어 보이지 않음). */
    static final long SETTLE_MS = MS + 16L;

    static final int NONE = 0;    // 목표 그대로: 진행 중 전환을 건드리지 않는다
    static final int START = 1;   // 새 전환 시작(애니메이션)
    static final int SNAP = 2;    // 애니메이션 없이 바로 맞춤(첫 부착·설정 변경·안전 종료)

    private int targetRef = -1;
    private long startedAt = -1L;
    private boolean shrinking;
    private int starts, snaps, ignored;

    /** ref: 공조바가 차지할 1920 기준 폭(0 = 없음). */
    int plan(int ref, boolean animate, long now) {
        if (ref == targetRef) {
            ignored++;
            return NONE;
        }
        boolean first = targetRef < 0;
        shrinking = ref > Math.max(0, targetRef);
        targetRef = ref;
        if (!animate || first) {
            startedAt = -1L;
            snaps++;
            return SNAP;
        }
        startedAt = now;
        starts++;
        return START;
    }

    boolean inFlight(long now) {
        return startedAt >= 0 && now - startedAt < SETTLE_MS;
    }

    /** 하단바 창 폭을 목표에 맞출 때까지 남은 시간(지금 맞추면 0). */
    long settleDelay(long now) {
        if (startedAt < 0) return 0L;
        return Math.max(0L, startedAt + SETTLE_MS - now);
    }

    boolean shrinking() { return shrinking; }
    int target() { return targetRef; }
    void settled() { startedAt = -1L; }
    void reset() { targetRef = -1; startedAt = -1L; }
    int starts() { return starts; }
    int snaps() { return snaps; }
    int ignored() { return ignored; }

    /**
     * 음성 세션 상태. VR_START(또는 HMG VoiceSkin 의 순정 장면 알림)부터 VR_FINISH 까지. 끝난 뒤 RESTORE_MS 동안은
     * 순정 분할이 스스로 다시 열리는 중이라 "꺼짐" 샘플을 믿지 않는다. 끝 방송이 안 와도 MAX_MS 뒤엔 풀린다.
     */
    static final class VoiceHold {
        static final long MAX_MS = 45000L;
        static final long RESTORE_MS = 2000L;
        /** VR_START 뒤 음성 화면이 앞에 보일 때까지: 이 사이 다른 앱이 잠깐 앞으로 읽혀도 하단바를 떼지 않는다(1.0.151). */
        static final long ENTER_MS = 2000L;
        static final int OFF = 0;       // 음성 아님: 기존 처리
        static final int KEEP = 1;      // 듣는 화면(말풍선): 하단바·공조바·분할 그대로
        static final int HIDE = 2;      // 순정 음성 결과 화면(장소 선택 등): 창은 두고 투명하게 숨김, 세션 유지

        private long startedAt = -1L, lastEventAt = -1L, endedAt = -1L;
        private boolean stock, sawFront;

        void start(long now) {
            if (!active(now)) { stock = false; sawFront = false; }
            startedAt = now;
            lastEventAt = now;
            endedAt = -1L;
        }

        /** HMG VoiceSkin 이 순정 결과 화면으로 넘겼다(VR_START 를 놓쳤어도 세션으로 본다). */
        void stockScene(long now) {
            if (!active(now)) { startedAt = now; sawFront = false; }
            stock = true;
            lastEventAt = now;
            endedAt = -1L;
        }

        void end(long now) {
            if (startedAt < 0) return;
            startedAt = -1L;
            stock = false;
            sawFront = false;
            endedAt = now;
        }

        /** 지도가 다시 앞: 음성 화면을 한 번이라도 봤다면 음성은 끝났다(VR_FINISH 가 늦거나 안 와도). VR_START 직후
         *  음성 화면이 뜨기 전의 지도 샘플로는 끝내지 않는다. */
        boolean backToMap(long now) {
            if (!active(now) || !sawFront) return false;
            end(now);
            return true;
        }

        void clear() {
            startedAt = -1L;
            lastEventAt = -1L;
            endedAt = -1L;
            stock = false;
            sawFront = false;
        }

        boolean active(long now) {
            return startedAt >= 0 && now - lastEventAt < MAX_MS;
        }

        boolean stock(long now) { return stock && active(now); }

        /** 음성 중이거나 막 끝나 순정 분할이 돌아오는 중: 분할 꺼짐 신호를 사용자 닫기로 보지 않는다. */
        boolean holdsSplit(long now) {
            return active(now) || (endedAt >= 0 && now - endedAt < RESTORE_MS);
        }

        /** voiceFront: 순정 음성 앱이 앞 화면. hookVoice: HMG VoiceSkin 이 살아 있음(VR_START 없이도 음성으로 본다). */
        int phase(boolean voiceFront, boolean hookVoice, long now) {
            if (!voiceFront) return active(now) && !sawFront && now - startedAt < ENTER_MS ? KEEP : OFF;
            if (active(now)) sawFront = true;
            boolean session = active(now) || hookVoice;
            if (!session) return OFF;
            return stock(now) ? HIDE : KEEP;
        }
    }
}
