package kr.blackr.split;

import android.content.ComponentName;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * K8: one-time defaults and migration. The built-in media and heat/vent pages are listed in the
 * widget order like any widget ("builtin/media", "builtin/climate", as in new-gen-theme split),
 * so the user can place them anywhere. Old on/off switches are carried over once.
 */
final class BuiltinDefaults {
    static final String MEDIA="builtin/media", CLIMATE="builtin/climate";
    static final String CLOCK=new ComponentName("kr.blackr.customsplit","kr.blackr.split.clock.ClockWidgetService").flattenToString()+"#clock";
    private static final String MARKER="builtin-clock-default-v1", MARKER2="k8-builtin-pages-v1", MARKER3="k8-hide-climate-v1";
    private BuiltinDefaults(){}
    static boolean isBuiltin(String key){return MEDIA.equals(key)||CLIMATE.equals(key);}
    static synchronized void ensure(SharedPreferences prefs){
        if(prefs.getBoolean(MARKER,false)&&prefs.getBoolean(MARKER2,false)&&prefs.getBoolean(MARKER3,false))return;
        String saved=prefs.getString("order","");
        List<String> order=new ArrayList<String>();
        for(String key:saved.split(","))if(!key.isEmpty()&&!CLIMATE.equals(key)&&!order.contains(key))order.add(key);
        Set<String> enabled=new HashSet<String>(prefs.getStringSet("enabled",new HashSet<String>()));
        enabled.remove(CLIMATE);
        SharedPreferences.Editor edit=prefs.edit();
        if(!prefs.getBoolean(MARKER,false)){
            if(!order.contains(CLOCK)){order.add(CLOCK);enabled.add(CLOCK);}
            edit.putBoolean(MARKER,true);
        }
        if(!prefs.getBoolean(MARKER2,false)){
            // Old builds always showed media after the widgets.
            if(!order.contains(MEDIA)){order.add(MEDIA);if(MediaOptions.page(prefs))enabled.add(MEDIA);}
            // The module being installed means the panel is wanted; a saved choice is kept.
            if(!prefs.contains("panel-active"))edit.putBoolean("panel-active",true);
            edit.putBoolean(MARKER2,true);
        }
        edit.putBoolean(MARKER3,true);
        StringBuilder joined=new StringBuilder();
        for(String key:order){if(joined.length()>0)joined.append(',');joined.append(key);}
        edit.putString("order",joined.toString()).putStringSet("enabled",enabled)
            .putBoolean(MediaOptions.PAGE,enabled.contains(MEDIA))
            .putBoolean("climate-page",false)
            .putString("climate-display","stock");
        edit.commit();
    }
    static List<String> split(String saved){return saved==null||saved.isEmpty()?new ArrayList<String>():new ArrayList<String>(Arrays.asList(saved.split(",")));}
}
