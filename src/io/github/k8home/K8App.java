package io.github.k8home;

import android.app.Application;

/** 어떤 화면·서비스보다 먼저 설정 백업을 되살리고(새로 설치된 때만) 바뀔 때마다 백업한다. */
public final class K8App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        SettingsBackup.start(this);
        SplitExtension.start(this);
        OverlayCoordinator.init(this);
    }
}
