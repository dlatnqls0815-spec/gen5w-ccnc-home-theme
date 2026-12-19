package io.github.k8home;

import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;

/**
 * 1.0.116 (Phase 5): 커버아트 3종(BluetoothCoverArt·StreamingCoverArt·UsbCoverArt) 공용 워커 스레드 풀.
 * 기존 5개 상시 HandlerThread(k8-album-art, k8-cover-save, k8-stream-cover, k8-stream-cover-save, k8home-usb-art)를
 * 2개(조회용 k8-cover-fetch + 디스크 저장용 k8-cover-save)로 통합해 KitKat 메모리·컨텍스트 스위칭을 절감한다.
 * 각 커버아트 인스턴스는 자체 Handler(looper) 를 생성하므로 removeCallbacksAndMessages(null) 은 서로 간섭하지 않는다.
 */
final class CoverWork {
    private static HandlerThread fetchThread;
    private static HandlerThread saveThread;

    private CoverWork() { }

    static synchronized Looper fetchLooper() {
        if (fetchThread == null) {
            fetchThread = new HandlerThread("k8-cover-fetch");
            fetchThread.start();
        }
        return fetchThread.getLooper();
    }

    static synchronized Looper saveLooper() {
        if (saveThread == null) {
            saveThread = new HandlerThread("k8-cover-save", Process.THREAD_PRIORITY_BACKGROUND);
            saveThread.start();
        }
        return saveThread.getLooper();
    }
}
