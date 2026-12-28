package io.github.k8home;

import android.app.Application;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

/** Private diagnostic build only. No access to USB logs, screenshots, location or raw exception text. */
final class DriveReports {
    static volatile DriveReports current;
    private final Context app;
    private final String key, version;
    URL endpoint;   // 시험 도구(probe)만 가짜 서버로 바꾼다. 설정 파일은 구글 주소만 받는다.
    private final boolean owner;
    private final long start = SystemClock.elapsedRealtime();
    private final Handler main = new Handler(Looper.getMainLooper());
    final ReportQueue queue;
    /** 한 줄로 처리하고 15초 쉬면 스레드가 끝난다. 기다림은 main 의 예약으로 해서 깨어 있는 스레드를 두지 않는다. */
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 15, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(),
        new ThreadFactory() {
            @Override public Thread newThread(final Runnable r) {
                return new Thread(new Runnable() {
                    @Override public void run() {
                        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); } catch (RuntimeException ignored) { }
                        r.run();
                    }
                }, "k8-reports");
            }
        });
    private final Runnable kicker = new Runnable() {
        @Override public void run() {
            worker.execute(new Runnable() { @Override public void run() { flush(); } });
        }
    };
    private static final long PULL_FIRST_MS = 60000L, PULL_MS = 600000L;
    private static final int PULL_MAX = 8;
    /** 내 차용만: 앱이 스스로 못 남기는 멈춤·분할·도우미 오류를 10분에 한 번 도우미에게 묻는다(평소에는 짧은 답 "none" 하나). */
    final Runnable puller = new Runnable() {
        @Override public void run() {
            main.removeCallbacks(this);
            main.postDelayed(this, PULL_MS);
            worker.execute(new Runnable() { @Override public void run() { pull(); } });
        }
    };
    private BroadcastReceiver waiting;   // 보낼 것이 남아 있을 때만 등록
    private final LinkedList<String> recent = new LinkedList<String>();
    private long backoff = 30000;
    private volatile long nextTry;
    private AlertDialog asking;
    private static final String[] ACTIONS = {"home","map","split","media","settings","phone","climate","back","bug-mark"};

    static void start(Application app) {
        try {
            InputStream in = app.getAssets().open("drive-reports.json");
            JSONObject config = new JSONObject(read(in, 1024));
            final DriveReports r = new DriveReports(app, config);
            current = r;
            final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            if (r.owner && previous != null) Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                @Override public void uncaughtException(Thread t, Throwable err) {
                    try { r.save(r.snapshot("crash", err)); } catch (Throwable ignored) {}
                    finally { previous.uncaughtException(t, err); }
                }
            });
            r.kick(8000);
            if (r.owner) r.main.postDelayed(r.puller, PULL_FIRST_MS);
        } catch (Exception ignored) { /* No profile in normal builds. */ }
    }

    private DriveReports(Application app, JSONObject config) throws Exception {
        this.app = app;
        key = config.getString("key");
        String role = config.getString("role"), url = config.getString("url");
        if (!key.matches("[a-f0-9]{64}") || !role.matches("owner|guest") ||
                !url.matches("https://script\\.google\\.com/macros/s/[A-Za-z0-9_-]{20,200}/exec")) throw new IOException();
        endpoint = new URL(url);
        owner = "owner".equals(role);
        version = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
        queue = new ReportQueue(app.getDir("reports_"+role, Context.MODE_PRIVATE));
        worker.allowCoreThreadTimeOut(true);
    }

    static void action(String name) {
        DriveReports r=current;
        if (r==null || name==null) return;
        String tag="other";
        for(String a:ACTIONS) if(name.equals(a)||name.startsWith(a+"-")) {tag=a; break;}
        synchronized (r.recent) {
            if(r.recent.size()>=16) r.recent.removeFirst();
            r.recent.add(tag);
        }
    }

    /** 전송 쪽에서 안내를 맡으면 true. 동의창을 띄울 수 없으면 otherwise 로 평소 안내를 한다. */
    static boolean marked(final String where, final Runnable otherwise) {
        final DriveReports r=current;
        if (r==null) return false;
        final JSONObject report;
        try { report=r.snapshot("map".equals(where)?"map":"home", null); }
        catch(Exception e) { return false; }
        if(r.owner) r.enqueue(report);
        else r.main.post(new Runnable(){ public void run(){ r.consent(report, otherwise); }});
        return true;
    }

    private void consent(final JSONObject report, Runnable otherwise) {
        if (asking!=null || OverlayCoordinator.isCallActive() || OverlayCoordinator.isSafetyBlocked() || !OverlayCoordinator.canShowUserModal(app)) {
            otherwise.run();
            return;
        }
        try {
            final AlertDialog dialog=new AlertDialog.Builder(app, android.app.AlertDialog.THEME_HOLO_DARK)
                .setTitle("버그 기록을 개발자에게 보낼까요?")
                .setMessage("오류 분석을 위해 개발자의 비공개 구글 드라이브에 이번 기록만 보냅니다.\n"
                    +"전송 항목  ·  테마 버전, 기록 시각, 화면 종류, 최근 조작 분류, 앱 실행 시간과 메모리\n"
                    +"사진, 위치, 연락처, 원본 로그는 보내지 않습니다.\n"
                    +"인터넷이 없으면 연결 후 다시 시도합니다. 거절해도 차 안의 기록은 유지됩니다.")
                .setNegativeButton("차에만 저장",null)
                .setPositiveButton("동의하고 보내기",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface d,int which){ enqueue(report); }
                }).create();
            dialog.setOnDismissListener(new DialogInterface.OnDismissListener(){
                public void onDismiss(DialogInterface d){if(asking==d) asking=null;}
            });
            dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_SYSTEM_ALERT);
            dialog.show();
            asking=dialog;
            font(dialog.getWindow().getDecorView());
            main.postDelayed(new Runnable(){public void run(){if(asking==dialog) dismissConsent();}},60000);
        } catch(RuntimeException ignored){ say("전송 확인창을 열지 못해 보내지 않았습니다."); }
    }

    static void dismissConsent(){
        DriveReports r=current;
        if(r!=null && r.asking!=null) r.asking.dismiss();
    }
    private static void font(android.view.View view){
        if(view instanceof android.widget.TextView) ((android.widget.TextView)view).setTypeface(UiFonts.medium());
        if(view instanceof android.view.ViewGroup){
            android.view.ViewGroup group=(android.view.ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++) font(group.getChildAt(i));
        }
    }

    private static final String FRAME = "[A-Za-z_$][A-Za-z0-9_$]{0,79}\\.[A-Za-z_$<>][A-Za-z0-9_$<>]{0,79}:-?\\d{1,6}";

    private JSONObject snapshot(String event, Throwable error) throws Exception {
        Runtime rt=Runtime.getRuntime();
        JSONObject d=new JSONObject();
        d.put("id", UUID.randomUUID().toString().replace("-",""));
        long wall=System.currentTimeMillis();
        d.put("time",Math.max(0,wall));
        d.put("clock",ReportQueue.clockOk(wall)?"ok":"unset");   // 시동 직후에는 차 시계가 1월 1일이다
        d.put("version",version);
        d.put("event",event);
        d.put("uptime",(SystemClock.elapsedRealtime()-start)/1000);
        d.put("heap",(rt.totalMemory()-rt.freeMemory())/1048576);
        synchronized(recent) { d.put("actions",new JSONArray(recent)); }
        String type=error==null?"none":error.getClass().getSimpleName();
        d.put("error",type.matches("none|[A-Za-z]{1,60}(Error|Exception)")?type:"other");
        JSONArray frames=new JSONArray();
        for(int depth=0;error!=null&&depth<4;depth++,error=error.getCause()){
            for(StackTraceElement f:error.getStackTrace()){
                if(frames.length()>=10) break;
                if(!f.getClassName().startsWith("io.github.k8home.")) continue;
                String frame=f.getClassName().substring("io.github.k8home.".length())+"."+f.getMethodName()+":"+f.getLineNumber();
                if(frame.matches(FRAME)) frames.put(frame);
            }
        }
        return d.put("frames",frames);
    }

    private void say(final String text){
        main.post(new Runnable(){public void run(){if(OverlayCoordinator.isSafetyBlocked()) return;
            Toast toast=Toast.makeText(app,text,Toast.LENGTH_LONG);
            font(toast.getView());
            toast.show();}});
    }
    private void enqueue(final JSONObject report){
        worker.execute(new Runnable(){public void run(){
            try {
                save(report);
                say(RadioSchedule.online(app) ? "진단 기록을 전송 대기열에 넣었습니다." : "진단 기록을 저장했습니다. 인터넷이 연결되면 보냅니다.");
                kick(Math.max(0,nextTry-SystemClock.elapsedRealtime()));
            } catch(Exception ignored){say("진단 기록을 전송 대기열에 저장하지 못했습니다.");}
        }});
    }

    private void save(JSONObject d) throws Exception {
        JSONArray frames=d.getJSONArray("frames");
        save(d,frames.length()>0?frames.getString(0):"");
    }
    /** where 가 같은 오류는 한 건으로 합친다. */
    private void save(JSONObject d, String where) throws Exception {
        boolean crash="crash".equals(d.getString("event"));
        String signature=d.getString("error")+"|"+where+"|"+d.getString("version");
        queue.add(crash,signature,d.getLong("time"),d.getString("id"),d.toString().getBytes("UTF-8"));
    }

    private static final java.util.regex.Pattern FAULT = java.util.regex.Pattern.compile(
        "(\\d{1,18})\\|(\\d{1,13})\\|(\\d{1,9})\\|([A-Za-z]{1,60}(?:Error|Exception))\\|(\\S{0,1700})");

    /** 저장을 마친 것만 받았다고 알린다. 그 사이 꺼지면 다음에 다시 받아 같은 오류로 합쳐진다. */
    private void pull() {
        long done=0;
        int got=0;
        for(int i=0;i<=PULL_MAX;i++){
            String row=MediaKeys.nextFault(done);
            java.util.regex.Matcher m=FAULT.matcher(row==null?"":row);
            if(!m.matches()) break;
            if(i==PULL_MAX) break;   // 마지막 한 번은 받았다고 알리기만
            try {
                JSONObject d=snapshot("crash",null);
                long wall=Long.parseLong(m.group(2));
                d.put("time",wall).put("clock",ReportQueue.clockOk(wall)?"ok":"unset").put("uptime",Long.parseLong(m.group(3)))
                    .put("heap",0).put("actions",new JSONArray()).put("error",m.group(4));   // 지금 앱의 조작·메모리는 그때 것이 아니다
                JSONArray frames=new JSONArray();
                for(String f:m.group(5).split(",")) if(frames.length()<10 && f.matches(FRAME)) frames.put(f);
                save(d.put("frames",frames),m.group(5));   // 멈춤은 맨 위가 늘 순정 함수라 전체 위치로 구분한다
                done=Long.parseLong(m.group(1));
                got++;
            } catch(Exception full){ break; }
        }
        if(got>0) kick(Math.max(0,nextTry-SystemClock.elapsedRealtime()));
    }

    void kick(long delay) {
        main.removeCallbacks(kicker);
        main.postDelayed(kicker,delay);
    }

    /** 인터넷이 연결되거나 차 시계가 맞춰지면 바로 다시 본다. Wi-Fi·핫스팟은 건드리지 않는다. */
    private synchronized void await(boolean want) {
        if (want==(waiting!=null)) return;
        if (!want) {
            try { app.unregisterReceiver(waiting); } catch (IllegalArgumentException ignored) { }
            waiting=null;
            return;
        }
        BroadcastReceiver r=new BroadcastReceiver(){
            @Override public void onReceive(Context c, Intent i){
                if(isInitialStickyBroadcast()) return;   // 등록하자마자 오는 지금 상태
                kick(Math.max(5000,nextTry-SystemClock.elapsedRealtime()));
            }
        };
        IntentFilter f=new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        app.registerReceiver(r,f);
        waiting=r;
    }

    private void flush(){
        List<ReportQueue.Item> items=queue.sendOrder(System.currentTimeMillis());
        if(items.isEmpty()){await(false);return;}
        await(true);
        long early=nextTry-SystemClock.elapsedRealtime();
        if(early>0){kick(early);return;}
        boolean confirmed=false;   // 서버 응답을 받았으면 인증서 기간이 맞다는 뜻이라 차 시계도 믿을 수 있다
        for(ReportQueue.Item item:items){
            long wall=System.currentTimeMillis();
            long wait=ReportQueue.gate(SystemClock.elapsedRealtime(),wall,RadioSchedule.online(app));
            if(wait>0){kick(wait);return;}
            if(confirmed && ReportQueue.expired(item,wall)){item.file.delete();continue;}
            if(!queue.mayPost(item,wall)) continue;
            JSONObject d;
            try { d=new JSONObject(new String(ReportQueue.read(item,6144),"UTF-8")).put("count",item.count); }
            catch(org.json.JSONException corrupt){item.file.delete();continue;}
            catch(IOException gone){continue;}   // 보내려는 사이 같은 오류와 합쳐졌다
            try {
                queue.notePost(wall);
                String result=post(d);
                if(("saved:"+item.id).equals(result)){
                    item.file.delete();
                    confirmed=true; backoff=30000; nextTry=0;
                    if(!item.crash) say("구글 드라이브에 진단 기록을 저장했습니다.");
                } else if("reject".equals(result)){
                    item.file.delete();
                    say("진단 기록이 거절됐습니다. 전송 설정을 확인하세요.");
                } else throw new IOException();
            } catch(Exception failure){
                long delay=backoff+(long)(Math.random()*backoff/4);   // 여러 차가 한꺼번에 몰리지 않게
                nextTry=SystemClock.elapsedRealtime()+delay;
                backoff=Math.min(1800000,backoff*2);
                kick(delay);
                return;
            }
        }
        if(queue.list().isEmpty()) await(false); else kick(ReportQueue.RECHECK_MS);
    }
    private static String read(InputStream in,int limit) throws IOException{
        try{
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            byte[] buf=new byte[512]; int n;
            while((n=in.read(buf))!=-1){
                if(bytes.size()+n>limit)throw new IOException();
                bytes.write(buf,0,n);
            }
            return bytes.toString("UTF-8");
        }finally{in.close();}
    }
    private static HttpURLConnection open(URL url) throws Exception{
        HttpURLConnection c=(HttpURLConnection)url.openConnection();
        if(c instanceof HttpsURLConnection) ((HttpsURLConnection)c).setSSLSocketFactory(StockLyrics.tls12Factory());
        c.setConnectTimeout(10000);c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(false);c.setUseCaches(false);
        return c;
    }
    private String post(JSONObject d) throws Exception{
        if (endpoint.getPath().contains("/LOCALTEST_DISABLED_")) throw new IOException();
        byte[] data=d.put("key",key).toString().getBytes("UTF-8");
        HttpURLConnection c=open(endpoint);
        try{
            c.setRequestMethod("POST");c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/json; charset=utf-8");
            c.setFixedLengthStreamingMode(data.length);
            OutputStream out=c.getOutputStream();
            try{out.write(data);}finally{out.close();}
            int status=c.getResponseCode();
            if(status==302||status==303){
                URL loc=new URL(c.getHeaderField("Location"));
                if(!"https".equals(loc.getProtocol())||!"script.googleusercontent.com".equals(loc.getHost())
                    ||loc.getUserInfo()!=null||loc.getPort()!=-1)throw new IOException();
                c.disconnect();
                c=open(loc); // Apps Script returns the receipt via GET. Never forward credentials.
            }
            if(c.getResponseCode()!=200)throw new IOException();
            return read(c.getInputStream(),128).trim();
        }finally{c.disconnect();}
    }
}
