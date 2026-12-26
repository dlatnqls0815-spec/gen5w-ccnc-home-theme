package io.github.k8home;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Switches shared by the theme activity, the overlay bar and the boot receiver.
 * The file is separate from the shortcut table because these values are not app links.
 */
final class ThemePrefs {
    static final String FILE = "theme";
    static final String AUTO_START = "auto-start";
    private static final String NAV_BAR = "stock-nav-bar-preview";
    private static final String CORNERS = "stock-corner-buttons";
    private static final String NAVI_SKIN = "stock-navi-ccnc-buttons";
    private static final String STOCK_WRITE = "stock-settings-write";
    private static final String SOUND_WRITE = "stock-sound-write";
    private static final String QUICK_WRITE = "stock-quick-write";
    private static final String CUSTOM_KEY_HOME = "custom-key-home";
    private static final String MEDIA_KEY_HUB = "media-key-hub";
    private static final String SETUP_KEY_SETTINGS = "setup-key-settings";
    private static final String NAV_BAR_ALWAYS = "nav-bar-always";
    private static final String LANGUAGE = "theme-language";

    private static final String LYRICS = "lyrics-enabled";
    private static final String TOUCH_BEEP = "touch-beep";
    private static final String SIDE_CLIMATE_BAR = "side-climate-bar";
    private static final String CALL_POPUP_MODE = "call-popup-mode";
    private static final String VOICE_OVERLAY = "voice-overlay";
    private static final String NAV_AA_SPLIT_MODE = "nav-aa-split-mode";
    private static final String SAVED_NAVI_SPLIT = "saved-navi-split";
    private static final String SAVED_AA_SPLIT = "saved-aa-split";
    private static final String TRACK_POPUP_MODE = "track-popup-mode";
    private static final String CLIMATE_SWIPE = "climate-swipe-up";

    static String normalizeLanguage(String lang) {
        if ("en".equalsIgnoreCase(lang)) return "en";
        if ("es".equalsIgnoreCase(lang)) return "es";
        return "ko";
    }

    /**
     * 실제로 그릴 언어(ko/en/es). 1.0.7: 고른 적이 없거나 "auto" 면 시스템(순정) 언어를 따른다 — 제보: 순정 설정에서
     * 언어를 스페인어·영어로 바꾸고 재시작해도 테마가 한국어로 남음(테마 언어는 화면구성 › 테마 설정에만 있었다).
     */
    static String language(Context context) {
        String set = languageSetting(context);
        return "auto".equals(set) ? systemLanguage(context) : set;
    }

    /** 저장된 선택: auto / ko / en / es(없으면 auto). */
    static String languageSetting(Context context) {
        String v = of(context).getString(LANGUAGE, "auto");
        return "auto".equalsIgnoreCase(v) ? "auto" : normalizeLanguage(v);
    }

    static String systemLanguage(Context context) {
        java.util.Locale locale = null;
        try { locale = context.getResources().getConfiguration().locale; } catch (RuntimeException ignored) { }
        if (locale == null) locale = java.util.Locale.getDefault();
        return normalizeLanguage(locale.getLanguage());
    }

    static void setLanguage(Context context, String lang) {
        String v = "auto".equalsIgnoreCase(lang) ? "auto" : normalizeLanguage(lang);
        of(context).edit().putString(LANGUAGE, v).apply();
    }

    static boolean lyrics(Context context) {
        return of(context).getBoolean(LYRICS, true);
    }

    static void setLyrics(Context context, boolean value) {
        of(context).edit().putBoolean(LYRICS, value).apply();
    }

    /** 테마 '터치 효과음'(홈 웹 설정의 복사본, 하단바 웹뷰가 읽음). 기본 켜짐 = 웹 기본값과 같음. */
    static boolean touchBeep(Context context) {
        return of(context).getBoolean(TOUCH_BEEP, true);
    }

    static void setTouchBeep(Context context, boolean value) {
        if (touchBeep(context) != value) of(context).edit().putBoolean(TOUCH_BEEP, value).apply();
    }

    /** 1.0.89: 사이드 공조바 WAM(좌석 버튼 열선=켜짐 / 통풍=꺼짐). 기본 켜짐(열선) = 예전 동작. */
    static boolean seatWarm(Context context) {
        return of(context).getBoolean("seat_warm", true);
    }

    static void setSeatWarm(Context context, boolean value) {
        of(context).edit().putBoolean("seat_warm", value).apply();
    }

    private ThemePrefs() { }

    static SharedPreferences of(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Start the theme by itself after the head unit finished booting. */
    static boolean autoStart(Context context) {
        return of(context).getBoolean(AUTO_START, true);
    }

    static void setAutoStart(Context context, boolean value) {
        of(context).edit().putBoolean(AUTO_START, value).apply();
    }

    /** Draw the theme bottom bar over the stock navigation app. */
    static boolean navBar(Context context) {
        return !SplitExtension.hasBar() && of(context).getBoolean(NAV_BAR, true);
    }

    static void setNavBar(Context context, boolean value) {
        of(context).edit().putBoolean(NAV_BAR, value).apply();
    }

    /** Float the ccNC back/home/menu keys and the now-playing box over stock screens. */
    static boolean corners(Context context) {
        return of(context).getBoolean(CORNERS, false);   // test65: 배포 기본은 꺼짐(사용자가 켠 값은 그대로 유지)
    }

    static void setCorners(Context context, boolean value) {
        of(context).edit().putBoolean(CORNERS, value).apply();
    }

    /** 1.0.56(시험): 홈 지도 칸을 순정 3D 대신 직접 그린 2D 지도로(지도 자료가 있을 때만). 기본 꺼짐. */
    static boolean map2d(Context context) {
        return of(context).getBoolean("home_map_2d", false);
    }

    static void setMap2d(Context context, boolean value) {
        of(context).edit().putBoolean("home_map_2d", value).apply();
    }

    /** 1.0.68: 홈 2D 지도 축척 모드("auto" / "50" / "100", 기본 "auto"). */
    static String map2dScale(Context context) {
        String v = of(context).getString("home_map_2d_scale", "auto");
        if ("50".equals(v) || "100".equals(v)) return v;
        return "auto";
    }

    static void setMap2dScale(Context context, String mode) {
        String v = "50".equals(mode) ? "50" : "100".equals(mode) ? "100" : "auto";
        of(context).edit().putString("home_map_2d_scale", v).apply();
    }

    /** Cover the stock navigation's left buttons with ccNC-styled, touch-through skins (needs the bar). */
    static boolean naviSkin(Context context) {
        return of(context).getBoolean(NAVI_SKIN, false);
    }

    static void setNaviSkin(Context context, boolean value) {
        of(context).edit().putBoolean(NAVI_SKIN, value).apply();
    }

    /**
     * Write stock (5W) setting values from the theme. Off by default: with it off the theme only
     * shows the values and opens the stock screen instead of writing anything.
     */
    static boolean stockWrite(Context context) {
        return of(context).getBoolean(STOCK_WRITE, false);
    }

    /** 고음/중음/저음·전후/좌우를 테마에서 직접 바꾸는지. 기본 켜짐. */
    static boolean soundWrite(Context context) {
        return of(context).getBoolean(SOUND_WRITE, true);
    }

    static void setSoundWrite(Context context, boolean value) {
        of(context).edit().putBoolean(SOUND_WRITE, value).apply();
    }

    /** 퀵 컨트롤(밝기·내비 음량·화면 끄기·음성 메모·후석 취침)을 5W 순정 API로 직접 제어하는지. 기본 켜짐. */
    static boolean quickWrite(Context context) {
        return of(context).getBoolean(QUICK_WRITE, true);
    }

    static void setQuickWrite(Context context, boolean value) {
        of(context).edit().putBoolean(QUICK_WRITE, value).apply();
    }

    /** 1.0.151: 로그 블랙박스(도우미가 최근 기록을 차 안에 돌려 보관). 기본 켜짐. */
    static boolean blackBox(Context context) { return of(context).getBoolean("black_box", true); }

    /** 1.0.156: 홈 지도 주행 기록(위치가 들어가므로 기본 꺼짐, 차 안에만). */
    static boolean driveLog(Context context) { return of(context).getBoolean("drive_log", false); }

    static void setDriveLog(Context context, boolean value) {
        of(context).edit().putBoolean("drive_log", value).apply();
    }

    static void setBlackBox(Context context, boolean value) {
        of(context).edit().putBoolean("black_box", value).apply();
    }

    static void setStockWrite(Context context, boolean value) {
        of(context).edit().putBoolean(STOCK_WRITE, value).apply();
    }

    /** 즐겨찾기(☆) 버튼으로 짧게 ccNC 테마 / 길게 순정 5W 홈 전환 사용 여부. 기본 켜짐. */
    static boolean customKeyHome(Context context) {
        return of(context).getBoolean(CUSTOM_KEY_HOME, true);
    }

    static void setCustomKeyHome(Context context, boolean value) {
        of(context).edit().putBoolean(CUSTOM_KEY_HOME, value).apply();
    }

    /** 차량 MEDIA 버튼으로 짧게 ccNC 미디어 허브 / 길게 순정 5W MediaGate 탈출구 사용 여부. 기본 켜짐. */
    static boolean mediaKeyHub(Context context) {
        return of(context).getBoolean(MEDIA_KEY_HUB, true);
    }

    static void setMediaKeyHub(Context context, boolean value) {
        of(context).edit().putBoolean(MEDIA_KEY_HUB, value).apply();
    }

    /** 차량 SETUP 버튼으로 짧게 ccNC 설정 / 길게 순정 5W 설정 탈출구 사용 여부. 기본 켜짐. */
    static boolean setupKeySettings(Context context) {
        return of(context).getBoolean(SETUP_KEY_SETTINGS, true);
    }

    static void setSetupKeySettings(Context context, boolean value) {
        of(context).edit().putBoolean(SETUP_KEY_SETTINGS, value).apply();
    }

    /**
     * 순정 내비가 앞이면 하단바를 늘 둔다(ccNC 처럼). 지도를 눌러도 하단바를 내리지 않고, 좌표 찍기 단추는 하단바에 띄운다.
     * 끄면 예전처럼 지도를 누를 때 18초 내려 순정 하단줄을 보인다. 기본 켜짐(2026-11-30).
     */
    static boolean navBarAlways(Context context) {
        return of(context).getBoolean(NAV_BAR_ALWAYS, true);
    }

    static void setNavBarAlways(Context context, boolean value) {
        of(context).edit().putBoolean(NAV_BAR_ALWAYS, value).apply();
    }

    /**
     * 1.0.83: 지도 사이드 공조바 모드.
     * - "off": 기본 전체 하단바(1920px, bar_guard 기준값)
     * - "rail": 우리 세로 공조바(94px, x=1826..1920) 표시 + 하단바(0..1826)·나우플레이바(1280..1826) 경계 정렬
     * - "align": HMG-API 분할위젯의 공조바(76px)와 연동(우리 공조바 미표시, 하단바만 0..1844·나우플레이바 1280..1844로 정렬)
     */
    static String sideClimateMode(Context context) {
        SharedPreferences p = of(context);
        if (p.contains(SIDE_CLIMATE_BAR)) {
            try {
                String s = p.getString(SIDE_CLIMATE_BAR, "off");
                if ("rail".equals(s) || "align".equals(s)) return s;
                return "off";
            } catch (ClassCastException legacyBool) {
                return p.getBoolean(SIDE_CLIMATE_BAR, false) ? "rail" : "off";
            }
        }
        return "off";
    }

    static boolean sideClimateBar(Context context) {
        return "rail".equals(sideClimateMode(context));
    }

    static boolean sideClimateAligned(Context context) {
        String m = sideClimateMode(context);
        return "rail".equals(m) || "align".equals(m);
    }

    /** 1.0.87: 오른쪽 공조바 폭(1920 기준). 우리 공조바 = 하단바 높이와 같은 94, HMG 공조바 = 76(깃허브 ClimateRail.WIDTH), 꺼짐 = 0. */
    static final int RAIL_OURS = 94, RAIL_HMG = 76;
    static int sideClimateRailRef(Context context) {
        String m = sideClimateMode(context);
        return "rail".equals(m) ? RAIL_OURS : "align".equals(m) ? RAIL_HMG : 0;
    }

    static void setSideClimateMode(Context context, String mode) {
        String v = "rail".equals(mode) ? "rail" : "align".equals(mode) ? "align" : "off";
        of(context).edit().putString(SIDE_CLIMATE_BAR, v).apply();
    }

    /** 1.0.83: 전화 수신·발신 표시 방식 ("banner" = 위쪽 배너(받기·끊기), "split" = 분할 화면 전체, "off" = HMG 위젯 사용). 기본 "banner". */
    static String callPopupMode(Context context) {
        String v = of(context).getString(CALL_POPUP_MODE, "banner");
        if ("split".equals(v) || "off".equals(v)) return v;
        return "banner";
    }

    static void setCallPopupMode(Context context, String mode) {
        String v = "split".equals(mode) ? "split" : "off".equals(mode) ? "off" : "banner";
        of(context).edit().putString(CALL_POPUP_MODE, v).apply();
    }

    /** 1.0.83: 지도 위 상단 가운데 음성명령 pill 오버레이 표시(결과 목록은 순정 양보). 기본 켜짐. */
    static boolean voiceOverlay(Context context) {
        return of(context).getBoolean(VOICE_OVERLAY, true);
    }

    static void setVoiceOverlay(Context context, boolean value) {
        of(context).edit().putBoolean(VOICE_OVERLAY, value).apply();
    }

    /**
     * 1.0.179 (이슈 #30 개선 1): 내비 ↔ Android Auto 왕복 시 분할화면 상태 유지/고정 정책.
     * - "keep": 기본(변경 안 함)
     * - "navi-full-aa-split": 내비 전체화면 · AA 분할화면 고정
     * - "remember": 내비/AA 각각의 마지막 분할 상태를 기억해 자동 복원
     */
    static String navAaSplitMode(Context context) {
        String v = of(context).getString(NAV_AA_SPLIT_MODE, "keep");
        if ("navi-full-aa-split".equals(v) || "remember".equals(v)) return v;
        return "keep";
    }

    static void setNavAaSplitMode(Context context, String mode) {
        String v = "navi-full-aa-split".equals(mode) ? "navi-full-aa-split"
            : "remember".equals(mode) ? "remember" : "keep";
        of(context).edit().putString(NAV_AA_SPLIT_MODE, v).apply();
    }

    static int savedNavSplit(Context context) { return of(context).getInt(SAVED_NAVI_SPLIT, -1); }
    static void setSavedNavSplit(Context context, boolean open) { of(context).edit().putInt(SAVED_NAVI_SPLIT, open ? 1 : 0).apply(); }
    static int savedAaSplit(Context context) { return of(context).getInt(SAVED_AA_SPLIT, -1); }
    static void setSavedAaSplit(Context context, boolean open) { of(context).edit().putInt(SAVED_AA_SPLIT, open ? 1 : 0).apply(); }

    /**
     * 1.0.179 (이슈 #30 개선 3): 순정 우측 곡/미디어 팝업 차단 후 상단 ccNC 배너 대체 표시 여부.
     * - "off": 우측 팝업 차단만(기본)
     * - "top": 우측 팝업 차단 + 상단 ccNC 스타일 배너 표시
     */
    static String trackPopupMode(Context context) {
        return "top".equals(of(context).getString(TRACK_POPUP_MODE, "off")) ? "top" : "off";
    }

    static void setTrackPopupMode(Context context, String mode) {
        of(context).edit().putString(TRACK_POPUP_MODE, "top".equals(mode) ? "top" : "off").apply();
    }

    /** 1.0.181: 화면 아래에서 위로 스와이프해 공조·시트 팝업을 여는 제스처 사용 여부. 기본 켜짐. */
    static boolean climateSwipe(Context context) {
        return of(context).getBoolean(CLIMATE_SWIPE, true);
    }

    static void setClimateSwipe(Context context, boolean value) {
        of(context).edit().putBoolean(CLIMATE_SWIPE, value).apply();
    }
}
