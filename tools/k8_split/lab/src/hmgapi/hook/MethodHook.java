package hmgapi.hook;

/** Emulator lab only. Same surface as the HMG-API stub. */
public abstract class MethodHook {
    protected void beforeHookedMethod(Param p) throws Throwable {}
    protected void afterHookedMethod(Param p) throws Throwable {}
    public static class Param {
        public Object thisObject;
        public Object[] args;
        Object result;
        Throwable throwable;
        public boolean returnEarly;
        public void setResult(Object v) { result = v; returnEarly = true; }
        public Object getResult() { return result; }
        public boolean hasThrowable() { return throwable != null; }
        public Throwable getThrowable() { return throwable; }
    }
}
