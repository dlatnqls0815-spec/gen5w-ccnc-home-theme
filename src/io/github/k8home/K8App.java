package io.github.k8home;

import android.app.Application;
import android.content.ComponentCallbacks2;
import android.util.Log;

/** 어떤 화면·서비스보다 먼저 설정 백업을 되살리고(새로 설치된 때만) 바뀔 때마다 백업한다. */
public final class K8App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        DriveReports.start(this);
        UiFonts.init(this);
        SettingsBackup.start(this);
        SplitExtension.start(this);
        OverlayCoordinator.init(this);
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) return;
        Log.i("K8Perf", "app onTrimMemory level=" + level);
        CoverStore.trimMemory(level);
        BroadcastCoverArt.trimMemory(level);
        BluetoothCoverArt.trimMemory(level);
        StreamingCoverArt.trimMemory(level);
        UsbCoverArt.trimMemory(level);
        UsbMusicClient.trimMemory(level);
        StationArt.trimMemory(level);
        RadioSchedule.trimMemory(level);
        StockWeather.trimMemory(level);
        SplitWidget.trimWarmPool(level);
        QuickSheetService.trimMemory(level);
        io.github.k8home.bridge.core.ArtDecodePool.trimShared(level);
        io.github.k8home.bridge.net.CarBridgeService.trimMemory(level);
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE);
    }
}
