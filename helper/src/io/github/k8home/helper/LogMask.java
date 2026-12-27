package io.github.k8home.helper;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** 1.0.151: 진단 로그에서 개인정보를 가린다(전화번호·MAC·IP·위치·차대번호, 내비·음성 기록의 한글). 안드로이드 의존 없음. */
final class LogMask {
    private LogMask() {}

    private static final Pattern PHONE = Pattern.compile(
        "(?<![\\d.])(?:\\+82[- ]?|0)(?:1[016789]|2|[3-6]\\d|70)[- ]?\\d{3,4}[- ]?\\d{4}(?!\\d)");
    private static final Pattern MAC = Pattern.compile("(?<![0-9A-Fa-f:])(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}(?![0-9A-Fa-f:])");
    private static final Pattern IP = Pattern.compile("(?<![\\d.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\d.])");
    // 대한민국 위도 33~39·경도 124~132. 소수 한 자리(약 10km)만 남긴다.
    private static final Pattern PLACE = Pattern.compile("(?<![\\d.])(3[3-9]|12[4-9]|13[0-2])\\.(\\d)\\d{3,}");
    // 1.0.182: 순정 내비 360000-unit 정수 좌표 쌍(경도 43920000..48060000, 위도 11340000..14580000).
    private static final Pattern COORD360K = Pattern.compile(
        "(?<![\\d.])(?:4[3-8]\\d{6}[: ,]+1[1-4]\\d{6}|1[1-4]\\d{6}[: ,]+4[3-8]\\d{6})(?![\\d.])");
    // 현대·기아 국내(KM/KN) 및 주요 해외공장(5XY/5NP/3KP/TMA/U5Y) 17자리 차대번호.
    private static final Pattern VIN = Pattern.compile(
        "(?<![A-Z0-9])(?:K[MN][A-HJ-NPR-Z0-9]{15}|(?:5[XN][YP]|3KP|TMA|U5Y)[A-HJ-NPR-Z0-9]{14})(?![A-Z0-9])");
    private static final Pattern MAIL = Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+");
    private static final Pattern HANGUL = Pattern.compile("[가-힣]+(?:[ ]?[가-힣0-9]+)*");

    /** 목적지·주소·말한 내용·전화번호부 이름이 그대로 찍히는 순정 기록(실차 로그 2건으로 확인). 한글을 통째로 가린다. */
    private static final Set<String> SPOKEN = new HashSet<String>(Arrays.asList(
        "ExSL", "CoNA", "ExFW", "Java_Layer", "JNI_Layer", "Navi", "GisUtil", "vhandler", "VRService", "VoiceHandler", "Kakaoi",
        "VcrmJsonManager", "VCRM2.0", "System.out", "Notification", "BluetoothPhoneApp", "BluetoothContactsProvider",
        "CallLogProvider", "BluetoothHfDevice", "HfDeviceBTCMSppApi", "K8PhoneBook"));

    /** logcat -v time 한 줄("12-08 15:02:17.123 I/Tag( 123): 내용")의 태그. 아니면 "". */
    static String tagOf(String line) {
        if (line.length() < 22 || line.charAt(20) != '/' ) return "";
        int end = line.indexOf('(', 21);
        // 태그에 괄호가 든 경우는 없다. "Tag  ( 123):" 처럼 빈칸으로 채워진다.
        return end < 0 ? "" : line.substring(21, end).trim();
    }

    /** 내용이 시작하는 자리(머리말 없으면 0). */
    static int bodyAt(String line) {
        if (line.length() < 22 || line.charAt(20) != '/') return 0;
        int end = line.indexOf("):", 21);
        return end < 0 ? 0 : end + 2;
    }

    static String mask(String line) {
        int at = bodyAt(line);
        int digits = 0, colons = 0;
        boolean mail = false, hangul = false;
        for (int i = at, n = line.length(); i < n; i++) {
            char c = line.charAt(i);
            if (c >= '0' && c <= '9') digits++;
            else if (c == ':') colons++;
            else if (c == '@') mail = true;
            else if (c >= '가' && c <= '힣') hangul = true;
        }
        hangul = hangul && at > 0 && SPOKEN.contains(tagOf(line));
        if (digits < 4 && colons < 5 && !mail && !hangul) return line;   // 대부분의 줄은 여기서 끝(정규식 없이)
        String s = line.substring(at);
        if (hangul) s = HANGUL.matcher(s).replaceAll("<가림>");
        if (digits >= 4) {
            if (s.indexOf('.') >= 0) {
                s = IP.matcher(s).replaceAll("<ip>");
                s = PLACE.matcher(s).replaceAll("$1.$2<위치>");
            }
            if (digits >= 16) s = COORD360K.matcher(s).replaceAll("<좌표>");
            if (colons >= 5) s = MAC.matcher(s).replaceAll("<mac>");
            if (digits >= 9) s = PHONE.matcher(s).replaceAll("<전화>");
            if (s.indexOf('K') >= 0 || s.indexOf('5') >= 0 || s.indexOf('3') >= 0 || s.indexOf('T') >= 0 || s.indexOf('U') >= 0) {
                s = VIN.matcher(s).replaceAll("<차대번호>");
            }
        } else if (colons >= 5) {
            s = MAC.matcher(s).replaceAll("<mac>");
        }
        if (mail) s = MAIL.matcher(s).replaceAll("<메일>");
        return line.substring(0, at) + s;
    }
}
