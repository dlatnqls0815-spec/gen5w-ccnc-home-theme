package hmgapi.hook;

import java.lang.reflect.Method;

/**
 * 실차 2026-12-26 11:27:22 분할 프로세스 종료의 재현 시험(tools/k8_split/lab/jit/run_jit.py).
 * 순정 k.w.updateBtAudioSplitStatus 와 같은 꼴(인자 2칸 + 지역 변수 2칸)의 함수를 JIT 이 번역할 만큼 부른 뒤 가로챈다.
 *   K8JIT=late  : 지금까지의 방식. 이미 번역된 함수를 처음 가로챈다.
 *   K8JIT=early : 고친 방식. 부르기 전에 빈 후크를 걸어 두고, 나중에 진짜 후크를 더한다.
 */
final class SelfTest {
    static final class Queue { int removed; void remove(int what) { removed += what; } }
    static final class Service { Queue queue = new Queue(); static Queue of(Service s) { return s.queue; } }
    static class Stub {
        final Service rl = new Service();
        void update(Object status) {
            if (Service.of(rl) == null || status == null) return;
            Service.of(rl).remove(0x66);
            Object m = String.valueOf(status);
            if (m == null) Service.of(rl).remove(1);
        }
    }
    static volatile int seen;

    static void run(Stub s, Object v, int n) { for (int i = 0; i < n; i++) s.update(v); }

    static void selfTest() {
        try {
            String mode = System.getenv("K8JIT");
            Method m = Stub.class.getDeclaredMethod("update", Object.class);
            Stub s = new Stub();
            if ("early".equals(mode)) Bridge.hookMethod(m, new MethodHook() { });
            for (int i = 0; i < 20; i++) { run(s, "a", 2000); Thread.sleep(50); }   // JIT 번역 스레드가 따라올 틈
            int before = s.rl.queue.removed;
            Bridge.log(4, "K8JIT " + mode + " warm=" + before / 0x66);
            Bridge.hookMethod(m, new MethodHook() { @Override protected void beforeHookedMethod(Param p) { seen++; } });
            for (int i = 0; i < 20; i++) { run(s, "a", 100); Thread.sleep(20); }
            int after = (s.rl.queue.removed - before) / 0x66;
            String out = "K8JIT " + mode + " calls=2000 seen=" + seen + " ran=" + after + (seen == 2000 && after == 2000 ? " OK" : " BAD");
            Bridge.log(4, out);
            System.out.println(out);
        } catch (Throwable t) { System.out.println("K8JIT error " + t); t.printStackTrace(); }
    }
}
