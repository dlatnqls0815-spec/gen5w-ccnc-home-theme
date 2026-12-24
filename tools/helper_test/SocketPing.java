package io.github.k8home.helper;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import java.io.BufferedReader;
import java.io.InputStreamReader;

/** 에뮬레이터 시험용(tools/helper_exsl_emu.py --package): 도우미 소켓에 명령 한 줄을 보내고 답을 찍는다. */
public final class SocketPing {
    public static void main(String[] args) throws Exception {
        LocalSocket s = new LocalSocket();
        try {
            s.connect(new LocalSocketAddress(KeyHelper.SOCKET));
            try {
                s.getOutputStream().write(((args.length > 0 ? args[0] : "navistate") + "\n").getBytes("US-ASCII"));
                if (args.length > 1) s.getOutputStream().write(new byte[Integer.parseInt(args[1])]);   // 명령 뒤에 보낼 내용(주행 기록)
            } catch (java.io.IOException ignored) { }
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), "US-ASCII"));
            System.out.println("reply " + r.readLine());
        } finally {
            s.close();
        }
    }
}
