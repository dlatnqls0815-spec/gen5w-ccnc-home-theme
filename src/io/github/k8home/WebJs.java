package io.github.k8home;

import android.webkit.WebView;

import org.json.JSONObject;

/**
 * 1.0.116 (Phase 5): WebView JS 문자열 이스케이프·호출 공용 유틸리티.
 * 여러 Activity/Service/Widget 에 중복돼 있던 JSONObject.quote + U+2028/U+2029 치환을 하나로 통합한다.
 */
final class WebJs {
    private WebJs() { }

    /** JavaScript 문자열 리터럴(큰따옴표 포함)으로 안전하게 이스케이프한다(Chrome 30 U+2028/U+2029 대응). */
    static String quote(String value) {
        return JSONObject.quote(value == null ? "" : value)
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029");
    }

    /** 메인 스레드에서 null-safe 하게 evaluateJavascript 를 호출한다. */
    static void eval(WebView web, String script) {
        if (web != null && script != null) {
            web.evaluateJavascript(script, null);
        }
    }
}
