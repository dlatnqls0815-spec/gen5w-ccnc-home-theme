package android.content;

/** PC 시험용 빈 껍데기(Map2dParking 컴파일만). */
public class Context {
    public Context getApplicationContext() { return this; }
    public java.io.File getFilesDir() { return new java.io.File("."); }
    public java.io.File getDir(String name, int mode) { return new java.io.File("."); }
}
