package io.github.k8home;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

/** Launch targets verified on the Korean K8 Gen5W head unit. */
final class StockApps {
    static final ComponentName MEDIA = component("com.hkmc.av.app.mediagate/.MediaGateActivity");
    static final ComponentName PHONE = component("com.hkmc.bluetooth/com.android.contacts.DialtactsActivity");
    static final ComponentName RADIO = component("com.hkmc.av.app.radioge/.RadioMainActivity");
    static final ComponentName BLUETOOTH = component("com.daudio.av.app.btaudio.ui/.BtMusicMainActivity");
    static final ComponentName USB = component("com.daudio.av.app.usbmusic/.ui.MusicActivity");
    static final ComponentName NATURE = component("com.hkmc.av.app.naturesound/.ui.NatureSoundActivity");
    static final ComponentName STREAMING = component("com.daudio.app.musicstreaming/.UI.MainActivity");
    static final ComponentName MELON = component("com.daudio.app.musicstreaming/.UI.melon.MelonActivity");
    static final ComponentName GENIE = component("com.daudio.app.musicstreaming/.UI.genie.GenieActivity");
    static final ComponentName PROJECTION = component("com.daudio.app.phoneprojection/.settings.ui.DeviceConnectionSettings");
    static final ComponentName SETTINGS = component("com.android.settings/.Settings");
    static final ComponentName VEHICLE = component("com.android.vehiclesettings/.VehicleSetting");
    static final ComponentName PROFILE = component("com.hkmc.system.app.userprofile/.UserProfileMainActivity");
    // 실차에서 확인한 순정 설정 활동 이름 (docs/5W-순정설정-실차수집.md "순정 설정 활동 이름(확인)")
    static final ComponentName SOUND = component("com.android.soundsettings/.SoundSetting");
    static final ComponentName DISPLAY = component("com.android.displaysettings/.DisplaySetting");
    static final ComponentName GENERAL = component("com.android.generalsettings/.GeneralSettings");
    static final ComponentName BUTTONS = component("com.android.buttonsettings/.ButtonSettings");
    static final ComponentName BLUETOOTH_SETTINGS =
        component("com.android.btsettings/com.android.settings2.bluetooth.BluetoothSettings");
    static final ComponentName WIFI_SETTINGS =
        component("com.hkmc.wifisettings/.WifiClientSettings");
    static final String WIFI_PICK_ACTION = "android.net.wifi.PICK_WIFI_NETWORK";
    static final ComponentName BT_MESSAGE_SETTINGS =
        component("com.android.btsettings/com.android.settings2.bluetooth.MessageSettings");
    static final ComponentName BT_PREDEFINE_MSG =
        component("com.android.btsettings/com.android.settings2.bluetooth.PredefineMessageSettings");
    static final ComponentName BT_SWITCH_AUDIO =
        component("com.android.btsettings/com.android.settings2.bluetooth.SwitchingBTAMode");
    static final ComponentName BT_SYSTEM_INFO =
        component("com.android.btsettings/com.android.settings2.bluetooth.SystemBluetoothInfo");
    static final ComponentName GENERAL_STORAGE = component("com.android.generalsettings/.deviceinfo.StorageMemory");
    // exported=true(매니페스트 확인); 실차 진입 시 extra 필요 여부 확인 필요(실패 시 GENERAL/SETTINGS 폴백).
    static final ComponentName WEB_MANUAL = component("com.android.settings/.customviews.WebManualSub");
    static final ComponentName THEME = component("com.android.themesettings/.MainActivity");
    static final ComponentName THEME_DIGITAL_FRAME = component("com.android.themesettings/.digitalframe.DigitalFrameActivity");
    static final ComponentName DISPLAY_BLUELIGHT_TIME = component("com.android.displaysettings/.DisplayBluelightTime");
    static final ComponentName KIA_CONNECT = component("com.hkmc.telematics.apps.Vrm.main/.BluelinkUvoMenu");
    static final String NOTIFICATIONS_ACTION = "com.hkmc.telematics.apps.notification.NotiManage";
    static final ComponentName NOTIFICATIONS = component("com.hkmc.telematics.apps.Notification/.Management.NotiManage");
    static final ComponentName CLIMATE = component("com.hkmc.telematics.service.apps.climate/.activities.UIClimate");
    static final ComponentName HEV = component("com.hkmc.daudio.app.hev2/.ui.EV_MainActivity");
    /** 1.0.9: 순정 날씨(Kia Connect). 분할 화면 날씨 위젯(RightScreenHome)이 여는 활동과 같다. */
    static final ComponentName WEATHER = component("com.hkmc.telematics.Weather/.ui.WeatherActivity");
    static final ComponentName DVRS = component("com.daudio.app.dvrs/.ui.DvrsActivity");
    static final ComponentName REAR_CARE = component("com.android.rear_care/.RearCareModeMainActivity");
    static final ComponentName DMB = component("com.daudio.av.app.dmb/.ui.DMBActivity");
    static final ComponentName USB_VIDEO = component("com.daudio.av.app.usbvideo/.ui.VideoActivity");
    static final ComponentName VOICE_MEMO = component("com.daudio.app.voicememo/.MainActivity");
    private static final ComponentName RADIO_SERVICE = component("com.hkmc.av.app.radioge/.services.RadioAppService");
    private static final String STREAMING_PACKAGE = "com.daudio.app.musicstreaming";
    private static final ComponentName STREAMING_SERVICE = component("com.daudio.app.musicstreaming/.MusicStreamingService");
    private static final String MELON_SHORTCUT = "com.mobis.intent.action.MELONSTREAMING_SHORTCUT";
    private static final String GENIE_SHORTCUT = "com.mobis.intent.action.GENIESTREAMING_SHORTCUT";
    private static final String EXTRA_SHORTCUT_REASON = "com.hkmc.mode.EXTRA_SHORTCUT_REASON";
    private static final String EXTRA_RUNNING_STATE = "com.hkmc.mode.EXTRA_RUNNING_STATE";
    private static final int STREAMING_ACTIVITY_FLAGS =
        Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP;
    private static final String TAG = "K8StockApps";

    private StockApps() {}

    static boolean open(Context context, ComponentName component) {
        return open(context, new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    static boolean open(Context context, Intent intent) {
        try {
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }

    /**
     * 1.0.19: 순정 날씨(Kia Connect). WeatherActivity 는 내보내지 않은 system 활동이라 테마(일반 uid)는 SecurityException
     * (2026-12-12 실차: 타일이 안 열림) → 직접 열기가 안 되면 system uid 도우미에게 맡긴다. 도우미도 안 되면 안내만.
     */
    static void openWeather(final Context context) {
        if (open(context, WEATHER) || openActivity(context, WEATHER)) return;
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                final String reply = MediaKeys.openStockWeather();
                android.util.Log.i(TAG, "weather via helper: " + (reply == null || reply.isEmpty() ? "no helper" : reply));
                if ("ok".equals(reply)) return;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        android.widget.Toast.makeText(app, "순정 날씨 화면을 열 수 없습니다.", android.widget.Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }, "k8-weather-open").start();
    }

    /** 설정 화면처럼 런처(Category.LAUNCHER) 등록이 안 된 활동을 직접 연다. */
    static boolean openActivity(Context context, ComponentName component) {
        try {
            context.startActivity(new Intent().setComponent(component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }

    static boolean openPlayer(Context context, String source) {
        ComponentName component;
        switch (source) {
            case "bt": component = BLUETOOTH; break;
            case "usb": component = usbMounted() ? USB : MEDIA; break;
            case "radio":
            case "fm":
            case "am": component = RADIO; break;
            case "nature": component = NATURE; break;
            case "dmb": component = DMB; break;
            case "usbvideo": component = USB_VIDEO; break;
            case "melon":
            case "genie":
                return openStreaming(context, "melon".equals(source));
            default: component = MEDIA; break;
        }
        return open(context, component) || (!MEDIA.equals(component) && open(context, MEDIA));
    }

    /*
     * 멜론·지니 열기(test98). 순정 HKMC_MusicStreaming 매니페스트: MELONSTREAMING_SHORTCUT·GENIESTREAMING_SHORTCUT 은 리시버가 아니라
     * 내보낸 서비스 .MusicStreamingService 의 intent-filter 다(권한 없음). 서비스는 receiveShortcutFromModeManager 에서 계정·활성 확인 뒤
     * 음원을 멜론(0x84)·지니(0x83)로 바꾸고 화면을 연다. 활동을 바로 열면 열리지 않았다(실차 보고) → 바로가기를 먼저 보내고,
     * 1.5초 안에 순정 스트리밍 화면이 앞에 오지 않으면 예전처럼 활동을 직접 연다. 바인더 호출은 미디어 작업 스레드에서.
     */
    private static int streamingOpenSeq;   // 미디어 작업 스레드에서만: 마지막 열기 요청만 폴백한다(연타·이탈 뒤 다시 앞으로 오는 것 방지)

    private static boolean openStreaming(Context context, final boolean melon) {
        final Context app = context.getApplicationContext();
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                boolean sent = false;
                try {
                    Intent shortcut = new Intent(melon ? MELON_SHORTCUT : GENIE_SHORTCUT)
                        .setComponent(STREAMING_SERVICE)
                        .putExtra(EXTRA_SHORTCUT_REASON, 1)
                        .putExtra(EXTRA_RUNNING_STATE, 1);
                    sent = app.startService(shortcut) != null;
                } catch (RuntimeException failure) {
                    Log.w(TAG, "streaming shortcut rejected", failure);
                }
                Log.i(TAG, (melon ? "melon" : "genie") + " shortcut sent=" + sent);
                final int seq = ++streamingOpenSeq;
                final ComponentName before = StockNavigation.foreground(app);
                if (!sent) {
                    openStreamingActivity(app, melon);
                    return;
                }
                MediaWork.HANDLER.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (seq != streamingOpenSeq) return;   // 더 새 열기 요청이 있다
                        ComponentName top = StockNavigation.foreground(app);
                        if (top != null && STREAMING_PACKAGE.equals(top.getPackageName())) return;
                        // 그사이 사용자가 다른 앱으로 갔으면 끌어오지 않는다(누른 때 화면 그대로이거나 테마일 때만 폴백)
                        boolean same = top == null || top.equals(before) || app.getPackageName().equals(top.getPackageName());
                        if (!same) return;
                        Log.i(TAG, "streaming shortcut did not open the player (top=" + top + "): open activity");
                        openStreamingActivity(app, melon);
                    }
                }, 550);
            }
        });
        return true;
    }

    private static void openStreamingActivity(Context context, boolean melon) {
        ComponentName activity = melon ? MELON : GENIE;
        Intent direct = new Intent().setComponent(activity).addFlags(STREAMING_ACTIVITY_FLAGS);
        if (!open(context, direct) && !open(context, STREAMING)) open(context, MEDIA);
    }

    static boolean openRadioBand(Context context, boolean fm) {
        String suffix = fm ? "FM1_SHORTCUT" : "AM_SHORTCUT";
        try {
            context.startService(new Intent("com.hkmc.intent.action." + suffix).setComponent(RADIO_SERVICE));
        } catch (RuntimeException ignored) { }
        return open(context, RADIO);
    }

    private static boolean usbMounted() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/mounts"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] fields = line.split(" ", 3);
                if (fields.length >= 2 && fields[1].matches("/(?:storage/usb|mnt/media_rw/usb)[0-2]")) return true;
            }
        } catch (IOException ignored) { }
        return false;
    }

    private static ComponentName component(String flattened) {
        return ComponentName.unflattenFromString(flattened);
    }
}
