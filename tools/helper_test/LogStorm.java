package io.github.k8home.helper;

import android.util.Log;

/** 에뮬레이터 시험용(tools/emu_blackbox.py): 실차처럼 초당 330줄(우리 줄 1% 안팎)을 찍는다. args: 초 [0.1초마다 줄 수, 기본 33] */
public final class LogStorm {
    private static final String[] STOCK = {"[NODE]", "ExSL", "CoNA", "MoodLamp", "CanRx", "AudioFlinger", "vhandler", "BluetoothHf"};

    public static void main(String[] args) throws Exception {
        long end = System.nanoTime() + Integer.parseInt(args[0]) * 1000000000L;
        long n = 0;
        int each = args.length > 1 ? Integer.parseInt(args[1]) : 33;
        while (System.nanoTime() < end) {
            for (int i = 0; i < each; i++, n++) {
                if (n % 100 == 0) Log.i("K8Trace", "storm line=" + n + " speed=" + n % 90);
                else Log.i(STOCK[(int) (n % STOCK.length)], "Vehicle.Cabin.Some.Signal.Path, isForce: false, int value:" + n + " state(Front) activity(Mainview)");
            }
            Thread.sleep(100L);
        }
        System.out.println("storm lines " + n);
    }
}
