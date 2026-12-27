package io.github.k8home;

import android.content.ContentResolver;
import android.content.pm.PackageManager;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.util.Log;
import android.text.format.DateFormat;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;

final class HeadUnitInfo {
    private HeadUnitInfo() {}

    static JSONObject androidSettings(Context context) {
        JSONObject info = new JSONObject();
        try {
            ContentResolver resolver = context.getContentResolver();
            int brightness = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1);
            int mode = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, -1);
            int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            boolean clock24 = DateFormat.is24HourFormat(context) || isStock24Hour(resolver, context);
            info.put("clock24", clock24);
            info.put("language", context.getResources().getConfiguration().locale.getDisplayName());
            info.put("build", Build.DISPLAY);
            info.put("release", Build.VERSION.RELEASE);
            String brand = vehicleBrand(context);
            if (!brand.isEmpty()) info.put("vehicleBrand", brand);
            info.put("k8Vehicle", isK8Vehicle(context));
            try {
                String version = context.getPackageManager().getPackageInfo(StockNavigation.PACKAGE, 0).versionName;
                if (version != null) info.put("navigationAppVersion", version);
            } catch (PackageManager.NameNotFoundException ignored) { }
            if (brightness >= 0 && brightness <= 255) info.put("brightness", Math.round(brightness * 100f / 255));
            if (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) info.put("brightnessMode", "자동");
            else if (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) info.put("brightnessMode", "수동");
            if (night == Configuration.UI_MODE_NIGHT_YES) info.put("night", "야간");
            else if (night == Configuration.UI_MODE_NIGHT_NO) info.put("night", "주간");
            String selected = Settings.Secure.getString(resolver, Settings.Secure.DEFAULT_INPUT_METHOD);
            InputMethodManager manager = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (manager != null && selected != null) {
                for (InputMethodInfo input : manager.getEnabledInputMethodList()) {
                    if (selected.equals(input.getId())) {
                        info.put("keyboard", StockMedia.text(input.loadLabel(context.getPackageManager())));
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
            // OEM builds may restrict individual settings. Only display values that were read.
        }
        return info;
    }

    /**
     * 차량 관련 시스템 속성(읽기 전용).
     * 근거: 순정 차량 설정 앱 dex 문자열(docs/차량설정-연동조사.md 2절).
     * 값의 뜻은 아직 확인되지 않았으므로 화면에는 "순정 값 N"으로 보여 준다.
     */
    static void vehicleProps(JSONObject info) {
        try {
            info.put("vehicleSettingShown", property("persist.sys.showVehicleSetting"));
            info.put("driverAssistance", property("persist.sys.VSDriverAssistance"));
            info.put("ambientLight", property("persist.sys.usmAmbientLight"));
            info.put("moodLamp", property("persist.sys.usmMoodLamp"));
            info.put("asdSetting", property("persist.sys.usmASDsetting"));
            info.put("seatPositioning", property("persist.sys.seatPositioning"));
            info.put("seatWheelHeat", property("persist.sys.seatWheelHeat"));
            info.put("seatMemory", property("persist.sys.showSeatMemoryt"));
            info.put("frontSeatShown", property("persist.sys.showSWRCFrontSeat"));
            info.put("climateTunnel", property("persist.sys.climate.tunnelsect"));
            info.put("climateOther", property("persist.sys.climate.othersect"));
            info.put("climateRecMode", property("persist.sys.climate.recmodeplus"));
            info.put("climateSupport", property("persist.sys.climate.support"));
            info.put("smartImsOption", property("persist.sys.smartImsOption"));
            info.put("performanceGauge", property("persist.sys.performancegauge"));
        } catch (Exception ignored) { }
    }

    static JSONObject savedVehicleSettings(Context context) {
        JSONObject info = new JSONObject();
        try {
            String brand = vehicleBrand(context);
            if (!brand.isEmpty()) info.put("vehicleBrand", brand);
            info.put("k8Vehicle", isK8Vehicle(context));
            info.put("vehicleCode", property("ro.product.vehicleinfo"));
            String swVer = property("ro.build.product2");
            if (swVer.isEmpty()) swVer = property("ro.build.product");
            if (!swVer.isEmpty()) info.put("swVersion", swVer);
            String model = property("ro.product.model");
            if (swVer.contains("S5W") || "wp_daudioplus".equals(model)) {
                info.put("platform", "표준형 5W세대 내비게이션");
            } else {
                String board = property("ro.board.platform");
                if (!board.isEmpty()) info.put("platform", board);
            }
            String btName = "";
            try {
                btName = StockMedia.text(Settings.Secure.getString(context.getContentResolver(), "bluetooth_name"));
            } catch (Exception ignored) { }
            if (btName.isEmpty()) btName = property("ro.product.bt.device.name");
            if (btName.length() > 40) btName = btName.substring(0, 40);
            if (!btName.isEmpty()) info.put("btName", btName);
            try {
                StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
                long blockSize = stat.getBlockSizeLong();
                long availMb = (stat.getAvailableBlocksLong() * blockSize) / (1024L * 1024L);
                long totalMb = (stat.getBlockCountLong() * blockSize) / (1024L * 1024L);
                if (totalMb > 0) {
                    info.put("storageFreeMb", availMb);
                    info.put("storageTotalMb", totalMb);
                }
            } catch (Exception ignored) { }
            info.put("driveModeOption", property("ro.product.opt.drivemode"));
            info.put("clusterTheme", property("persist.sys.setting.cluster"));
            sound(context, info);
            int user = profile(context, info);
            readProjectionSetting(context, info, "projectionUsb", "phoneprojection_setting_enable_usb_cable", user);
            readProjectionSetting(context, info, "projectionWireless", "phoneprojection_setting_enable_wireless", user);
            JSONObject stock = stockSettings(context, user);
            java.util.Iterator<String> keys = stock.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                info.put(key, stock.get(key));
            }
            collectedSettings(context, info, user);
            vehicleProps(info);
            preferStockTone(info, "soundTreble");
            preferStockTone(info, "soundMiddle");
            preferStockTone(info, "soundBass");
            preferStockTone(info, "soundAutoVolume");
            info.put("soundRaw", StockSound.raw(context));
        } catch (Exception ignored) { }
        return info;
    }

    /**
     * Stock (5W) setting values the theme can read without any permission. The namespaces of these
     * keys are not documented, so system, global and secure are tried in turn.
     */
    static JSONObject stockSettings(Context context, int driver) {
        JSONObject info = new JSONObject();
        try {
            ContentResolver resolver = context.getContentResolver();
            readStockInt(resolver, info, "buttonNavLeft", "btn_n_left", driver);
            readStockInt(resolver, info, "buttonNavRight", "btn_n_right", driver);
            readStockInt(resolver, info, "buttonSeek", "button_settings_seek", driver);
            readStockInt(resolver, info, "tuneKnob", "tune_knob_function", driver);
            readStockInt(resolver, info, "autoTime", Settings.System.AUTO_TIME, driver);
            String clock = readStockTimeFormat(resolver, driver);
            if (clock != null && !clock.isEmpty()) {
                info.put("timeFormat", "24".equals(clock) ? "24시간" : "12시간");
            }
        } catch (Exception ignored) { }
        return info;
    }

    /** 1.0.186 (이슈 #36): 5W 순정 24시간제 설정은 time_12_24_dr1/dr2 또는 System/Global/Secure에 저장된다. */
    private static String readStockTimeFormat(ContentResolver resolver, int driver) {
        if (resolver == null) return null;
        String[] keys = driver > 0
            ? new String[] { Settings.System.TIME_12_24 + "_dr" + driver, Settings.System.TIME_12_24 }
            : new String[] { Settings.System.TIME_12_24, Settings.System.TIME_12_24 + "_dr1", Settings.System.TIME_12_24 + "_dr2" };
        for (String key : keys) {
            for (int space = 0; space < 3; space++) {
                try {
                    String v = space == 0 ? Settings.System.getString(resolver, key)
                        : (space == 1 ? Settings.Global.getString(resolver, key) : Settings.Secure.getString(resolver, key));
                    if ("24".equals(v) || "12".equals(v)) return v;
                } catch (Exception ignored) { }
            }
        }
        return null;
    }

    private static boolean isStock24Hour(ContentResolver resolver, Context context) {
        int driver = 0;
        try {
            JSONObject tmp = new JSONObject();
            driver = profile(context, tmp);
        } catch (Exception ignored) { }
        return "24".equals(readStockTimeFormat(resolver, driver));
    }

    private static void readStockInt(ContentResolver resolver, JSONObject info, String field, String key,
                                     int driver) {
        String[] keys = driver > 0 ? new String[] {key + "_dr" + driver, key} : new String[] {key};
        for (String name : keys) {
            for (int space = 0; space < 3; space++) {
                try {
                    int value;
                    if (space == 0) {
                        value = Settings.System.getInt(resolver, name, -1);
                    } else if (space == 1) {
                        value = Settings.Global.getInt(resolver, name, -1);
                    } else {
                        value = Settings.Secure.getInt(resolver, name, -1);
                    }
                    if (value >= 0) {
                        info.put(field, value);
                        return;
                    }
                } catch (Exception ignored) { }
            }
        }
    }

    /** 문자열 값(시간·언어 등) 읽기. 접미사 키를 먼저 보고 없으면 접미사 없는 키를 본다. */
    private static void readStockString(ContentResolver resolver, JSONObject info, String field, String key,
                                        int driver) {
        String[] keys = driver > 0 ? new String[] {key + "_dr" + driver, key} : new String[] {key};
        for (String name : keys) {
            for (int space = 0; space < 3; space++) {
                try {
                    String value;
                    if (space == 0) {
                        value = Settings.System.getString(resolver, name);
                    } else if (space == 1) {
                        value = Settings.Global.getString(resolver, name);
                    } else {
                        value = Settings.Secure.getString(resolver, name);
                    }
                    if (value != null && !value.isEmpty()) {
                        info.put(field, value);
                        return;
                    }
                } catch (Exception ignored) { }
            }
        }
    }

    /** 현재 운전자 번호(user_profile_driver). 접미사 키(_dr1 등)를 고를 때 쓴다. */
    private static int driverNumber(ContentResolver resolver, int fallback) {
        try {
            int value = Settings.System.getInt(resolver, "user_profile_driver", -1);
            if (value >= 0) return value;
        } catch (Exception ignored) { }
        try {
            int value = Settings.Global.getInt(resolver, "user_profile_driver", -1);
            if (value >= 0) return value;
        } catch (Exception ignored) { }
        return fallback;
    }

    /**
     * 실차(5W)에서 모은 순정 설정 키를 읽기 전용으로 읽는다.
     * 근거: docs/5W-순정설정-실차수집.md 의 "테마가 읽을 수 있는 순정 설정 키" 표.
     * 쓰기는 하지 않는다.
     */
    private static void collectedSettings(Context context, JSONObject info, int driver) {
        try {
            ContentResolver resolver = context.getContentResolver();
            int drv = driverNumber(resolver, driver);
            // 사운드·안내·디스플레이·일반 등
            String[][] ints = {
                {"navGuideMute", "sound_mute_nav_guide"}, {"welcomeSound", "use_welcome_message"},
                {"voiceType", "voice_type_information"}, {"kakaoVoice", "kakao_friends_voice_information"},
                {"vrWakeup", "vr_enable_wakeup"}, {"vrBargein", "vr_enable_bargein"},
                {"rearVoiceLock", "rear_voice_recognition_lock"}, {"bluelightEnable", "bluelight_enable"},
                {"bluelightMode", "bluelight_mode"}, {"bluelightLevel", "bluelight_level"},
                {"keepLastMode", "keep_last_mode"}, {"mediaNotification", "media_notification"},
                {"timeFormat12", "time_12_24"}, {"gpsAutoTime", "gps_auto_time"}, {"summerTime", "summer_time"},
                {"volTuneSwap", "vol_tuneknob_swap"}, {"tuneKnobFunction", "tune_knob_function"},
                {"buttonSeek", "button_settings_seek"}, {"soundPositionMode", "sound_position_mode"},
                {"soundPositionSeat", "sound_position_seat"}, {"rearSleepMode", "rear_sleep_mode"},
                {"daylightBright", "daylight_bright"}, {"nightBright", "night_bright"},
                {"splitScreenOn", "split_screen_on"}, {"waitingDisplayType", "waiting_display_type"},
                {"clockWidgetType", "clock_widget_type"}, {"analogClockType", "analog_clock_type"},
                {"rearCameraOption", "rear_camera_option"}, {"cameraBrightDay", "camera_bright_setting_day"},
                {"cameraBrightNight", "camera_bright_setting_night"},
                {"mediaRepeatFolder", "media_repeat_folder"}, {"androidAutoOsd", "androidauto_ss_osd"},
                {"carPlayOsd", "carplay_ss_osd"}, {"soundRnc", "sound_rnc"}, {"soundAdpAnc", "sound_adp_anc"}
            };
            for (String[] row : ints) readStockInt(resolver, info, row[0], row[1], drv);
            // 접미사 없는 키(운전자 구분 없음)
            readStockInt(resolver, info, "videoAspectRatio", "video_aspect_ratio", 0);
            readStockInt(resolver, info, "driveModeNotification", "drivemode_notification", 0);
            readStockInt(resolver, info, "seatPositionAlert", "seat_position_alert", 0);
            // 문자열 값
            readStockString(resolver, info, "bluelightStart", "bluelight_starttime", drv);
            readStockString(resolver, info, "bluelightEnd", "bluelight_endtime", drv);
            readStockString(resolver, info, "languageType", "language_type", drv);
            // 고음/중음/저음: USER_ 접미사 키에 10을 0으로 저장한다(14 = +4)
            // 운전자 1·2는 _USER_1·_USER_2, 손님(0)은 _GUEST 로 저장된다(실차 설정 표).
            String user = drv > 0 ? "_USER_" + drv : "_GUEST";
            readTone(resolver, info, "soundTreble", "hkmc_sndset_treble" + user);
            readTone(resolver, info, "soundMiddle", "hkmc_sndset_middle" + user);
            readTone(resolver, info, "soundBass", "hkmc_sndset_bass" + user);
            // 오디오 음량 자동 줄이기
            readStockInt(resolver, info, "soundAutoVolumeKey", "hkmc_sndset_auto_adjusting_vol" + user, 0);
            // 사용자 버튼과 MODE 버튼은 시스템 속성이다
            info.put("buttonNavi", property("persist.sys.key.custom"));
            info.put("buttonHandle", property("persist.sys.key.swrccustom"));
            String mode = property("persist.sys.key.mode");
            if (mode != null && !mode.isEmpty()) {
                try {
                    info.put("buttonMode", Integer.parseInt(mode));
                } catch (NumberFormatException ignored) {
                    info.put("buttonMode", mode);
                }
            }
        } catch (Exception ignored) { }
    }

    /**
     * 앰프 상태 객체 값과 순정 설정 키 값이 다르면 설정 키 쪽 값을 쓴다. 다르면 로그에 남긴다.
     */
    private static void preferStockTone(JSONObject info, String field) {
        try {
            if (!info.has(field + "Key")) return;
            int fromKey = info.getInt(field + "Key");
            if (info.has(field)) {
                int fromAmp = info.optInt(field, fromKey);
                if (fromAmp != fromKey) {
                    Log.i("K8Settings", field + ": 앰프 " + fromAmp + " ≠ 설정 키 " + fromKey
                        + " → 설정 키 값을 씁니다");
                }
            }
            info.put(field, fromKey);
            info.remove(field + "Key");
        } catch (Exception ignored) { }
    }

    /** 톤 값(10 = 0 기준)을 화면용 수로 바꾼다. */
    private static void readTone(ContentResolver resolver, JSONObject info, String field, String key) {
        String[] names = key.startsWith("hkmc_sndset") && key.contains("_USER_") ? new String[] {key} :
            new String[] {key};
        for (String name : names) {
            for (int space = 0; space < 3; space++) {
                try {
                    int value;
                    if (space == 0) {
                        value = Settings.System.getInt(resolver, name, -1);
                    } else if (space == 1) {
                        value = Settings.Global.getInt(resolver, name, -1);
                    } else {
                        value = Settings.Secure.getInt(resolver, name, -1);
                    }
                    if (value >= 0) {
                        info.put(field, value - 10);
                        return;
                    }
                } catch (Exception ignored) { }
            }
        }
    }

    static int profile(Context context, JSONObject info) {
        try {
            Class<?> api = Class.forName("com.hkmc.userprofile.UserProfileManager");
            Object manager = api.getConstructor(Context.class).newInstance(context.getApplicationContext());
            Object type = api.getMethod("getUserType").invoke(manager);
            if (!(type instanceof Integer)) return -1;
            int user = (Integer) type;
            if (user < 0 || user > 2) return -1;
            String name = StockMedia.text(api.getMethod("getUserName", int.class).invoke(manager, user));
            if (name.isEmpty() && user > 0) name = "운전자 " + user;
            if (!name.isEmpty()) info.put("profileName", name);
            info.put("profileUser", user);   // 테마 홈 왼쪽 위 이름: 1 → 운전자 1 자리, 2 → 운전자 2 자리
            return user;
        } catch (Exception | LinkageError ignored) {
            // The automotive library is optional and the firmware may require its own permissions.
            return -1;
        }
    }

    /**
     * 순정 사용자 프로필 사진(운전자 1·2)을 읽는다.
     * 순정 UserProfileConstants$ProfileImageType 기준(automotive.odex 실측):
     * - imgId 1..3: 기본 아바타 1..3 (pro_ic_detailinfo_03_01..03)
     * - imgId == 4: IMAGE_TMS 기아 커넥트/블루링크 커스텀 사진(UserProfileManager.getTmsProfileImage)
     * - imgId 5..12: 기본 아바타 4..11 (pro_ic_detailinfo_03_04..11, 즉 imgId - 1)
     */
    static byte[] profileImage(Context context, int user) {
        if (context == null || (user != 1 && user != 2)) return null;
        int imgId = -1;
        Object manager = null;
        Class<?> api = null;
        try {
            api = Class.forName("com.hkmc.userprofile.UserProfileManager");
            manager = api.getConstructor(Context.class).newInstance(context.getApplicationContext());
            Object id = api.getMethod("getUserImg", int.class).invoke(manager, user);
            if (id instanceof Integer) imgId = (Integer) id;
        } catch (Exception | LinkageError ignored) { }
        if (imgId < 1 || imgId > 12) {
            try {
                String key = user == 1 ? "user_profile_diriver1_img" : "user_profile_diriver2_img";
                imgId = Settings.System.getInt(context.getContentResolver(), key, -1);
            } catch (Exception ignored) { }
        }
        if (imgId == 4 && api != null && manager != null) {
            try {
                Object raw = api.getMethod("getTmsProfileImage", int.class).invoke(manager, user);
                if (raw instanceof byte[] && ((byte[]) raw).length > 0) {
                    android.util.Log.i("K8Home", "stock profile photo user=" + user + " tms=" + ((byte[]) raw).length + "B");
                    return (byte[]) raw;
                }
            } catch (Exception | LinkageError ignored) { }
        }
        android.util.Log.i("K8Home", "stock profile user=" + user + " imgId=" + imgId + " api=" + (manager != null));
        try {
            String pkg = "com.hkmc.system.app.userprofile";
            android.content.res.Resources res = context.getPackageManager().getResourcesForApplication(pkg);
            int resId = 0;
            String name = "";
            if (imgId == 4) {
                String brand = vehicleBrand(context);
                String tmsDrawable = "hyundai".equals(brand) ? "pro_ic_detailinfo_03_bluelink"
                    : "genesis".equals(brand) ? "pro_ic_detailinfo_03_genesis"
                    : "pro_ic_detailinfo_03_kiaconnect";
                resId = res.getIdentifier(tmsDrawable, "drawable", pkg);
                if (resId != 0) name = tmsDrawable;
            }
            if (resId == 0) {
                int resNum;
                if (imgId >= 1 && imgId <= 3) resNum = imgId;
                else if (imgId >= 5 && imgId <= 12) resNum = imgId - 1;
                else resNum = user == 2 ? 2 : 1;
                name = String.format(java.util.Locale.US, "pro_ic_detailinfo_03_%02d", resNum);
                resId = res.getIdentifier(name, "drawable", pkg);
            }
            if (resId == 0) return null;
            java.io.InputStream in = res.openRawResource(resId);
            try {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                byte[] bytes = out.toByteArray();
                if (bytes.length > 0) {
                    android.util.Log.i("K8Home", "stock profile photo user=" + user + " imgId=" + imgId + " res=" + name + " " + bytes.length + "B");
                    return bytes;
                }
            } finally {
                try { in.close(); } catch (Exception ignored) { }
            }
        } catch (Exception | LinkageError ignored) { }
        return null;
    }

    /** Raw amplifier values from the automotive library's MicomAudioStatus; the scale is not decoded yet. */
    private static void sound(Context context, JSONObject info) {
        try {
            Class<?> api = Class.forName("com.hkmc.media.MicomAudioManager");
            Object manager = api.getConstructor(Context.class).newInstance(context.getApplicationContext());
            Object status = api.getMethod("getStatus").invoke(manager);
            if (status == null) return;
            String[][] fields = {
                {"soundTreble", "mTreble"}, {"soundMiddle", "mMiddle"}, {"soundBass", "mBass"},
                {"soundBalance", "mBalance"}, {"soundFade", "mFade"}, {"soundSdvc", "mSDVC"},
                {"soundPriority", "mSoundPriority"}, {"soundAmpType", "mAmpType"},
                {"soundAutoVolume", "mAutoAdjustingVolumeSetting"}, {"soundReverseDim", "mDimVolumeInReverse"},
                {"soundNaviDuringCall", "mNaviDuringCall"}, {"soundBeepMode", "mBeepMode"},
                {"soundSurround", "mSurround"}, {"soundBoseCp", "mBoseCPMode"},
                {"soundMeridian", "mMeridianHorizonMode"}, {"soundQLS", "mQLS"},
                {"soundLiveDynamic", "mLiveDynamic"}, {"soundEqMode", "mEqMode"},
                {"soundVariableEq", "mVariableEqMode"}, {"soundRearSleep", "mIsRearSleepOn"},
                {"soundPowerTreble", "mPowerTreble"}, {"soundVolume", "mVolume"},
                {"soundVuiVolume", "mVuiVolume"}, {"soundMicVolume", "mMicVolume"},
                {"soundUvoVolume", "mUvoBlueVolume"}, {"soundAsl", "mAsl"}, {"soundAsd", "mAsdMode"}
            };
            for (String[] field : fields) {
                try {
                    Object value = status.getClass().getField(field[1]).get(status);
                    if (value instanceof Boolean) {
                        info.put(field[0], ((Boolean) value).booleanValue() ? 1 : 0);
                    } else if (value instanceof Number && ((Number) value).intValue() != -1) {
                        info.put(field[0], ((Number) value).intValue());
                    }
                } catch (NoSuchFieldException ignored) { }
            }
        } catch (Exception | LinkageError ignored) {
            // The audio service may refuse a normal app. Only values that were read are shown.
        }
    }

    private static void readProjectionSetting(Context context, JSONObject info, String field, String key, int user)
            throws JSONException {
        if (user < 0) return;
        int flag = Settings.System.getInt(context.getContentResolver(), user == 0 ? key : key + "_dr" + user, -1);
        if (flag == 0 || flag == 1) info.put(field, flag == 1 ? "켜짐" : "꺼짐");
    }

    private static volatile String cachedVehicleBrand;
    private static volatile Boolean cachedK8Vehicle;

    /**
     * K8(프로젝트 코드 GL3) 전용 기능 판별(마이 드라이브 K8ECS 위젯 등).
     * 1) ro.product.vehicleinfo / ro.build.product2 / ro.build.product / Build.PRODUCT·DEVICE 의 GL3 코드
     * 2) K8ECS 앱(io.github.k8ecs.hu)이 실제로 설치되어 있으면 K8 호환으로 허용
     */
    static boolean isK8Vehicle(Context context) {
        Boolean cached = cachedK8Vehicle;
        if (cached != null) return cached.booleanValue();
        boolean k8 = detectK8Vehicle(context);
        cachedK8Vehicle = Boolean.valueOf(k8);
        return k8;
    }

    private static boolean detectK8Vehicle(Context context) {
        String[] props = {
            property("ro.product.vehicleinfo"),
            property("ro.product.vcrm.model"),
            property("ro.build.swversion.display"),
            property("ro.build.product2"),
            property("ro.build.product3"),
            property("ro.build.product"),
            Build.PRODUCT,
            Build.DEVICE
        };
        for (String v : props) {
            if (v == null || v.isEmpty()) continue;
            String up = v.toUpperCase(java.util.Locale.US);
            if (up.startsWith("GL3") || up.contains("_GL3") || up.contains("-GL3") || up.contains(".GL3")) {
                return true;
            }
        }
        if ("1".equals(property("sys.k8ecs.alive"))) return true;
        if (context != null) {
            try {
                context.getPackageManager().getPackageInfo("io.github.k8ecs.hu", 0);
                return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /**
     * K8이 아닌 차량에서는 HMG 분할 위젯 목록(AddonDiscovery)에 K8 전용 MyDriveWidget 자체가 노출되지 않도록
     * 컴포넌트 활성 상태를 차종에 맞춰 1회 동기화한다(현재 상태와 같으면 PackageManager 쓰기 생략).
     */
    static void syncK8OnlyComponents(Context context) {
        if (context == null) return;
        try {
            Context app = context.getApplicationContext();
            PackageManager pm = app.getPackageManager();
            android.content.ComponentName cmp = new android.content.ComponentName(app, MyDriveWidget.class);
            int want = isK8Vehicle(app)
                ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            int cur = pm.getComponentEnabledSetting(cmp);
            if (want == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    && (cur == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT || cur == PackageManager.COMPONENT_ENABLED_STATE_ENABLED)) {
                return;
            }
            if (cur == want) return;
            pm.setComponentEnabledSetting(cmp, want, PackageManager.DONT_KILL_APP);
            Log.i("K8Home", "MyDriveWidget component state -> " + (want == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ? "ENABLED(K8)" : "DISABLED(non-K8)"));
        } catch (Throwable ignored) { }
    }

    /**
     * 차량 제조사 구분("hyundai" / "kia" / "genesis" / "").
     * 1) 순정 프레임워크 MobisBuildFeature 상수
     * 2) Build·시스템 속성(wp_daudioplus_hyundai_kr / wp_daudioplus_kia_kr 등)
     * 3) 순정 텔레매틱스 앱(com.hkmc.telematics.apps.Vrm.main) 라벨(Bluelink / Kia Connect)
     */
    static String vehicleBrand(Context context) {
        String cached = cachedVehicleBrand;
        if (cached != null) return cached;
        String brand = detectVehicleBrand(context);
        cachedVehicleBrand = brand;
        return brand;
    }

    private static boolean mobisFlag(Class<?> cls, String name) {
        try {
            return cls.getField(name).getBoolean(null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String detectVehicleBrand(Context context) {
        // 1) 순정 프레임워크 MobisBuildFeature (현대/기아/제네시스 ROM 분기 상수)
        try {
            Class<?> feat = Class.forName("com.mobis.config.MobisBuildFeature");
            if (mobisFlag(feat, "FEATURE_GENESIS")) return "genesis";
            boolean hyundai = mobisFlag(feat, "USE_ADVANCEDUI_HYUNDAI")
                || mobisFlag(feat, "USE_NEW_GUI_4TH_HYUNDAI");
            boolean kia = mobisFlag(feat, "USE_ADVANCEDUI_KIA")
                || mobisFlag(feat, "USE_NEW_GUI_4TH_KIA");
            if (hyundai && !kia) return "hyundai";
            if (kia && !hyundai) return "kia";
        } catch (Throwable ignored) { }

        // 2) Build / 시스템 속성 ("hyundai mobis" 제조사 표기는 오탐 방지를 위해 제외)
        if ("true".equalsIgnoreCase(property("ro.product.opt.genesis"))) return "genesis";
        StringBuilder props = new StringBuilder();
        String[] vals = {
            Build.PRODUCT, Build.BRAND, Build.DEVICE, Build.DISPLAY,
            property("ro.build.product"), property("ro.build.product2"),
            property("ro.product.name"), property("ro.product.brand")
        };
        for (String v : vals) {
            if (v == null || v.isEmpty()) continue;
            String low = v.toLowerCase(java.util.Locale.US).replace("hyundai mobis", "")
                .replace("hyundai_mobis", "").replace("hyundaimobis", "");
            props.append(' ').append(low);
        }
        String joined = props.toString();
        if (joined.contains("genesis")) return "genesis";
        if (joined.contains("hyundai")) return "hyundai";
        if (joined.contains("kia")) return "kia";

        // 3) 순정 텔레매틱스 앱 라벨 (Bluelink/myHyundai vs Kia Connect/UVO)
        if (context != null) {
            try {
                PackageManager pm = context.getPackageManager();
                CharSequence lbl = null;
                try {
                    lbl = pm.getActivityInfo(StockApps.KIA_CONNECT, 0).loadLabel(pm);
                } catch (Throwable ignored) { }
                if (lbl == null || lbl.length() == 0) {
                    lbl = pm.getApplicationLabel(pm.getApplicationInfo(StockApps.KIA_CONNECT.getPackageName(), 0));
                }
                if (lbl != null) {
                    String s = lbl.toString().toLowerCase(java.util.Locale.US);
                    if (s.contains("genesis") || s.contains("제네시스")) return "genesis";
                    if (s.contains("bluelink") || s.contains("블루링크")
                        || s.contains("hyundai") || s.contains("현대")) return "hyundai";
                    if (s.contains("kia") || s.contains("uvo") || s.contains("기아")) return "kia";
                }
            } catch (Throwable ignored) { }
        }
        return "";
    }

    private static volatile java.lang.reflect.Method sysPropGet;
    private static volatile boolean sysPropChecked;
    private static final java.util.regex.Pattern PROP_VALID = java.util.regex.Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final java.util.concurrent.ConcurrentHashMap<String, String> RO_PROP_CACHE =
        new java.util.concurrent.ConcurrentHashMap<String, String>();

    private static String property(String key) {
        if (key == null || key.isEmpty()) return "";
        boolean readOnly = key.startsWith("ro.");
        if (readOnly) {
            String cached = RO_PROP_CACHE.get(key);
            if (cached != null) return cached;
        }
        // android.os.SystemProperties.get 를 먼저 써서 onResume 마다 /system/bin/getprop 프로세스를 fork 하는 CPU·FD 랙을 없앤다.
        if (!sysPropChecked) {
            sysPropChecked = true;
            try {
                sysPropGet = Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class);
            } catch (Throwable ignored) { }
        }
        if (sysPropGet != null) {
            try {
                String text = StockMedia.text((String) sysPropGet.invoke(null, key, ""));
                String clean = PROP_VALID.matcher(text).matches() ? text : "";
                if (readOnly) RO_PROP_CACHE.put(key, clean);
                return clean;   // SystemProperties 가 성공하면 절대 getprop 포크로 폴백하지 않는다(FD/좀비 누수 차단)
            } catch (Throwable ignored) { }
        }
        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/getprop", key).redirectErrorStream(true).start();
            try { process.getOutputStream().close(); } catch (IOException ignored) { }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"))) {
                String text = StockMedia.text(reader.readLine());
                String clean = PROP_VALID.matcher(text).matches() ? text : "";
                if (readOnly) RO_PROP_CACHE.put(key, clean);
                return clean;
            }
        } catch (IOException | SecurityException ignored) {
            // A missing or restricted property is unknown.
        } finally {
            if (process != null) {
                try { process.getErrorStream().close(); } catch (IOException ignored) { }
                try { process.waitFor(); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                process.destroy();
            }
        }
        return "";
    }
}
