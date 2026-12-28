import android.net.LocalServerSocket;
import android.net.LocalSocket;

/** 1.0.196: 에뮬레이터에서 순정 @hscan_mux 를 흉내 낸다(264바이트 프레임, 초당 10번). 사용: app_process /system/bin FakeMux 초 */
public final class FakeMux {
    static void rec(byte[] f, int i, int fn, long v) {
        int p = 11 + 11 * i;
        f[p] = (byte) (fn >> 8); f[p + 1] = (byte) fn; f[p + 2] = 8;
        for (int k = 0; k < 8; k++) f[p + 3 + k] = (byte) (v >> (56 - 8 * k));
    }

    public static void main(String[] a) throws Exception {
        final long end = System.currentTimeMillis() + Long.parseLong(a[0]) * 1000;
        final LocalServerSocket server = new LocalServerSocket("hscan_mux");
        new Thread() { @Override public void run() {
            try { Thread.sleep(end - System.currentTimeMillis()); } catch (InterruptedException ignored) { }
            System.exit(0);
        } }.start();
        System.out.println("MUX_READY");
        while (true) {
            final LocalSocket s = server.accept();
            new Thread() { @Override public void run() {
                try {
                    for (int n = 0; ; n++) {
                        byte[] f = new byte[264];
                        int[] head = {0xff, 0x0b, 0x8e, 0x01, 0x8b, 0xc7, 0, 0, 0, 4, 0};
                        for (int i = 0; i < head.length; i++) f[i] = (byte) head[i];
                        rec(f, 0, 0x22, n / 20 % 2 == 0 ? 0L : 0x0000000040010000L);   // BCM_07: 전조등·미등이 2초마다 바뀜
                        rec(f, 1, 0xd0, 0);
                        rec(f, 2, 0xfc, 0x0000000025252424L);                          // TPMS 37·37·36·36psi
                        rec(f, 3, 0x4d, 0x1122334455667788L);                          // CLU_12: 가려져야 함
                        s.getOutputStream().write(f);
                        Thread.sleep(100);
                    }
                } catch (Exception ignored) { }
            } }.start();
        }
    }
}
