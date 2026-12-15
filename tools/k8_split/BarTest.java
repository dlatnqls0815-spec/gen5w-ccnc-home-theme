package dev.neev.ccnc_media;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Exercise the actual local theme release on KitKat without loading an HMG mod. */
public final class BarTest {
    private static Object field(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }
    static Method method(String cls, String name, Class<?>... types) throws Exception {
        Method m = Class.forName("dev.neev.ccnc_media." + cls).getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m;
    }
    public static void main(String[] args) throws Exception {
        Method layout = method("BottomBarLayout","resolve",int.class,int.class,int.class,boolean.class);
        Method guide = method("BottomBarLayout","provisionalGuidanceButton",boolean.class);
        Method preserve = method("CustomSplitBarPolicy","preserve",int.class,boolean.class,
                boolean.class,boolean.class,int.class);
        Method start = method("BottomBarLayout","mediaStart",int.class);
        Object result = layout.invoke(null,1920,720,240,false);
        if (!field(field(result,"row"),"right").equals(1920)
                || !field(field(result,"artwork"),"left").equals(1444)
                || !start.invoke(null,1920).equals(1444)
                || !field(guide.invoke(null,false),"right").equals(1920))
            throw new AssertionError("full bar");
        if (!preserve.invoke(null,1,true,true,true,1920).equals(true)
                || !preserve.invoke(null,1,true,true,true,1444).equals(false)
                || !preserve.invoke(null,1,true,true,true,1280).equals(false)
                || !preserve.invoke(null,1,false,true,true,1920).equals(false))
            throw new AssertionError("preserve");
        if (!field(field(layout.invoke(null,1280,720,240,true),"row"),"right").equals(1280))
            throw new AssertionError("stock fallback");
        System.out.println("K8_BAR_OK");
    }
}
