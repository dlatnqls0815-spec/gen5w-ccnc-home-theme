package io.github.k8home.helper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 1.0.151: 진단 묶음 맨 위 요약. 블랙박스 줄을 한 번 훑으며 볼 만한 것만 모은다(안드로이드 의존 없음). */
final class LogSummary {
    private static final Pattern SKIPPED = Pattern.compile("Skipped (\\d+) frames");
    private static final int MAX = 40;

    private String first = "", last = "";
    private int lines, boots, janks, worstJank, warnings, stalls;
    private String worstJankAt = "";
    private final List<String> marks = new ArrayList<String>();
    private final List<String> crashes = new ArrayList<String>();
    private final List<String> errors = new ArrayList<String>();

    void see(String s) {
        lines++;
        if (s.startsWith("★★★")) { keep(marks, s); return; }
        if (s.startsWith("◆")) { keep(crashes, s); return; }
        if (s.startsWith("=====")) { boots++; return; }
        if (s.startsWith("(기록 멈춤")) { stalls++; return; }
        String tag = LogMask.tagOf(s);
        if (tag.isEmpty()) return;
        String at = s.substring(0, 14);
        if (first.isEmpty()) first = at;
        last = at;
        char level = s.charAt(19);
        if ("AndroidRuntime".equals(tag)) {
            if (s.contains("FATAL EXCEPTION") || s.contains("Process: ") || s.contains("Exception: ") || s.contains("Error: ")) keep(crashes, s);
        } else if (tag.equals("DEBUG") && s.contains("pid: ")) {
            keep(crashes, s);
        } else if (tag.equals("ActivityManager") && (s.contains("ANR in ") || s.contains("Force finishing"))) {
            keep(crashes, s);
        } else if (tag.equals("Choreographer")) {
            Matcher m = SKIPPED.matcher(s);
            if (m.find()) {
                janks++;
                int n = m.group(1).length() > 6 ? 999999 : Integer.parseInt(m.group(1));
                if (n > worstJank) { worstJank = n; worstJankAt = at; }
            }
        } else if ((level == 'E' || level == 'W') && (tag.startsWith("K8") || tag.startsWith("CustomSplit"))) {
            warnings++;
            keep(errors, s);
        }
    }

    /** 앞 절반은 처음 것, 나머지는 최근 것으로 채운다. */
    private static void keep(List<String> to, String s) {
        if (to.size() >= MAX) to.remove(MAX / 2);
        to.add(s.length() > 300 ? s.substring(0, 300) : s);
    }

    String text() {
        StringBuilder b = new StringBuilder(4096);
        b.append("기록 범위: ").append(first.isEmpty() ? "(없음)" : first + " ~ " + last).append(" · ").append(lines).append("줄 · 시작 ")
            .append(boots).append("번").append(stalls > 0 ? " · 기록 멈춤 " + stalls + "번" : "").append('\n');
        b.append("화면 끊김(0.5초 이상): ").append(janks).append("번");
        if (janks > 0) b.append(", 가장 긴 것 ").append(worstJank).append("장면(").append(worstJankAt).append(")");
        b.append("\n테마 경고·오류: ").append(warnings).append("줄\n");
        list(b, "\"지금 이상해요\" 표시", marks);
        list(b, "앱 멈춤·종료", crashes);
        list(b, "테마 경고·오류(일부)", errors);
        return b.toString();
    }

    private static void list(StringBuilder b, String title, List<String> items) {
        b.append("\n[").append(title).append("] ").append(items.isEmpty() ? "없음" : "").append('\n');
        for (String s : items) b.append("  ").append(s).append('\n');
    }
}
