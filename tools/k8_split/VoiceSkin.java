package kr.blackr.split.hook;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import hmgapi.hook.Bridge;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import java.lang.reflect.Method;

/**
 * Stock voice recognition (com.mobis.voicehandler) restyled as the simulator's
 * voice preview: a dot wave at the top centre and one line of text under it.
 *
 * Only the listening screens change: the main screen with the stock example
 * phrase (menu_button_main0) and the live dictation screen. Both sit in the
 * narrow 640 px right panel and hold nothing but text. Any screen with a list,
 * button or input (results, confirmations) is left exactly as stock. The stock
 * views stay in place and keep working; they are only made invisible while the
 * skin is drawn, and every failure path makes them visible again.
 */
// K8: ported from neev-c5g/new-gen-theme-for-5w 1.3.22 (split/hook VoiceSkin.java) with the author's permission.
// Changes: no answer card (the K8 panel has none), no split/navi reports, bar top 626 (K8 home bar 94px),
// constants inlined (CORNER 10, STOCK_SCENE, ink) so only VoiceSkin and VoiceSceneGate are needed.
final class VoiceSkin {
    private static final int CORNER=10;
    private static final String STOCK_SCENE="kr.blackr.split.action.VOICE_STOCK_SCENE";
    private static int ink(int background){
        int r=(background>>16)&255,g=(background>>8)&255,b=background&255;
        return r*299+g*587+b*114>145000?0xff121619:0xffffffff;
    }
    static final String PACKAGE="com.mobis.voicehandler";
    /** One text size and font (Mobis-Regular) for ccNC and Pleos; 35px chosen by the user 2026-12-16. */
    static final int VOICE_TEXT_PX=32;
    static final String ACTIVITY="com.mobis.voicehandler.VoiceHandlerActivity";
    private static final Uri CONFIG=Uri.parse("content://kr.blackr.customsplit.config");
    // ccNC theme colours, the same as the notification banners: light (white mode) / dark (black mode).
    // Stock photos (the user, 2026-12-15): example phrase on off-white, live dictation on light sky blue.
    private static final int HEARD_LIGHT=0xf7c6e4f0,HEARD_DARK=0xf2dcf0f9;
    private static final int BG_LIGHT=0xf7d9e3e4,BG_DARK=0xebf4f7f8,TEXT_LIGHT=0xff24343a,TEXT_DARK=0xff33393d;
    private static final int ACCENT_LIGHT=0xff08799c,ACCENT_DARK=0xff08799c,DOT_LIGHT=0xff24343a,DOT_DARK=0xffffffff;
    private int highlight=ACCENT_DARK;
    private Boolean appliedLight;
    private android.graphics.drawable.GradientDrawable bubble;
    private WaveView wave;
    private static volatile boolean enabledSetting=true;
    /** ccNC (bubble under four dots, dimmed screen) or Pleos (teal pill at the top centre, no dim). */
    private static volatile boolean pleosSetting=false;
    /** Colour-only looks for the ccNC bubble (5W, custom, linked to the bar; the user 2026-12-18); 0 = its own colours. */
    private static volatile int tintLight,tintDark;
    private int appliedTint;
    /** "black" | "white" | "auto"; auto follows the car's day/night setting. */
    private static volatile String modeSetting="auto";
    private Boolean appliedPleos;
    private static boolean installed,answerLogged;

    private final ModContext mod;
    private final Activity activity;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private FrameLayout overlay;
    private TextView line;
    private View hidden;
    private boolean running;
    private String lastSeen;
    private String lastShown;

    private static java.util.WeakHashMap<Activity,VoiceSkin> SKINS;
    private static boolean sceneSupportHooked;
    private static ModContext MOD;
    /**
     * the user 2026-12-16 23:15: the stock voice app names every screen (fragment tag Scene_…). Only the listening
     * screens (Scene_MAINMENU, Scene_PARTIAL_RESULT) get the custom look; the first other scene (route list
     * Scene_NAVI_WAY_SELECT, "이 장소로 안내할까요?", …) hands the rest of that voice session to the stock app.
     */
    private final VoiceSceneGate scenes=new VoiceSceneGate();
    private static void hookScenes(Class<?> fragment){
        try{
            Bridge.hookMethod(fragment.getDeclaredMethod("onStart"),new MethodHook(){
                @Override protected void afterHookedMethod(Param p){
                    try{
                        Object f=p.thisObject;
                        Object tag=f.getClass().getMethod("getTag").invoke(f);
                        if(!(tag instanceof String))return;
                        Object a=f.getClass().getMethod("getActivity").invoke(f);
                        java.util.WeakHashMap<Activity,VoiceSkin> map=SKINS;
                        VoiceSkin skin=a instanceof Activity && map!=null?map.get(a):null;
                        // The first scene can start before the activity's onResume made its skin (car 23:41:47,
                        // Scene_LOCAL_VR_NAVI_FIND_SERVER): make the skin here so the scene still counts.
                        if(skin==null && a instanceof Activity && map!=null && ACTIVITY.equals(a.getClass().getName())){skin=new VoiceSkin(MOD,(Activity)a);map.put((Activity)a,skin);}
                        // Every stock screen tells the map process, also with the custom look switched off: the ccNC bar
                        // leaves the stock voice screens alone (the user 2026-12-16 "하단바도 안 떠도 된다").
                        if(a instanceof Activity && ACTIVITY.equals(a.getClass().getName()) && ((String)tag).startsWith("Scene_") && !VoiceSceneGate.listening((String)tag)
                                && !(VoiceSceneGate.notice((String)tag) && skin!=null && !skin.scenes.stock() && skin.allowed())
                                && !(VoiceSceneGate.answer((String)tag) && answerOpenSetting && skin!=null && !skin.scenes.stock() && skin.allowed())){
                            try{((Activity)a).sendBroadcast(new android.content.Intent(STOCK_SCENE));}catch(RuntimeException ignored){}
                        }
                        if(skin==null)return;
                        if(VoiceSceneGate.notice((String)tag) && skin.noticeSince==0)skin.noticeSince=SystemClock.uptimeMillis();
                        if(VoiceSceneGate.answer((String)tag) && skin.answerSince==0)skin.answerSince=SystemClock.uptimeMillis();
                        if(skin.scenes.scene((String)tag,answerOpenSetting && skin.allowed()))android.util.Log.i("CustomSplitVoice","stock scene "+tag+": custom skin off for this session");
                        else if(skin.scenes.answer())android.util.Log.i("CustomSplitVoice","answer scene "+tag+": custom look kept, the split shows the card");
                        if(skin.scenes.stock()){skin.stockTaken=true;skin.restore();}
                    }catch(Exception | LinkageError ignored){}
                }
            });
        }catch(Exception | LinkageError ignored){}
    }
    private long noticeSince,answerSince;
    /** The split shows the answer card ("voice-answer-open"); off leaves the answer to the stock screen. */
    private static volatile boolean answerOpenSetting=false;
    static final long ANSWER_READ_MS=1500,ANSWER_SHOWN_MS=8000;
    private static boolean guidanceHooked;
    private static volatile String guidanceText;private static volatile long guidanceAt;
    /** The sentence the voice app is about to show and speak on its closing notice screen (car log: VUI_ScreenUpdate_Set). */
    private static void installGuidance(ClassLoader loader){
        try{
            Class<?> c=Class.forName("com.mobis.voicehandler.manager.ar",false,loader);
            int n=0;
            for(java.lang.reflect.Method m:c.getDeclaredMethods()){
                if(!"VUI_ScreenUpdate_Set".equals(m.getName()))continue;
                Bridge.hookMethod(m,new MethodHook(){
                    @Override protected void beforeHookedMethod(Param p){
                        try{
                            if(p.args==null || p.args.length<3 || !(p.args[2] instanceof String))return;
                            if(!String.valueOf(p.args[0]).contains("NO_RECOG_EXIT"))return;
                            String t=((String)p.args[2]).trim();
                            if(t.length()==0)return;
                            guidanceText=t;guidanceAt=SystemClock.uptimeMillis();
                        }catch(RuntimeException | LinkageError ignored){}
                    }
                });
                n++;
            }
            android.util.Log.i("CustomSplitVoice","voice notice text hook: "+n);
        }catch(Exception | LinkageError failure){android.util.Log.w("CustomSplitVoice","voice notice text unavailable: "+failure);}
    }
    private VoiceSkin(ModContext mod,Activity activity){this.mod=mod;this.activity=activity;}

    /** Never throws. Hooks Activity resume/pause in the voice process only. */
    static void install(final ModContext mod,LoadedApp app){
        if(mod==null || (app!=null && !PACKAGE.equals(app.packageName)))return;
        if(installed){
            // Hooked in the zygote already; the answer log needs the voice app's own class loader.
            if(app!=null && !sceneSupportHooked && app.context!=null){sceneSupportHooked=true;
                try{hookScenes(Class.forName("android.support.v4.app.Fragment",false,app.context.getClassLoader()));}catch(Exception | LinkageError ignored){}}
            // 1.1.5 car 11:34:55 "notice scene without text": this was only done on the first (zygote) install.
            if(app!=null && app.context!=null && !guidanceHooked){guidanceHooked=true;installGuidance(app.context.getClassLoader());}
            return;
        }
        try{
            Method resume=Activity.class.getDeclaredMethod("onResume");
            Method pause=Activity.class.getDeclaredMethod("onPause");
            Method stopped=Activity.class.getDeclaredMethod("onStop");
            final java.util.WeakHashMap<Activity,VoiceSkin> skins=new java.util.WeakHashMap<Activity,VoiceSkin>();
            SKINS=skins;MOD=mod;
            hookScenes(Class.forName("android.app.Fragment"));
            Bridge.hookMethod(resume,new MethodHook(){
                @Override protected void afterHookedMethod(Param p){
                    try{
                        if(!(p.thisObject instanceof Activity))return;
                        Activity a=(Activity)p.thisObject;
                        if(!ACTIVITY.equals(a.getClass().getName()))return;
                        refreshSetting(a);
                        watchSetting(a);
                        VoiceSkin skin=skins.get(a);
                        if(skin==null){skin=new VoiceSkin(mod,a);skins.put(a,skin);}
                        skin.start();
                    }catch(RuntimeException | LinkageError ignored){}
                }
            });
            Bridge.hookMethod(pause,new MethodHook(){
                @Override protected void beforeHookedMethod(Param p){
                    try{
                        VoiceSkin skin=p.thisObject instanceof Activity?skins.get(p.thisObject):null;
                        if(skin!=null){
                            skin.stop();
                            // K8 1.0.62: 후방카메라 진입 시 onStop() 을 기다리지 않고 층 34 음성 오버레이를 즉시 내린다.
                            Activity a=(Activity)p.thisObject;
                            if(K8PopupGuard.rearView(a.getClassLoader())){
                                skin.restore();skin.stockTaken=false;skin.scenes.reset();
                            }
                        }
                    }catch(RuntimeException | LinkageError ignored){}
                }
            });
            // The stock views come back only once the window is off screen, so closing
            // voice recognition never flashes the stock window (the user, 2026-12-15).
            Bridge.hookMethod(stopped,new MethodHook(){
                @Override protected void afterHookedMethod(Param p){
                    try{
                        VoiceSkin skin=p.thisObject instanceof Activity?skins.get(p.thisObject):null;
                        if(skin!=null){skin.restore();skin.stockTaken=false;skin.scenes.reset();}
                    }catch(RuntimeException | LinkageError ignored){}
                }
            });
            installMicLevel();
            installed=true;
            android.util.Log.i("CustomSplitVoice","voice skin hooks ready ("+(app==null?"zygote":app.packageName)+")");
            if(app!=null && app.context!=null && !guidanceHooked){guidanceHooked=true;installGuidance(app.context.getClassLoader());}
        }catch(Exception | LinkageError failure){
            try{mod.log("voice skin unavailable: "+failure);}catch(RuntimeException | LinkageError ignored){}
        }
    }

    private static boolean watching;
    /** Microphone level 0..1 from the stock recorder, if it records through AudioRecord (the user 2026-12-16: bars follow the voice only). */
    static volatile float micLevel;static volatile long micAt;private static boolean micLogged;
    private static void installMicLevel(){
        try{
            MethodHook level=new MethodHook(){@Override protected void afterHookedMethod(Param p){
                try{
                    Object r=p.getResult();if(!(r instanceof Integer))return;int n=(Integer)r;if(n<=0 || p.args==null || p.args.length<1)return;
                    double sum=0;int count=0;
                    if(p.args[0] instanceof short[]){short[] b=(short[])p.args[0];int off=p.args.length>1&&p.args[1] instanceof Integer?(Integer)p.args[1]:0;
                        for(int i=off;i<off+n && i<b.length;i+=4){sum+=(double)b[i]*b[i];count++;}}
                    else if(p.args[0] instanceof byte[]){byte[] b=(byte[])p.args[0];int off=p.args.length>1&&p.args[1] instanceof Integer?(Integer)p.args[1]:0;
                        for(int i=off;i+1<off+n && i+1<b.length;i+=8){short v=(short)((b[i]&0xff)|(b[i+1]<<8));sum+=(double)v*v;count++;}}
                    else return;
                    if(count==0)return;
                    double rms=Math.sqrt(sum/count);
                    // Speech sits around 500-6000; below ~350 is cabin noise.
                    float v=(float)Math.max(0,Math.min(1,(Math.log10(Math.max(1,rms))-2.55)/1.25));
                    micLevel=v;micAt=SystemClock.uptimeMillis();
                    if(!micLogged){micLogged=true;android.util.Log.i("CustomSplitVoice","mic level source: AudioRecord");}
                }catch(RuntimeException ignored){}
            }};
            Class<?> rec=android.media.AudioRecord.class;
            Bridge.hookMethod(rec.getDeclaredMethod("read",short[].class,int.class,int.class),level);
            Bridge.hookMethod(rec.getDeclaredMethod("read",byte[].class,int.class,int.class),level);
        }catch(Exception | LinkageError ignored){}
    }
    /** Re-reads the setting when the theme settings app changes it; the open window follows within 120ms. */
    private static void watchSetting(final Activity activity){
        if(watching)return;
        final Context app=activity.getApplicationContext();
        try{
            app.getContentResolver().registerContentObserver(CONFIG,false,new android.database.ContentObserver(null){
                @Override public void onChange(boolean self){refreshSetting(app);}
            });
            watching=true;
        }catch(RuntimeException ignored){}
    }
    private static final java.util.concurrent.ExecutorService SETTINGS_EXEC =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static volatile Typeface cachedVehicleFont;
    private static volatile boolean vehicleFontLoaded;
    /** 1.0.73: 설정을 읽는 배경 스레드가 먼저 불러 둔다(팝업이 뜨는 프레임에서 글꼴 파일을 읽지 않게). */
    private static synchronized Typeface vehicleFont(){
        if(!vehicleFontLoaded){
            vehicleFontLoaded=true;
            try{cachedVehicleFont=Typeface.createFromFile("/system/fonts/Mobis-Regular.ttf");}
            catch(RuntimeException unavailable){cachedVehicleFont=Typeface.create("devicedefault",Typeface.NORMAL);}
        }
        return cachedVehicleFont;
    }
    private static android.graphics.drawable.Drawable createTopShadeDrawable(Context c){
        return new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xb3000000,0x73000000,0x33000000,0x00000000});
    }
    private int idRoot,idPanel,idArea,idMainBtn,idRightBtn;
    private boolean idsResolved;
    private long startedAt;
    private boolean steadyState;
    private final android.view.animation.DecelerateInterpolator dropDecel=new android.view.animation.DecelerateInterpolator(1.6f);
    private android.graphics.drawable.GradientDrawable glowDrawable;
    private final TreeScan scan=new TreeScan();
    private static final class TreeScan{
        boolean hasList,hasDistance,hasGuide,areaHasControl,hasMainBtn;
        TextView example,firstText;
        void reset(){hasList=hasDistance=hasGuide=areaHasControl=hasMainBtn=false;example=firstText=null;}
    }
    private void ensureIds(){
        if(idsResolved)return;
        idsResolved=true;
        android.content.res.Resources r=activity.getResources();
        idRoot=r.getIdentifier("amoeba_full_frame_layout","id",PACKAGE);
        idPanel=r.getIdentifier("vr_root_layout","id",PACKAGE);
        idArea=r.getIdentifier("amoeba_ptt_area","id",PACKAGE);
        idMainBtn=r.getIdentifier("menu_button_main0","id",PACKAGE);
        idRightBtn=r.getIdentifier("layout_right_btn","id",PACKAGE);
    }
    /** Reads the setting off the main thread; the cached value applies meanwhile. */
    private static void refreshSetting(final Context context){
        SETTINGS_EXEC.execute(new Runnable(){public void run(){
            vehicleFont();
            try{
                Bundle out=context.getContentResolver().call(CONFIG,"voice_skin",null,null);
                if(out!=null){enabledSetting=out.getBoolean("enabled",true);pleosSetting="pleos".equals(out.getString("style"));modeSetting=out.getString("mode");answerOpenSetting=false;
                    tintLight=out.getInt("voice_tint_light",0);tintDark=out.getInt("voice_tint_dark",0);}
            }catch(RuntimeException ignored){}
        }});
    }

    private boolean modOn(){try{return mod.enabled();}catch(RuntimeException | LinkageError e){return false;}}
    private boolean allowed(){
        try{return enabledSetting && mod.enabled();}catch(RuntimeException | LinkageError e){return false;}
    }

    private void start(){
        if(running)return;
        running=true;
        startedAt=SystemClock.uptimeMillis();
        steadyState=false;
        ui.post(tick);
    }

    /** Paused: stop following the stock screen but keep the skin until onStop. */
    private void stop(){
        running=false;
        ui.removeCallbacks(tick);
    }

    private final Runnable tick=new Runnable(){public void run(){
        if(!running)return;
        try{
            update();
            if(wave!=null && overlay!=null && overlay.getVisibility()==View.VISIBLE && SystemClock.uptimeMillis()-micAt<400)
                wave.wakeIfIdle();
        }
        catch(RuntimeException | LinkageError failure){restore();running=false;return;}
        long nextMs=(steadyState && SystemClock.uptimeMillis()-startedAt>600L)?180L:120L;
        ui.postDelayed(this,nextMs);
    }};

    private void update(){
        View decor=activity.getWindow()==null?null:activity.getWindow().getDecorView();
        // Kakao i answers (weather, …) go to the split's "음성 답변" page whether or not the skin is on.
        if(!(decor instanceof ViewGroup) || !allowed()){
            if(!"off".equals(lastSeen)){lastSeen="off";android.util.Log.i("CustomSplitVoice","skin off: decor="+(decor instanceof ViewGroup)+" enabled="+enabledSetting);}
            steadyState=false;
            restore();return;
        }
        ensureIds();
        View root=idRoot==0?null:decor.findViewById(idRoot);
        View panel=idPanel==0?null:decor.findViewById(idPanel);
        View area=idArea==0?null:decor.findViewById(idArea);
        // "이 장소로 안내할까요?" (no list, only the place and its distance) is a stock screen: before, the pill
        // took its first text and showed "77.0 km" (the user 2026-12-16 22:50). Checked before the listening test.
        // the user 2026-12-16: once the stock result list ("몇 번째 장소로 안내할까요?") has come up, the rest of
        // that voice session stays stock (list, place card, back, guidance). Cleared when the window goes away.
        if(stockTaken||scenes.stock()){steadyState=false;if(hidden!=null||attached)restore();return;}
        scan.reset();
        boolean areaShown=root!=null && area instanceof ViewGroup && shownUnder(area,root);
        scanDecor(decor,root==null?decor:root,area,areaShown,false,false);
        if(scan.hasList||scan.hasDistance){
            stockTaken=true;steadyState=false;if(hidden!=null||attached)restore();
            android.util.Log.i("CustomSplitVoice","skin off for this session: stock list");return;}
        if(scan.hasGuide){steadyState=false;if(hidden!=null||attached)restore();if(!"guide".equals(lastSeen)){lastSeen="guide";android.util.Log.i("CustomSplitVoice","skin off: stock place screen");}return;}
        Listening state=listeningFromScan(root,panel,area,areaShown);
        if(scenes.notice()){
            long now=SystemClock.uptimeMillis();
            String said=guidanceAt>=noticeSince-1500?guidanceText:null;
            if(root==null || (said==null && now-noticeSince>900)){
                // No sentence to show: the stock screen takes over, as before.
                scenes.giveToStock();stockTaken=true;restore();
                try{activity.sendBroadcast(new android.content.Intent(STOCK_SCENE));}catch(RuntimeException ignored){}
                android.util.Log.i("CustomSplitVoice","notice scene without text: stock screen");return;
            }
            if(said==null)return;
            state=new Listening(said,pleosSetting);
        }
        if(scenes.answer()){
            // Nothing could be read off the stock card in time: the stock screen shows the answer after all.
            // 1.5 s when the stock answer screen never came up; 8 s once it is up (its picture can take 4-5 s, car 15:15:16).
            if(root==null || SystemClock.uptimeMillis()-answerSince>ANSWER_READ_MS){
                scenes.giveToStock();stockTaken=true;restore();
                try{activity.sendBroadcast(new android.content.Intent(STOCK_SCENE));}catch(RuntimeException ignored){}
                android.util.Log.i("CustomSplitVoice","answer scene without a readable card: stock screen");return;
            }
            // Keep the pill with what was asked while the answer is spoken; the card itself is in the split.
            state=new Listening(spokenText==null?"":spokenText,true);
        }
        boolean isStock=(panel!=null && panel.getWidth()>700) || (area!=null && area.getVisibility()==View.VISIBLE && scan.areaHasControl);
        // Car report 2026-12-16 19:0x: sometimes no animation at all. Log each change of what the skin sees.
        String seen=(state==null?"none":(state.heard?"H:":"E:")+state.text.length())+" root="+(root!=null)+" panel="+(panel!=null)+" area="+(area!=null)
                +" hidden="+(hidden!=null)+" stock="+isStock;
        if(!seen.equals(lastSeen)){lastSeen=seen;android.util.Log.i("CustomSplitVoice","skin "+seen);}
        if(state==null){
            // Between screens (and while closing) keep the skin; give the screen back
            // only for a real stock screen: results list, buttons, or the wide panel.
            steadyState=false;
            if(hidden==null || isStock)restore();
            else if(Boolean.TRUE.equals(appliedPleos) && spokenText!=null)showDone();
            return;
        }
        if(overlay==null)build((ViewGroup)decor);
        if(hidden!=root){restore();hidden=root;}
        // INVISIBLE again (1.1.1 alpha kept the stock GL panel on screen under the pill once voice is over the map).
        if(root.getVisibility()!=View.INVISIBLE)root.setVisibility(View.INVISIBLE);
        if(overlay.getVisibility()!=View.VISIBLE)wave.intro();
        // Immersive flags are cleared incrementally inside scanDecor (no extra full-tree traversal).
        report(true);
        if(overlay.getVisibility()!=View.VISIBLE)overlay.setVisibility(View.VISIBLE);
        attachOverlay();
        boolean light=(activity.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                ==android.content.res.Configuration.UI_MODE_NIGHT_NO;
        if("white".equals(modeSetting))light=true;else if("black".equals(modeSetting))light=false;
        boolean pleos=pleosSetting;
        int tint=pleos?0:(light?tintLight:tintDark);
        if(appliedLight==null || appliedLight!=light || appliedPleos==null || appliedPleos!=pleos || appliedTint!=tint){
            appliedLight=light;appliedPleos=pleos;appliedTint=tint;lastShown=null;
            applyStyle(pleos);
            highlight=light?ACCENT_LIGHT:ACCENT_DARK;
            line.setTextColor(pleos?0xffffffff:light?TEXT_LIGHT:TEXT_DARK);
            wave.setColor(DOT_DARK); // the user 2026-12-17: white dots in both modes, the top is darkened anyway
            if(pleos)highlight=0xffffffff;
            if(tint!=0){int ink=ink(tint);line.setTextColor(ink);highlight=ink;}
        }
        String key=(state.heard?"H":"E")+state.text;
        if(!key.equals(lastShown)){
            lastShown=key;
            steadyState=false;
            if(pleos){
                // Pleos (the user's photos): listening = a small violet glow at the top centre, no pill;
                // speaking = blue light spreading along the top and a blue-to-violet pill with the words.
                boolean speaking=state.heard && !TextUtils.isEmpty(state.text);
                line.setVisibility(speaking?View.VISIBLE:View.INVISIBLE);
                line.setBackground(pill);
                if(speaking){line.setText(state.text);spokenText=state.text.toString();pulse();}
                // Only the top-centre light, never the whole top edge (the user 2026-12-16).
                glow.setVisibility(View.GONE);
                bloom.setColors(speaking?BLOOM_SPEAK:BLOOM_LISTEN);
                bloom.setGradientRadius(speaking?BLOOM_RADIUS:BLOOM_RADIUS*.82f);
                glowBloom.setBackground(bloom);
            }else{
                boolean wasHeard=lastHeard;lastHeard=state.heard;
                line.setVisibility(TextUtils.isEmpty(state.text)?View.INVISIBLE:View.VISIBLE);
                bubble.setColor(appliedTint!=0?appliedTint:state.heard?(appliedLight?HEARD_LIGHT:HEARD_DARK):(appliedLight?BG_LIGHT:BG_DARK));
                if(line.getBackground()!=bubble)line.setBackground(bubble);
                line.setText(state.heard?state.text:styled(state.text));
                if(state.heard)wave.speak();else wave.quiet();
                // A new example phrase, or the first words heard, drop in from above (GPU layer when hw-accel).
                if(!state.heard || !wasHeard){
                    line.animate().cancel();line.setTranslationX(0);
                    final boolean hw=overlay!=null && overlay.isHardwareAccelerated();
                    if(hw && line.getLayerType()!=View.LAYER_TYPE_HARDWARE)line.setLayerType(View.LAYER_TYPE_HARDWARE,null);
                    line.setTranslationY(-26);line.setAlpha(0f);
                    // 1.0.73: 창이 막 붙은 때는 첫 그리기가 길다 → 그 뒤 화면 주기에서 시작해야 중간부터 튀지 않는다.
                    line.removeCallbacks(drop);
                    line.postOnAnimationDelayed(drop,20);
                }
            }
        }else{
            steadyState=true;
        }
    }

    private final Runnable drop=new Runnable(){public void run(){
        if(line==null)return;
        line.animate().translationY(0).alpha(1f).setDuration(200).setInterpolator(dropDecel)
                .withEndAction(new Runnable(){public void run(){
                    if(line!=null && line.getLayerType()!=View.LAYER_TYPE_NONE)line.setLayerType(View.LAYER_TYPE_NONE,null);
                }}).start();
    }};

    private void restore(){
        if(line!=null){
            line.removeCallbacks(drop);
            line.animate().cancel();
            if(line.getLayerType()!=View.LAYER_TYPE_NONE)line.setLayerType(View.LAYER_TYPE_NONE,null);
        }
        if(wave!=null)wave.stopAnim();
        if(hidden!=null){try{hidden.setAlpha(1f);if(hidden.getVisibility()!=View.VISIBLE)hidden.setVisibility(View.VISIBLE);}catch(RuntimeException ignored){}hidden=null;}
        if(!savedUi.isEmpty()){
            for(java.util.Map.Entry<View,Integer> e:savedUi.entrySet()){try{e.getKey().setSystemUiVisibility(e.getValue());}catch(RuntimeException ignored){}}
            savedUi.clear();
        }
        report(false);
        if(overlay!=null)overlay.setVisibility(View.GONE);
        detachOverlay();
        spokenText=null;lastHeard=false;
        if(glow!=null && glowDrawable!=null && glow.getBackground()!=glowDrawable)glow.setBackground(glowDrawable);
        lastShown=null;steadyState=false;
    }

    static final class Listening{final CharSequence text;final boolean heard;Listening(CharSequence t,boolean h){text=t;heard=h;}}

    /** Single-pass View-tree scan: detects result lists, distances, guide prompts, controls, texts, and clears immersive flags. */
    private void scanDecor(View view,View listRoot,View area,boolean areaShown,boolean inListRoot,boolean inArea){
        int vis=view.getVisibility();
        if(vis==View.GONE)return;
        int uiFlags=view.getSystemUiVisibility();
        if((uiFlags&IMMERSIVE)!=0){
            if(!savedUi.containsKey(view))savedUi.put(view,uiFlags);
            view.setSystemUiVisibility(uiFlags&~IMMERSIVE);
        }
        boolean nowInListRoot=inListRoot || view==listRoot;
        boolean nowInArea=inArea || view==area;
        boolean visible=vis==View.VISIBLE;
        if(nowInListRoot && (view==listRoot || visible) && view instanceof AbsListView
                && ((AbsListView)view).getChildCount()>0 && view.getWidth()>0){
            scan.hasList=true;
        }
        if(nowInArea && visible){
            if(view instanceof AbsListView || view instanceof Button || view instanceof EditText)scan.areaHasControl=true;
            if(idMainBtn!=0 && view.getId()==idMainBtn)scan.hasMainBtn=true;
        }
        if(view instanceof TextView){
            CharSequence t=((TextView)view).getText();
            if(t!=null && t.length()>0){
                if(!scan.hasDistance && isDistanceText(t))scan.hasDistance=true;
                if(!scan.hasGuide && t.length()>=5 && containsChars(t,"안내할까요"))scan.hasGuide=true;
                if(areaShown && nowInArea && visible){
                    if(idMainBtn!=0 && view.getId()==idMainBtn)scan.example=(TextView)view;
                    if(scan.firstText==null)scan.firstText=(TextView)view;
                }
            }
            return;
        }
        if(view instanceof ViewGroup){
            ViewGroup g=(ViewGroup)view;
            for(int i=0,n=g.getChildCount();i<n;i++)
                scanDecor(g.getChildAt(i),listRoot,area,areaShown,nowInListRoot,nowInArea);
        }
    }

    /** Zero-allocation fast replacement for DISTANCE regex: "^\\s*[0-9]+([.,][0-9]+)?\\s*(km|m|KM|M|㎞)\\s*$". */
    static boolean isDistanceText(CharSequence t){
        if(t==null)return false;
        int len=t.length(),s=0,e=len;
        while(s<e && t.charAt(s)<=' ')s++;
        while(e>s && t.charAt(e-1)<=' ')e--;
        if(e-s<2 || e-s>32)return false;
        char c0=t.charAt(s);
        if(c0<'0' || c0>'9')return false;
        int unitStart=e-1;
        char last=t.charAt(unitStart);
        if(last=='㎞'){
            // single char unit
        }else if(last=='m' || last=='M'){
            if(unitStart>s){
                char prev=t.charAt(unitStart-1);
                if((last=='m' && prev=='k') || (last=='M' && prev=='K'))unitStart--;
            }
        }else return false;
        int numEnd=unitStart;
        while(numEnd>s && t.charAt(numEnd-1)<=' ')numEnd--;
        if(numEnd<=s)return false;
        boolean seenDot=false,seenDigitAfterDot=false;
        for(int i=s;i<numEnd;i++){
            char ch=t.charAt(i);
            if(ch>='0' && ch<='9'){if(seenDot)seenDigitAfterDot=true;}
            else if((ch=='.' || ch==',') && !seenDot && i>s){seenDot=true;}
            else return false;
        }
        return !seenDot || seenDigitAfterDot;
    }

    private static boolean containsChars(CharSequence cs,String needle){
        int nLen=needle.length(),cLen=cs.length();
        if(nLen==0)return true;
        if(cLen<nLen)return false;
        char first=needle.charAt(0);
        for(int i=0,max=cLen-nLen;i<=max;i++){
            if(cs.charAt(i)!=first)continue;
            boolean ok=true;
            for(int j=1;j<nLen;j++){if(cs.charAt(i+j)!=needle.charAt(j)){ok=false;break;}}
            if(ok)return true;
        }
        return false;
    }

    /** Null unless this is a text-only listening screen in the narrow right panel. */
    private Listening listeningFromScan(View root,View panel,View area,boolean areaShown){
        if(root==null || panel==null || !areaShown)return null;
        if(panel.getWidth()<=0 || panel.getWidth()>700)return null;
        if(scan.areaHasControl || scan.hasList)return null;
        if(scan.hasMainBtn)return new Listening(scan.example==null?"":scan.example.getText(),false);
        return new Listening(scan.firstText==null?"":scan.firstText.getText(),true);
    }

    private static boolean stockScreen(View panel,View area){
        if(panel!=null && panel.getWidth()>700)return true;
        return area!=null && area.getVisibility()==View.VISIBLE && hasControl(area);
    }

    /** A list with rows somewhere under root (the root itself may be hidden by the skin). */
    private static boolean resultList(View view,View root){
        if(view!=root && view.getVisibility()!=View.VISIBLE)return false;
        if(view instanceof AbsListView && ((AbsListView)view).getChildCount()>0 && view.getWidth()>0)return true;
        if(view instanceof ViewGroup){
            ViewGroup g=(ViewGroup)view;
            for(int i=0;i<g.getChildCount();i++)if(resultList(g.getChildAt(i),root))return true;
        }
        return false;
    }

    /**
     * A place card ("77.0km", "350m") means a stock place screen, never the listening one: the guidance
     * question showed its distance in the pill and stayed see-through (the user 2026-12-16 23:0x).
     */
    static final java.util.regex.Pattern DISTANCE=java.util.regex.Pattern.compile("^\\s*[0-9]+([.,][0-9]+)?\\s*(km|m|KM|M|㎞)\\s*$");
    private static boolean hasDistance(View view){
        if(view.getVisibility()==View.GONE)return false;
        if(view instanceof TextView){CharSequence t=((TextView)view).getText();return t!=null&&DISTANCE.matcher(t).matches();}
        if(view instanceof ViewGroup){ViewGroup g=(ViewGroup)view;for(int i=0;i<g.getChildCount();i++)if(hasDistance(g.getChildAt(i)))return true;}
        return false;
    }
    private static boolean hasText(View view,String part){
        // GONE only: the skin itself leaves the stock root INVISIBLE.
        if(view.getVisibility()==View.GONE)return false;
        if(view instanceof TextView){CharSequence t=((TextView)view).getText();return t!=null&&t.toString().contains(part);}
        if(view instanceof ViewGroup){ViewGroup g=(ViewGroup)view;for(int i=0;i<g.getChildCount();i++)if(hasText(g.getChildAt(i),part))return true;}
        return false;
    }

    private static boolean hasControl(View view){
        if(view.getVisibility()!=View.VISIBLE)return false;
        if(view instanceof AbsListView || view instanceof Button || view instanceof EditText)return true;
        if(view instanceof ViewGroup){
            ViewGroup g=(ViewGroup)view;
            for(int i=0;i<g.getChildCount();i++)if(hasControl(g.getChildAt(i)))return true;
        }
        return false;
    }

    private static void collectTexts(View view,View root,java.util.List<TextView> out){
        if(view.getVisibility()!=View.VISIBLE)return;
        if(view instanceof TextView){out.add((TextView)view);return;}
        if(view instanceof ViewGroup){
            ViewGroup g=(ViewGroup)view;
            for(int i=0;i<g.getChildCount();i++)collectTexts(g.getChildAt(i),root,out);
        }
    }

    /** Visible up to (not including) the stock root, which the skin itself hides. */
    private static boolean shownUnder(View view,View root){
        View v=view;
        while(v!=null && v!=root){
            if(v.getVisibility()!=View.VISIBLE)return false;
            Object parent=v.getParent();
            v=parent instanceof View?(View)parent:null;
        }
        return v==root;
    }

    private View find(View from,String idName){
        int id=activity.getResources().getIdentifier(idName,"id",PACKAGE);
        return id==0?null:from.findViewById(id);
    }

    private String name(View view){
        try{return view.getId()==View.NO_ID?"":activity.getResources().getResourceEntryName(view.getId());}
        catch(RuntimeException e){return "";}
    }

    /** "{길 안내} 양재역 주변 충전소" or the stock coloured spans: highlighted parts in light blue. */
    CharSequence styled(CharSequence source){
        if(source==null)return "";
        SpannableStringBuilder out=new SpannableStringBuilder();
        String plain=source.toString();
        boolean braces=plain.indexOf('{')>=0;
        int base=-1;
        if(!braces && source instanceof Spanned){
            Spanned spanned=(Spanned)source;
            ForegroundColorSpan[] spans=spanned.getSpans(0,spanned.length(),ForegroundColorSpan.class);
            out.append(plain);
            for(ForegroundColorSpan span:spans){
                int s=spanned.getSpanStart(span),e=spanned.getSpanEnd(span);
                if(s>=0 && e>s && Color.alpha(span.getForegroundColor())>0 && !near(span.getForegroundColor(),Color.WHITE))
                    out.setSpan(new ForegroundColorSpan(highlight),s,e,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return out;
        }
        boolean on=false;int start=0;
        for(int i=0;i<plain.length();i++){
            char c=plain.charAt(i);
            if(c=='{'){on=true;start=out.length();continue;}
            if(c=='}'){if(on && out.length()>start)out.setSpan(new ForegroundColorSpan(highlight),start,out.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);on=false;continue;}
            out.append(c);
        }
        return out;
    }

    private static boolean near(int a,int b){
        return Math.abs(Color.red(a)-Color.red(b))<24 && Math.abs(Color.green(a)-Color.green(b))<24 && Math.abs(Color.blue(a)-Color.blue(b))<24;
    }

    private int displayWidth(){
        try{
            int w=activity.getResources().getDisplayMetrics().widthPixels;
            if(w>=640)return w;
        }catch(RuntimeException ignored){}
        return 1920;
    }
    /** Map search button (car capture: about 8-104 x 6-98), covered with a margin. */
    static final int SEARCH_X=2,SEARCH_Y=0,SEARCH_W=110,SEARCH_H=106;
    private void build(ViewGroup decor){
        Context c=activity;
        // Sized from the user's photo of the stock look on the 1920x720 screen (2026-12-15):
        // white dots at the top centre, a white rounded bubble with dark text under them.
        // Semi-transparent dark wash over the whole screen while listening, as in 1.0.8
        // (the user, 2026-12-15: "음성인식할때 배경 반투명되는거").
        overlay=new FrameLayout(c);
        overlay.setBackgroundColor(0x66050c11);
        // The map's search button dims inside this window (the user 2026-12-16: no separate shade in navi).
        View search=new View(c);
        android.graphics.drawable.GradientDrawable dim=new android.graphics.drawable.GradientDrawable();
        dim.setColor(0x99000000);dim.setCornerRadius(20);search.setBackground(dim);
        FrameLayout.LayoutParams sp=new FrameLayout.LayoutParams(SEARCH_W,SEARCH_H,Gravity.TOP|Gravity.LEFT);
        sp.leftMargin=SEARCH_X;sp.topMargin=SEARCH_Y;
        // the user 2026-12-17: the dimmed search button looked odd under the voice overlay; not added any more.
        if(false)overlay.addView(search,sp);
        wave=new WaveView(c);
        // K8 1.0.60: clear the 0..94 px top bar (date sits at y=28..61); 46 px height prevents tall level bars from clipping.
        FrameLayout.LayoutParams wp=new FrameLayout.LayoutParams(110,46,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        wp.topMargin=86;
        overlay.addView(wave,wp);
        line=new TextView(c);
        line.setGravity(Gravity.CENTER);
        line.setTextColor(0xff33393d);
        line.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,VOICE_TEXT_PX);
        bubble=new android.graphics.drawable.GradientDrawable();
        bubble.setColor(0xf7ffffff);bubble.setCornerRadius(CORNER);
        line.setBackground(bubble);
        line.setPadding(30,14,30,16);
        line.setMaxWidth(Math.min(620,Math.max(360,displayWidth()-80)));
        line.setMaxLines(2);
        line.setEllipsize(TextUtils.TruncateAt.END);
        line.setTypeface(vehicleFont());
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        lp.topMargin=140;
        overlay.addView(line,lp);
        // A tap anywhere ends voice recognition, as the hidden stock "종료" button does.
        overlay.setOnTouchListener(new View.OnTouchListener(){public boolean onTouch(View v,MotionEvent e){
            if(e.getAction()==MotionEvent.ACTION_UP)closeStock();
            return true;
        }});
        overlay.setVisibility(View.GONE);
    }

    /**
     * the user 2026-12-16: the voice screen kept ending up behind the map and the ccNC buttons ("테마랑 같은
     * 레이어에서 뜨면 안 돼?"). The look is no longer part of the stock activity window but a window of its
     * own above the theme's (TYPE_SYSTEM_ERROR over its TYPE_SYSTEM_ALERT; the voice app holds
     * SYSTEM_ALERT_WINDOW). It stops at the bottom bar, which stays as it is.
     */
    private boolean attached;
    /** The stock list came up in this voice session: no custom look until the window goes. */
    boolean stockTaken;
    private static boolean typeLogged;
    private void attachOverlay(){
        if(attached||overlay==null)return;
        try{
            android.view.WindowManager wm=(android.view.WindowManager)activity.getApplicationContext().getSystemService(Context.WINDOW_SERVICE);
            // Over the open split widget too (the user: "분할하면 그냥 위에 덮어쓰기"): the split's own OSD type (2046,
            // layer 34 on the car, above the panel at 21) when the car lets this app use it, else TYPE_SYSTEM_ERROR.
            for(int type:new int[]{2046,android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ERROR}){
                android.view.WindowManager.LayoutParams p=new android.view.WindowManager.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,BAR_TOP,type,
                        android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        |android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        |android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,android.graphics.PixelFormat.TRANSLUCENT);
                p.gravity=Gravity.TOP|Gravity.LEFT;p.x=0;p.y=0;p.setTitle("CustomSplitVoice");
                try{wm.addView(overlay,p);attached=true;if(!typeLogged){typeLogged=true;android.util.Log.i("CustomSplitVoice","voice window type="+type);}return;}
                catch(RuntimeException refused){android.util.Log.w("CustomSplitVoice","voice window type "+type+" refused: "+refused);}
            }
        }catch(RuntimeException failure){android.util.Log.w("CustomSplitVoice","voice window failed: "+failure);}
    }
    private void detachOverlay(){
        if(!attached||overlay==null)return;
        attached=false;
        try{((android.view.WindowManager)activity.getApplicationContext().getSystemService(Context.WINDOW_SERVICE)).removeViewImmediate(overlay);}
        catch(RuntimeException ignored){}
    }
    /** Top of the ccNC bottom bar (1920x720). */
    static final int BAR_TOP=626;

    private android.graphics.drawable.GradientDrawable pill;
    private View glow,glowBloom,topShade;
    private android.graphics.drawable.GradientDrawable bloom;
    /** Last words heard in Pleos style; kept until the overlay closes. */
    private String spokenText;
    private boolean lastHeard;
    private final java.util.WeakHashMap<View,Integer> savedUi=new java.util.WeakHashMap<View,Integer>();
    private static final int IMMERSIVE=View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|0x1000|0x800;
    private void clearImmersive(View v){
        int ui=v.getSystemUiVisibility();
        if((ui&IMMERSIVE)!=0){if(!savedUi.containsKey(v))savedUi.put(v,ui);v.setSystemUiVisibility(ui&~IMMERSIVE);}
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)clearImmersive(g.getChildAt(i));}
    }
    private long reportedAt;private boolean reported;
    /** Tells the split widget the pill (not the stock screen) is up, at most once a second. */
    private void report(final boolean showing){
        long now=SystemClock.uptimeMillis();
        if(true)return; // K8: no split widget listens for this
        if(showing==reported && now-reportedAt<1000)return;
        reported=showing;reportedAt=now;
        final Context app=activity.getApplicationContext();
        new Thread(new Runnable(){public void run(){
            try{Bundle b=new Bundle();b.putBoolean("showing",showing);app.getContentResolver().call(CONFIG,"voice_overlay",null,b);}
            catch(RuntimeException failure){android.util.Log.w("CustomSplitVoice","overlay report failed: "+failure);}
        }},"CustomSplitVoiceOverlay").start();
    }
    /**
     * Pleos, recognised and acting (the user's photo): the pill and the top light turn teal
     * and keep the final sentence while the stock app moves on to run the command.
     */
    private void showDone(){
        if("D".equals(lastShown))return;
        lastShown="D";
        android.graphics.drawable.GradientDrawable done=new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xff3492c2,0xff2a7ea9});
        done.setCornerRadius(999);
        line.setBackground(done);line.setText(spokenText);line.setVisibility(View.VISIBLE);
        bloom.setColors(BLOOM_DONE);bloom.setGradientRadius(BLOOM_RADIUS);glowBloom.setBackground(bloom);
        glow.setVisibility(View.GONE);
        glowBloom.animate().cancel();glowBloom.setScaleX(BLOOM_STRETCH);glowBloom.setScaleY(1f);
    }
    /** Round glow drawn in a 700x340 view and stretched 2x sideways: a wide soft ellipse that fades out inside its bounds. */
    private static final float BLOOM_RADIUS=330f,BLOOM_STRETCH=2f;
    private static final int[] BLOOM_LISTEN={0x8cb070f0,0x479a6cf0,0x149a6cf0,0x009a6cf0},
            BLOOM_SPEAK={0x9e5a7cf5,0x524a63f0,0x184a63f0,0x004a63f0},
            BLOOM_DONE={0x993fa3d6,0x4d3692c0,0x143692c0,0x003692c0};

    /**
     * The light swells as words come in and settles back (Pleos grows it with the voice).
     * The stock app exposes no microphone level, so each new partial result stands in for it.
     */
    private void pulse(){
        if(glowBloom==null)return;
        glowBloom.setPivotX(glowBloom.getWidth()/2f);glowBloom.setPivotY(0);
        final float peak=1.08f+(float)Math.random()*.17f;
        glowBloom.animate().cancel();
        glowBloom.animate().scaleX(BLOOM_STRETCH*peak).scaleY(peak).setDuration(140).withEndAction(new Runnable(){public void run(){
            if(glowBloom!=null)glowBloom.animate().scaleX(BLOOM_STRETCH).scaleY(1f).setDuration(520).start();
        }}).start();
    }
    /** Switches the overlay between the ccNC and Pleos looks (1920x720 px). */
    private void applyStyle(boolean pleos){
        // ccNC: like the user's stock photos, only the top darkens; the rest of the map is not dimmed (2026-12-16).
        overlay.setBackgroundColor(0);
        if(topShade==null){
            topShade=new View(activity);
            topShade.setBackground(createTopShadeDrawable(activity));
            overlay.addView(topShade,0,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,300,Gravity.TOP));
        }
        topShade.setVisibility(pleos?View.GONE:View.VISIBLE);
        // Pleos: blue light falling from the top edge (the user 2026-12-16), about a third of the screen.
        if(glow==null){
            glow=new View(activity);
            glowDrawable=new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x8c3d5cf0,0x2e4a63f0,0x004a63f0,0x004a63f0});
            glow.setBackground(glowDrawable);
            overlay.addView(glow,0,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,360,Gravity.TOP));
            // Brighter teal bloom right behind the pill.
            bloom=new android.graphics.drawable.GradientDrawable();
            bloom.setGradientType(android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT);
            bloom.setColors(BLOOM_LISTEN);
            bloom.setGradientRadius(BLOOM_RADIUS*.82f);bloom.setGradientCenter(.5f,0f);
            glowBloom=new View(activity);glowBloom.setBackground(bloom);
            int bloomW=Math.min(700,displayWidth());
            glowBloom.setPivotX(bloomW/2f);glowBloom.setPivotY(0);glowBloom.setScaleX(BLOOM_STRETCH);
            overlay.addView(glowBloom,1,new FrameLayout.LayoutParams(bloomW,340,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        }
        glow.setVisibility(View.GONE);glowBloom.setVisibility(pleos?View.VISIBLE:View.GONE);
        wave.setVisibility(pleos?View.GONE:View.VISIBLE);
        bubble.setCornerRadius(CORNER);
        line.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,VOICE_TEXT_PX);
        if(pleos)line.setPadding(40,12,40,13);else line.setPadding(30,14,30,16);
        line.setMaxLines(pleos?1:2);line.setMaxWidth(Math.min(pleos?730:620,Math.max(360,displayWidth()-80)));
        if(pleos)line.setShadowLayer(0,0,0,0);
        ViewGroup.LayoutParams p=line.getLayoutParams();
        if(p instanceof FrameLayout.LayoutParams){((FrameLayout.LayoutParams)p).topMargin=pleos?95:140;line.setLayoutParams(p);}
        if(pill==null){
            pill=new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xff5b8af2,0xff8a6cf0});
            pill.setCornerRadius(999);
        }
    }

    private void closeStock(){
        View decor=activity.getWindow()==null?null:activity.getWindow().getDecorView();
        ensureIds();
        View close=decor==null||idRightBtn==0?null:decor.findViewById(idRightBtn);
        boolean done=false;
        try{if(close!=null)done=close.performClick();}catch(RuntimeException ignored){}
        if(!done){restore();running=false;ui.removeCallbacks(tick);}
    }

    /**
     * Four squares, as on the stock screen (the user's photos, 2026-12-16): one bounce when the
     * screen opens, then still in a line; only while someone speaks they stretch up and down
     * like level bars.
     */
    static final class WaveView extends View{
        private final Paint dot=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect=new android.graphics.RectF();
        private long introAt=-1,speakUntil;
        private final float[] bar=new float[4];
        private boolean scheduled,introPending;
        // 1.0.73: 33ms 타이머는 화면 주기와 어긋나 간격이 17~50ms 로 들쭉날쭉했다 → 화면 주기에 맞춰 그린다.
        // 처음 튀어 오르는 동작(1.3초)은 매 주기, 말하는 동안 막대는 예전과 같은 양(두 주기마다 한 번)이되 고른 간격.
        private static final long EVERY_OTHER=20;
        private long lastDraw;
        private boolean scheduledGap;
        private int gaps;private long gapSum,gapMax;
        private final Runnable frame=new Runnable(){public void run(){scheduled=false;invalidate();}};
        WaveView(Context c){super(c);dot.setColor(0xffffffff);}
        void setColor(int color){dot.setColor(color);invalidate();}
        /** One bounce, counted from the first frame really on screen (window attach takes a while on the car). */
        void intro(){introPending=true;introAt=-1;lastDraw=0;gaps=0;gapSum=gapMax=0;invalidate();}
        /** Words arrived: move like level bars for a short while. */
        void speak(){speakUntil=SystemClock.uptimeMillis()+900;wakeIfIdle();}
        void quiet(){speakUntil=0;wakeIfIdle();}
        void wakeIfIdle(){if(!scheduled)invalidate();}
        void stopAnim(){
            scheduled=false;removeCallbacks(frame);introPending=false;introAt=-1;speakUntil=0;energy=0;
            // 실차 로그 한 줄로 버벅임을 알 수 있게(말풍선이 떠 있던 동안의 그리기 간격).
            if(gaps>10)android.util.Log.i("CustomSplitVoice","voice frames "+gaps+" avg="+gapSum/gaps+"ms max="+gapMax+"ms");
            gaps=0;gapSum=gapMax=0;lastDraw=0;
        }
        /** Same easing per 33 ms whatever the frame interval is. */
        private static float ease(float per33,long dt){return 1f-(float)Math.pow(1f-per33,dt/33f);}
        @Override protected void onDetachedFromWindow(){stopAnim();super.onDetachedFromWindow();}
        /** Fixed shape across the four squares, scaled by the voice level; no random movement. */
        private static final float[] SHAPE={.62f,1f,.84f,.55f};
        private float energy;
        @Override protected void onDraw(Canvas canvas){
            float size=16,gap=10,lift=10;
            float total=4*size+3*gap;
            float x=(getWidth()-total)/2f,mid=getHeight()/2f;
            long now=SystemClock.uptimeMillis();
            long dt=lastDraw==0?33:Math.max(1,Math.min(100,now-lastDraw));
            if(lastDraw!=0 && scheduledGap){gaps++;gapSum+=now-lastDraw;gapMax=Math.max(gapMax,now-lastDraw);}
            if(introPending && lastDraw!=0){introPending=false;introAt=now;}
            boolean intro=introPending || (introAt>=0 && now-introAt<1300);
            lastDraw=now;
            // Real microphone level when the recorder exposes it; otherwise a gentle swell while words arrive.
            boolean live=now-micAt<400;
            float target=live?micLevel:(now<speakUntil?.55f*(speakUntil-now)/900f:0f);
            energy+=(target-energy)*ease(target>energy?.5f:.18f,dt);
            if(energy<.02f && target==0)energy=0;
            boolean moving=energy>0 || target>0;
            for(int i=0;i<4;i++){
                float top=mid-size/2f,bottom=mid+size/2f;
                if(moving){
                    float h=size*(1f+1.6f*energy*SHAPE[i]);
                    bar[i]+=(h-bar[i])*ease(.5f,dt);
                    float hh=Math.max(size,bar[i]);top=mid-hh/2f;bottom=mid+hh/2f;
                }else{
                    bar[i]=size;
                    if(introAt>=0 && intro){
                        long t=now-introAt-i*120;
                        if(t>=0 && t<900){float y=(float)((1-Math.cos(t/900.0*Math.PI*2))/2*lift);top-=y;bottom-=y;}
                    }
                }
                rect.set(x,top,x+size,bottom);
                canvas.drawRoundRect(rect,3f,3f,dot);
                x+=size+gap;
            }
            scheduledGap=(intro || moving || live) && getVisibility()==View.VISIBLE;
            if(scheduledGap && !scheduled){
                scheduled=true;
                if(intro)postOnAnimation(frame);else postOnAnimationDelayed(frame,EVERY_OTHER);
            }
        }
    }
}
