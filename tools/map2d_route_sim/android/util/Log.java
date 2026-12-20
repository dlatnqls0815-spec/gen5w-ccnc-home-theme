package android.util;

/** PC 시험용 가짜 Log(Map2dData 가 쓰는 것만). */
public final class Log {
    private Log() { }
    public static int i(String tag, String msg) { return 0; }
    public static int w(String tag, String msg) { System.err.println("W " + tag + ": " + msg); return 0; }
    public static int w(String tag, String msg, Throwable t) { System.err.println("W " + tag + ": " + msg + " " + t); return 0; }
    public static int e(String tag, String msg) { System.err.println("E " + tag + ": " + msg); return 0; }
    public static int d(String tag, String msg) { return 0; }
}
