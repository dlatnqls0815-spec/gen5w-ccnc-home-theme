"""PC 회귀 검사. 실제 상태 처리 코드에 안드로이드 창·시간·이미지 디코더 대역을 연결한다."""
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess
root=Path(__file__).resolve().parents[1]/"src/io/github/k8home"
nav=(root/"NavBarService.java").read_text(encoding="utf8")
def method(a,b): return nav[nav.index(a):nav.index(b,nav.index(a))]
bar=method("    private void syncNavBarSideClimate(boolean animate)", "    /** 설정 변경 시")
bar2=method("    private static final long RAIL_ANIM_MS", "    /** 1.0.117: 우측")
mc=(root/"MediaCoverController.java").read_text(encoding="utf8")
def strip(s):return '\n'.join(l for l in s.splitlines() if not l.startswith(('import ','package '))).replace('android.os.SystemClock','SystemClock').replace('android.webkit.ValueCallback','ValueCallback')
classes=r'''
class Context{Context getApplicationContext(){return this;}}
class Looper{static Looper getMainLooper(){return null;}}
class CoverWork{static Looper saveLooper(){return null;}}
class SystemClock{static long now=1000000;static long elapsedRealtime(){return now;}static long uptimeMillis(){return 0;}}
class Handler{
 Runnable queued;
 Handler(){} Handler(Looper l){}
 void post(Runnable r){r.run();}
 boolean postDelayed(Runnable r,long time){queued=r;return true;}
 void removeCallbacksAndMessages(Object o){queued=null;}
 void removeCallbacks(Runnable r){if(queued==r)queued=null;}
}
class BluetoothCoverArt{
 static Map<String,String> saved=new HashMap<String,String>();
 static void save(String k,String v){saved.put(k,v);}
 static String loadSaved(String k){return saved.containsKey(k)?saved.get(k):"";}
 interface Listener{void changed(String s);void searching(boolean b);}
 BluetoothCoverArt(Context c,Listener l){} void setTrack(String s){} void setTrack(String s,long t){} void close(){}
}
class StreamingCoverArt extends BluetoothCoverArt{StreamingCoverArt(Context c,Listener l){super(c,l);}void retrySeeded(){}}
class UsbCoverArt extends BluetoothCoverArt{
 interface MetaListener{} UsbCoverArt(Context c,Listener l){super(c,l);} void setMetaListener(MetaListener m){}void probeNow(){}
 void updateTrackIdentity(String a,String b,String c){}void setTrack(String a,String b,String c){}
}
class BroadcastCoverArt{static boolean isAudioFilePath(String s){return false;}
 interface Callback{void done(String i);}
 static String peekRaw(int h){return h==1?"Art1":"";}static String peekUri(String s){return "";}
 static void encodeRawAsync(byte[] data,int hash,Callback c){c.done("Art1");}static void loadUriAsync(Context c,String uri,Callback k){}
}
class IntentFilter{void addAction(String a){}}
class Bundle extends java.util.HashMap<String,Object>{}
class Log{static void i(String t,String m){}}
class Uri{static Uri parse(String s){return new Uri();}String getScheme(){return "";}}
interface ValueCallback<T>{void onReceiveValue(T v);}
class Point{int x=1920;}
class Win{
 Win getDefaultDisplay(){return this;} void getRealSize(Point p){} void updateViewLayout(Win w,Win r){}int width=1920;
 void evaluateJavascript(String s,ValueCallback<String> c){}
}
class Probe implements BluetoothCoverArt.Listener{
 String img="";
 public void changed(String s){img=s;} public void searching(boolean b){}
 MediaCoverController controller=new MediaCoverController(new Context(),this);
 boolean attached=true,pageReady=true,entryFadePending,sessionEnded;
 Win rowParams=new Win(),windows=new Win(),web=new Win(); Handler handler=new Handler();
 int rail=0,REFERENCE_WIDTH=1920;
 boolean shrinkPending,exitingToHome,entryBarReady;
 Object entryFadeIn;
 int entryRevision;
 static final long ENTRY_FADE_MS=160;
 void revealEntryWhenReady(){}
 static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
 int activeRailRef(){return rail;}int navBarWidthPx(int w){return w-rail;}void startEntryFadeIn(){}
 public static void main(String[] args){
  Probe n=new Probe();
  n.syncNavBarSideClimate(false);n.rail=94;n.syncNavBarSideClimate(true);
  n.syncNavBarSideClimate(true);
  check(n.rowParams.width==1920 && n.handler.queued!=null,"duplicate callback cut animation short");
  n.handler.queued.run();
  check(n.rowParams.width==1826 && n.lastToldWinRef==1826,"final width");
  n.rail=0;n.syncNavBarSideClimate(true);n.rail=94;n.syncNavBarSideClimate(true);
  n.rail=0;n.syncNavBarSideClimate(true);
  check(n.rowParams.width==1920 && n.handler.queued==null,"fast reversal");
  Bundle art=new Bundle(), title=new Bundle(), artist=new Bundle(), both=new Bundle(), full=new Bundle();
  byte[] buf=new byte[128];buf[0]=(byte)255;buf[1]=(byte)216;
  art.put("artwork_raw_image",buf);title.put("filename","Track");artist.put("artist_name","Artist");
  both.putAll(title);both.putAll(artist);full.putAll(both);full.putAll(art);
  for (String act:new String[]{StockMedia.CARPLAY, StockMedia.ANDROID_AUTO,StockMedia.BT,StockMedia.USB,StockMedia.MELON,StockMedia.GENIE}){
   StockMedia e=StockMedia.EMPTY, s=e.update(act,art).update(act,both);
   check(s.artworkBytes!=null && e.update(act,both).update(act,art).artworkBytes!=null,"packet order "+act);
   StockMedia early=e.update(act,art);
   SystemClock.now+=3000;
   check(early.update(act,both).artworkBytes==null,"expired picture");
   Probe v=new Probe(),f=new Probe();
   v.controller.update(e.update(act,full),0);
   f.controller.update(e.update(act,both),0);
   check(!v.img.isEmpty() && v.img.equals(f.img),"separate home "+act);
   v.controller.clear();
   StockMedia part=e.update(act,title);
   v.controller.update(part,0);
   check(v.img.isEmpty(),"title only");
   v.controller.update(part.update(act,artist),0);
   check(!v.img.isEmpty(),"artist arrived later");
   Bundle other=new Bundle();other.putAll(both);other.put("artist_name","Other");
   v.controller.update(e.update(act,other),0);
   check(v.img.isEmpty(),"same title, different artist");
   MediaCoverController.kept.clear();
   v.controller.update(e.update(act,both),0);
   check(!v.img.isEmpty(),"restart");
   BluetoothCoverArt.saved.clear();MediaCoverController.kept.clear();
   PopupGuardService.lastWidget=e.update(act,full);
   Probe back=new Probe();back.controller.update(e.update(act,both),0);
   check(!back.img.isEmpty(),"background receiver");
   PopupGuardService.lastWidget=e;
   System.out.println(s.source+" OK");
  }
  System.out.println("SPLIT_COVER_OK");
 }
'''
stock=strip((root/'StockMedia.java').read_text(encoding='utf8'))
import re
keys=set(re.findall(r'KeyEvent\.(\w+)',stock))
guard=(root/"PopupGuardService.java").read_text(encoding='utf8')
mc=mc.replace('private static final java.util.LinkedHashMap','static final java.util.LinkedHashMap')
mc+='\nclass PopupGuardService {static StockMedia lastWidget=StockMedia.EMPTY;'+guard[guard.index("    static StockMedia matchingArtwork"):guard.index("\n    }",guard.index("    static StockMedia matchingArtwork"))+6]+'}\n'
mc+=stock.replace('private static final String','static final String')+'\nclass KeyEvent {'+''.join('static final int '+k+'='+str(i)+';' for i,k in enumerate(sorted(keys)))+'}\n'
with TemporaryDirectory() as d:
 p=Path(d)/'Probe.java'
 p.write_text('import java.util.*;class Run{public static void main(String[] a){Probe.main(a);}}\n'+strip(mc)+classes+strip(bar2+bar)+'\n}',encoding='utf8')
 subprocess.run(['java','-Dfile.encoding=UTF-8',str(p)], check=True)