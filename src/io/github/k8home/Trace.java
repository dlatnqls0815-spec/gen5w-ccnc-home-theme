package io.github.k8home;

import android.util.Log;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1.0.151: 과정 기록 — "순정이 보낸 값 → 테마의 판단 → 화면에 나온 값"을 <b>바뀔 때만</b> 한 줄 남긴다. 도우미의 블랙박스(BlackBox)가
 * 모아 두므로, 버그인 줄 모르고 지나간 순간도 나중에 되짚을 수 있다. 값이 그대로면 비교 한 번으로 끝난다(파일·바인더 접근 없음).
 */
final class Trace {
    private Trace() {}

    private static final String TAG = "K8Trace";
    private static final Map<String, String> LAST = new LinkedHashMap<String, String>();

    static void put(String key, String value) {
        synchronized (LAST) {
            if (value.equals(LAST.get(key))) return;
            LAST.put(key, value);
        }
        Log.i(TAG, key + " = " + value);
    }

    /** 곡 정보. 재생 위치는 계속 바뀌므로 넣지 않는다. */
    static void media(String key, StockMedia m) {
        if (m == null) return;
        put(key, m.source + " | " + cut(m.title) + " | " + cut(m.artist) + " | "
            + (m.playing == null ? "?" : m.playing.booleanValue() ? "재생" : "정지")
            + (m.placeholderTitle ? " | 임시제목" : "")
            + " | 표지=" + (m.artworkHash != 0 ? Integer.toHexString(m.artworkHash) : m.artworkUri.isEmpty() ? "없음" : "주소"));
    }

    /** 누른 것(이름만. 저장한 장소 이름처럼 한글이 든 뒷부분은 남기지 않는다). */
    static void act(String where, String action) {
        if (action == null) return;
        DriveReports.action(action);
        int n = 0;
        while (n < action.length() && n < 48 && action.charAt(n) > ' ' && action.charAt(n) < 127) n++;
        Log.i(TAG, "누름 " + where + " " + action.substring(0, n));
    }

    /** 표시·저장 순간의 상태 전체. */
    static void dump() {
        synchronized (LAST) {
            for (Map.Entry<String, String> e : LAST.entrySet()) Log.i(TAG, "지금 " + e.getKey() + " = " + e.getValue());
        }
    }

    private static String cut(String s) { return s == null ? "" : s.length() > 60 ? s.substring(0, 60) : s; }
}
