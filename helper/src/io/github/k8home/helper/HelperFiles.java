package io.github.k8home.helper;

import java.io.File;

/** 도우미 전용 폴더 권한. */
final class HelperFiles {
    private HelperFiles() {}

    static void chmod(File f, int mode) {
        try {
            Object os = HelperLaunch.libcoreOs();
            os.getClass().getMethod("chmod", String.class, int.class).invoke(os, f.getPath(), mode);
        } catch (Throwable ignored) { }
    }
}
