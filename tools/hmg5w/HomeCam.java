import android.graphics.Bitmap;
import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.lang.reflect.Method;
/** 에뮬레이터 전용. 합성된 화면을 메모리에 모았다가 한 파일로 쓴다. CLASSPATH=homecam.jar app_process / HomeCam <ms> <파일> */
public final class HomeCam { public static void main(String[] a) throws Exception {
  long end = SystemClock.uptimeMillis() + Long.parseLong(a[0]); int W = 640, H = 240;
  Method shot = Class.forName("android.view.SurfaceControl").getMethod("screenshot", int.class, int.class);
  List<byte[]> bs = new ArrayList<byte[]>(); List<Long> ts = new ArrayList<Long>(); System.out.println("READY");
  while (SystemClock.uptimeMillis() < end) { Bitmap b = (Bitmap) shot.invoke(null, W, H); long w = System.currentTimeMillis(); Bitmap s = b.copy(Bitmap.Config.RGB_565, false); b.recycle();
    java.nio.ByteBuffer q = java.nio.ByteBuffer.allocate(W * H * 2); s.copyPixelsToBuffer(q); s.recycle(); bs.add(q.array()); ts.add(w); Thread.sleep(40); }
  DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(a[1]), 1 << 16)); o.writeInt(W); o.writeInt(H); o.writeInt(bs.size());
  for (int i = 0; i < bs.size(); i++) { o.writeLong(ts.get(i)); o.write(bs.get(i)); } o.close(); System.out.println("saved " + bs.size()); } }
