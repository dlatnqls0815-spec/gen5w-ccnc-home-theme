package io.github.k8home.helper;

import android.os.Binder;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;

/**
 * 1.0.158 이슈 #21 시험(에뮬레이터 전용, root app_process): 순정 BCM·DATC·음성 서비스 흉내.
 * 쓰기: FakeCabin <BCM 앞좌석 사양> <음성 앞좌석 사양> <초> → 받은 명령을 "GOT <서비스> <번호> <값>" 으로 찍는다.
 */
public final class FakeCabin {
    static IBinder vrListener;

    interface Reply { int on(int code, Parcel data); }

    static void service(String name, final String token, final Reply r) throws Exception {
        Binder b = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code == INTERFACE_TRANSACTION) { if (reply != null) reply.writeString(token); return true; }
                data.enforceInterface(token);
                int v = r.on(code, data);
                if (reply != null) { reply.writeNoException(); reply.writeInt(v); }
                return true;
            }
        };
        Class.forName("android.os.ServiceManager").getMethod("addService", String.class, IBinder.class).invoke(null, name, b);
    }

    static void tell(int code, int v) {
        IBinder l = vrListener;
        if (l == null) return;
        Parcel d = Parcel.obtain();
        try { d.writeInterfaceToken("com.hkmc.vr.IVRListener"); d.writeInt(v); l.transact(code, d, null, IBinder.FLAG_ONEWAY); }
        catch (Throwable t) { System.out.println("tell failed " + t); }
        finally { d.recycle(); }
    }

    public static void main(String[] a) throws Exception {
        final int bcm = Integer.parseInt(a[0]), vr = Integer.parseInt(a[1]);
        final long life = Integer.parseInt(a[2]) * 1000L;
        Looper.prepareMainLooper();
        service("com.hkmc.micom.bcm", "com.hkmc.bcm.IBCMService", new Reply() {
            @Override public int on(int c, Parcel d) {
                return c == 20 || c == 22 ? bcm : c == 21 || c == 23 ? 2 : c == 24 || c == 26 ? 250 : c == 62 ? 1 : 0;
            }
        });
        service("com.hkmc.micom.datc", "com.hkmc.datc.IDATCService", new Reply() {
            @Override public int on(int c, Parcel d) {
                if (c == 40 || c == 65) System.out.println("GOT datc " + c + " " + d.readInt() + " " + d.readInt());
                return c == 31 || c == 71 ? 1 : 0;
            }
        });
        service("com.hkmc.vr", "com.hkmc.vr.IVRService", new Reply() {
            @Override public int on(int c, Parcel d) {
                if (c == 1) {
                    vrListener = d.readStrongBinder();
                    tell(26, vr); tell(27, vr); tell(28, 2); tell(29, 2); tell(36, 1); tell(37, 1); tell(42, 1); tell(44, 1);
                    return 0;
                }
                if (c == 2) { vrListener = null; return 0; }
                int v = d.dataAvail() >= 4 ? d.readInt() : -1;
                System.out.println("GOT vr " + c + " " + v);
                if (c == 30) tell(28, v);
                if (c == 31) tell(29, v);
                return 0;
            }
        });
        System.out.println("READY");
        new android.os.Handler().postDelayed(new Runnable() { @Override public void run() { System.exit(0); } }, life);
        Looper.loop();
    }
}
