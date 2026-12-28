// K8: copied from neev-c5g/new-gen-theme-for-5w 1.3.22 split/hook with the author's permission (2026-12-18).
package kr.blackr.split.hook;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Read-only, temporary connection announcement. This class never changes the
 * selected split page, climate rail or device connection. All entry points must
 * be called on the UI thread; the caller must independently verify priority,
 * fresh configuration and event identity before calling show().
 */
final class BluetoothConnectionNotice {
    interface WindowPort {
        boolean attach(View root);
        void remove(View root);
        /** Touchable window covering only the card, in screen coordinates. */
        default boolean attachTouchable(View root,int x,int y,int width,int height){return false;}
        /** Moves an attached card window to y (screen). */
        default void move(View root,int y){}
        /** An independent port for one more stacked card; null when not supported. */
        default WindowPort another(){return null;}
    }
    interface Listener { void onVisible(); void onUnavailable(); }
    static final class Layout {
        final int railWidth,panelHeight;
        final boolean rounded,light;
        Layout(int railWidth,int panelHeight,boolean rounded,boolean light){
            this.railWidth=railWidth;this.panelHeight=panelHeight;this.rounded=rounded;this.light=light;
        }
        boolean valid(){return (railWidth==0||railWidth==76||railWidth==94) && (panelHeight==635||panelHeight==720);} // K8: 94 = home rail
        boolean same(Layout other){return other!=null && railWidth==other.railWidth && panelHeight==other.panelHeight
                && rounded==other.rounded && light==other.light;}
    }
    private static final long READY_MS=1200, DISPLAY_MS=4500, ACTION_DISPLAY_MS=6500;
    private final Context context;
    private final Handler ui;
    private final WindowPort windows;
    private FrameLayout root;
    private LinearLayout card;
    private Layout layout;
    private Listener listener;
    private long generation;
    private boolean visible,renderQueued;
    /**
     * Cards on screen, oldest first (the user 2026-12-16): a new notice while one is up goes below
     * it instead of replacing it; each leaves on its own timer and the rest move up. UI thread only.
     */
    private static final java.util.ArrayList<BluetoothConnectionNotice> STACK=new java.util.ArrayList<BluetoothConnectionNotice>();
    static final int MAX_STACK=3,STACK_GAP=12;
    /** K8 1.0.62: 공기청정 배너(AirCleaningNotice)가 상단 y=95 를 점유 중일 때 일반 알림 스택이 그 아래로 내려오도록 예약하는 높이(px). */
    private static int airReserveHeight;
    /** K8 1.0.87: one reserve per popup (StockOsdVeil.AIR/ERGO/SEAT). A leaving banner must not wipe the next one's. */
    private static final int[] RESERVES=new int[4];
    /** K8 1.0.66: the stock navigation is in front (no theme top bar over the right area). Set by K8NoticeBridge. */
    static volatile boolean overNavi;
    /** K8 1.0.81: 홈/내비 주야간 상태 (0=주간, 1=야간, -1=미수신). Set by K8NoticeBridge. */
    static volatile int homeNaviNight=-1;
    static boolean isLightTheme(Context c){
        int hn=homeNaviNight;
        if(hn==0 || hn==1)return hn==0;
        return c!=null && (c.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_NO;
    }
    private int stackTop,stackHeight;
    static int nextStackY(int top){
        int y=top+airReserveHeight;
        for(int i=0;i<STACK.size();i++)y+=STACK.get(i).stackHeight+STACK_GAP;
        return y;
    }
    /** K8 1.0.62: 공기청정 배너의 상단 점유 높이를 알린다(0 = 해제). 변경 시 스택 카드를 즉시 재배치한다. */
    static void setAirReserve(int kind,int reservePx){
        RESERVES[kind]=Math.max(0,reservePx);
        int next=0;
        for(int r:RESERVES)next=Math.max(next,r);
        if(next==airReserveHeight)return;
        airReserveHeight=next;
        restack();
    }
    /** K8 1.0.62: 공간 부족 시 가장 오래된 스택 알림 1개를 정리한다. */
    static boolean evictOldest(){
        if(STACK.isEmpty())return false;
        STACK.get(0).clear();
        return true;
    }
    /** A separate card for the next notice, so this one can stay up; null when windows cannot be split. */
    BluetoothConnectionNotice another(){
        WindowPort port;try{port=windows.another();}catch(RuntimeException | LinkageError e){port=null;}
        return port==null?null:new BluetoothConnectionNotice(context,ui,port);
    }
    boolean showing(){return root!=null;}
    /** Banners on screen now (the voice answer card goes below them). */
    static int stacked(){return STACK.size();}
    static void validateAll(boolean permitted,Layout current){
        for(BluetoothConnectionNotice n:new java.util.ArrayList<BluetoothConnectionNotice>(STACK))n.validate(permitted,current);
    }
    private static void restack(){
        if(STACK.isEmpty())return;
        int y=STACK.get(0).stackTop+airReserveHeight;
        for(int i=0;i<STACK.size();i++){BluetoothConnectionNotice n=STACK.get(i);
            if(n.root!=null)try{n.windows.move(n.root,y);}catch(RuntimeException | LinkageError ignored){}
            y+=n.stackHeight+STACK_GAP;
        }
    }

    BluetoothConnectionNotice(Context context,Handler ui,WindowPort windows){
        if(context==null || ui==null || windows==null)throw new IllegalArgumentException();
        this.context=context;this.ui=ui;this.windows=windows;
    }
    boolean show(boolean permitted,Layout requested,BluetoothNoticeMessage.Kind kind,boolean connected,Listener callback){
        return showCard(permitted,requested,null,BluetoothNoticeMessage.text(kind,connected),false,null,null,callback);
    }
    /**
     * Relayed stock notice (CarPlay connection, smart ventilation, driver
     * position memory). The text comes from the stock notification itself.
     * With a button the card gets its own touchable window; without one the
     * card never takes input.
     */
    boolean showStock(boolean permitted,Layout requested,StockNoticeKind kind,String heading,String message,
            String buttonLabel,Runnable buttonAction,Listener callback){
        return showStock(permitted,requested,kind,heading,message,0,buttonLabel,buttonAction,callback);
    }
    /** iconRes: the stock notification's own small icon in kind's package (0 = drawn icon). */
    boolean showStock(boolean permitted,Layout requested,StockNoticeKind kind,String heading,String message,int iconRes,
            String buttonLabel,Runnable buttonAction,Listener callback){
        if(kind==null || message==null)return false;
        boolean air=kind.isAir();
        // Projection connected: plain white CarPlay / Android Auto glyph (the user, 2026-12-15).
        projectionGlyph=kind==StockNoticeKind.CARPLAY_CONNECTED || kind==StockNoticeKind.CARPLAY_VR_GUIDE || kind==StockNoticeKind.CARPLAY_STATUS?1:(kind==StockNoticeKind.ANDROID_AUTO_CONNECTED || kind==StockNoticeKind.ANDROID_AUTO_OSD)?2:0;
        // One icon resource everywhere (the user 2026-12-16): the media bar's own badge in this mod's APK.
        stockIcon=projectionGlyph!=0?projectionBadge(projectionGlyph==1?"media_source_carplay":"media_source_android_auto",requested.light)
                :iconRes==0?null:stockDrawable(kind.packageName,iconRes);
        pinTopRequest=kind.isProjection();
        try{return showCard(permitted,requested,heading,message,air,buttonLabel,buttonAction,callback);}
        finally{stockIcon=null;projectionGlyph=0;pinTopRequest=false;}
    }
    private volatile long timerStart,timerLength;private int timerColor,timerRadius;
    private android.graphics.drawable.Drawable stockIcon;
    private int projectionGlyph;
    private boolean pinTopRequest;
    static final String MOD_PACKAGE="kr.blackr.customsplit";
    private android.graphics.drawable.Drawable projectionBadge(String name,boolean light){
        try{
            android.content.res.Resources res=context.createPackageContext(MOD_PACKAGE,0).getResources();
            int id=res.getIdentifier(name,"drawable",MOD_PACKAGE);
            if(id==0)return null;
            android.graphics.drawable.Drawable d=res.getDrawable(id).mutate();
            d.setColorFilter(UiColors.glyph(light),android.graphics.PorterDuff.Mode.SRC_IN);
            return d;
        }catch(Exception | LinkageError ignored){return null;}
    }
    private android.graphics.drawable.Drawable stockDrawable(String packageName,int id){
        try{
            Context other=context.createPackageContext(packageName,0);
            android.graphics.drawable.Drawable d=other.getResources().getDrawable(id);
            if(d==null || d.getIntrinsicWidth()<=0 || d.getIntrinsicHeight()<=0)return null;
            return d.mutate();
        }catch(Exception | LinkageError ignored){return null;}
    }
    /** Same independent right-hand window for the identified OEM circulation events. */
    boolean showAir(boolean permitted,Layout requested,AirCirculationEvent event,Listener callback){
        if(event==null)return false;
        return showCard(permitted,requested,null,event.message,true,null,null,callback);
    }
    private boolean showCard(boolean permitted,Layout requested,String heading,String message,final boolean air,
            String buttonLabel,final Runnable buttonAction,Listener callback){
        clear();
        if(!permitted || requested==null || !requested.valid() || callback==null)return false;
        final int[] bounds=bannerGeometry(requested,pinTopRequest);
        if(bounds==null)return false;
        final long id=++generation;
        layout=requested;listener=callback;
        final FrameLayout nextRoot=new FrameLayout(context);
        final LinearLayout nextCard=new LinearLayout(context){
            final Paint timerPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void dispatchDraw(Canvas canvas){
                super.dispatchDraw(canvas);
                // Time left until the banner goes away, as a shrinking bar along the bottom.
                long started=timerStart,length=timerLength;
                if(id==generation && started>0 && length>0){
                    float left=1f-(float)(android.os.SystemClock.elapsedRealtime()-started)/length;
                    if(left>0f){
                        // Corner to corner along the bottom edge, clipped to the rounded card.
                        int w=getWidth(),h=getHeight();
                        int save=canvas.save();
                        if(timerRadius>0){
                            android.graphics.Path edge=new android.graphics.Path();
                            edge.addRoundRect(new android.graphics.RectF(0,0,w,h),timerRadius,timerRadius,android.graphics.Path.Direction.CW);
                            canvas.clipPath(edge);
                        }
                        timerPaint.setColor(timerColor);
                        canvas.drawRect(0,h-6,w*Math.min(1f,left),h,timerPaint);
                        canvas.restoreToCount(save);
                        postInvalidateDelayed(33);
                    }
                }
                if(id==generation && !visible && !renderQueued){
                    renderQueued=true;
                    ui.post(()->{if(id!=generation)return;renderQueued=false;confirm(id);});
                }
            }
        };
        // Top banner (design C, 2026-12-15): icon, heading over text, optional pill button on the right.
        // K8 1.0.82: extra bottom padding (26px) clears the 6px bottom timer bar so bottom text never clips.
        nextCard.setOrientation(LinearLayout.HORIZONTAL);nextCard.setGravity(Gravity.CENTER_VERTICAL);nextCard.setPadding(26,20,26,26);
        GradientDrawable background=new GradientDrawable();UiColors.card(background,requested.light);
        background.setCornerRadius(requested.rounded?CORNER:0);nextCard.setBackground(background);
        final int iconColor=UiColors.accent(requested.light);
        final boolean info=heading!=null && !air;
        View icon=new View(context){
            final Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas){
                super.onDraw(canvas);stroke.setColor(iconColor);
                if(info){
                    float w=getWidth(),h=getHeight();
                    stroke.setStyle(Paint.Style.STROKE);stroke.setStrokeWidth(Math.max(2f,w*.075f));
                    canvas.drawCircle(w/2f,h/2f,w*.42f,stroke);
                    stroke.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(w/2f,h*.30f,w*.055f,stroke);
                    canvas.drawRect(w*.455f,h*.42f,w*.545f,h*.74f,stroke);
                    return;
                }
                if(air){
                    stroke.setStyle(Paint.Style.FILL);
                    float w=getWidth(),h=getHeight();
                    canvas.drawCircle(w/3f,h*3f/8f,w/6f,stroke);
                    canvas.drawCircle(w*17f/24f,h*11f/24f,w/12f,stroke);
                    canvas.drawCircle(w*13f/24f,h*17f/24f,w/8f,stroke);
                    return;
                }
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(Math.max(2f,getWidth()*.075f));stroke.setStrokeCap(Paint.Cap.ROUND);
                stroke.setStrokeJoin(Paint.Join.ROUND);
                float w=getWidth(),h=getHeight();
                canvas.drawLine(.50f*w,.10f*h,.50f*w,.90f*h,stroke);
                canvas.drawLine(.50f*w,.10f*h,.78f*w,.29f*h,stroke);
                canvas.drawLine(.78f*w,.29f*h,.23f*w,.73f*h,stroke);
                canvas.drawLine(.50f*w,.90f*h,.78f*w,.71f*h,stroke);
                canvas.drawLine(.78f*w,.71f*h,.23f*w,.27f*h,stroke);
            }
        };
        if(stockIcon!=null){
            // The OEM OSD's own glyph, tinted to the card accent.
            android.widget.ImageView glyph=new android.widget.ImageView(context);
            glyph.setImageDrawable(stockIcon);glyph.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            glyph.setColorFilter(iconColor,android.graphics.PorterDuff.Mode.SRC_IN);
            nextCard.addView(glyph,new LinearLayout.LayoutParams(52,52));
        }else nextCard.addView(icon,new LinearLayout.LayoutParams(52,52));
        LinearLayout column=new LinearLayout(context);column.setOrientation(LinearLayout.VERTICAL);column.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams columnParams=new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f);
        columnParams.leftMargin=22;nextCard.addView(column,columnParams);
        final boolean light=requested.light;
        if(heading!=null){
            TextView title=new TextView(context);title.setText(heading);title.setGravity(Gravity.LEFT);title.setSingleLine(true);
            title.setTextColor(UiColors.sub(light));title.setTextSize(TypedValue.COMPLEX_UNIT_PX,23f);
            column.addView(title,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        TextView body=new TextView(context);body.setText(message);
        body.setGravity(Gravity.LEFT);body.setTextColor(UiColors.text(requested.light));body.setMaxLines(3);body.setEllipsize(android.text.TextUtils.TruncateAt.END);
        body.setTextSize(TypedValue.COMPLEX_UNIT_PX,29f);
        try{body.setTypeface(Typeface.createFromFile("/system/fonts/Mobis-Regular.ttf"));}
        catch(RuntimeException unavailable){body.setTypeface(Typeface.create("devicedefault",Typeface.NORMAL));}
        LinearLayout.LayoutParams bodyParams=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin=heading==null?0:4;column.addView(body,bodyParams);
        final boolean actionable=buttonLabel!=null && buttonAction!=null;
        if(actionable){
            TextView button=new TextView(context);button.setText(buttonLabel);button.setGravity(Gravity.CENTER);
            button.setTextColor(UiColors.onAccent(light));button.setTextSize(TypedValue.COMPLEX_UNIT_PX,25f);
            GradientDrawable fill=new GradientDrawable();fill.setColor(UiColors.accent(light));fill.setCornerRadius(40);
            button.setBackground(fill);button.setPadding(30,0,30,0);
            button.setOnClickListener(v->{if(id==generation)buttonAction.run();});
            LinearLayout.LayoutParams buttonParams=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,62);
            buttonParams.leftMargin=16;nextCard.addView(button,buttonParams);
        }
        // The banner grows or shrinks with its text (the user, 2026-12-15), up to three body lines.
        bounds[3]=bounds[1]+fitHeight(nextCard,bounds[2]-bounds[0]);
        FrameLayout.LayoutParams pos=new FrameLayout.LayoutParams(bounds[2]-bounds[0],bounds[3]-bounds[1]);
        nextRoot.addView(nextCard,pos);
        // Swipe up closes the banner upwards (the user, 2026-12-15); the card follows the finger.
        nextCard.setOnTouchListener(new View.OnTouchListener(){
            float startY;
            @Override public boolean onTouch(View v,android.view.MotionEvent e){
                if(id!=generation)return false;
                switch(e.getActionMasked()){
                    case android.view.MotionEvent.ACTION_DOWN:startY=e.getRawY();return true;
                    case android.view.MotionEvent.ACTION_MOVE:v.setTranslationY(Math.min(0f,e.getRawY()-startY));return true;
                    case android.view.MotionEvent.ACTION_UP:
                        if(e.getRawY()-startY< -40f){exit(id);return true;}
                        v.animate().translationY(0).setDuration(160).start();return true;
                    case android.view.MotionEvent.ACTION_CANCEL:v.animate().translationY(0).setDuration(160).start();return true;
                    default:return true;
                }
            }
        });
        root=nextRoot;card=nextCard;
        try{
            // Banner-sized touchable window (button and swipe); the rest of the panel stays usable.
            STACK.remove(this);
            // K8 1.0.61: keep tall 2-3 line stacked notices strictly above the 94 px bottom bar (y=626..720).
            int maxBottom=requested.panelHeight<=635?622:710;
            while(STACK.size()>=MAX_STACK || (!STACK.isEmpty() && nextStackY(bounds[1])+pos.height>maxBottom))STACK.get(0).clear();
            stackTop=bounds[1];stackHeight=pos.height;
            boolean attached=windows.attachTouchable(nextRoot,1280+bounds[0],nextStackY(bounds[1]),pos.width,pos.height);
            if(!attached){clear();return false;}
            STACK.add(this);
            nextCard.setTranslationY(-(pos.height+8));
            nextCard.animate().translationY(0).setDuration(240).withEndAction(()->{
                if(id==generation && card==nextCard)nextCard.invalidate();
            }).start();
            ui.postDelayed(()->{if(id==generation && !visible)unavailable();},READY_MS);
            final long display=actionable?ACTION_DISPLAY_MS:DISPLAY_MS;
            timerColor=UiColors.timer(requested.light);timerRadius=requested.rounded?CORNER:0;timerLength=display;timerStart=android.os.SystemClock.elapsedRealtime();
            ui.postDelayed(()->{if(id==generation && visible)exit(id);},display);
            return true;
        }catch(RuntimeException | LinkageError failure){clear();return false;}
    }
    /** Bar color for the time-left bar on every banner. */
    static int timerColor(boolean light){return UiColors.timer(light);}
    /**
     * Draws the shrinking time-left bar along the bottom of a banner card and keeps it moving.
     * Shared by every banner that closes on its own (the user 2026-12-16: all banners show it).
     */
    static void drawTimer(View card,Canvas canvas,Paint paint,long started,long length,int color,int radius){
        if(started<=0 || length<=0)return;
        float left=1f-(float)(android.os.SystemClock.elapsedRealtime()-started)/length;
        if(left<=0f)return;
        int w=card.getWidth(),h=card.getHeight();
        int save=canvas.save();
        if(radius>0){
            android.graphics.Path edge=new android.graphics.Path();
            edge.addRoundRect(new android.graphics.RectF(0,0,w,h),radius,radius,android.graphics.Path.Direction.CW);
            canvas.clipPath(edge);
        }
        paint.setColor(color);
        canvas.drawRect(0,h-6,w*Math.min(1f,left),h,paint);
        canvas.restoreToCount(save);
        card.postInvalidateDelayed(33);
    }
    /** Banner bounds in the 640x720 right area: top of the panel, left of the climate rail. */
    static int[] bannerGeometry(Layout requested){
        return bannerGeometry(requested,false);
    }
    static int[] bannerGeometry(Layout requested,boolean pinTop){
        int[] panel=panelGeometry(640,720,requested.railWidth,requested.panelHeight,requested.rounded);
        if(panel==null)return null;
        // K8 1.0.60: clear the 0..94 px top bar on Home (clock sits at y=26..64).
        // K8 1.0.80: AA/CarPlay popups (pinTop) and any banner over Navi/CarPlay/AA (overNavi)
        // sit flush at the top (y=12) per user request ("안드로이드 오토나 애플 카플레이 팝업 창 뜨는 거는 위로 좀 붙여 줄래?").
        int x=requested.rounded?24:12;
        int y=(pinTop || overNavi)?12:(requested.rounded?95:88);
        return new int[]{x,y,640-requested.railWidth-x,y+BANNER_HEIGHT};
    }
    static final int BANNER_HEIGHT=156;
    /** K8: AirCleaningNotice.panelGeometry inlined (that class is not ported); also accepts the 94 px home rail. */
    static int[] panelGeometry(int hostWidth,int hostHeight,int railWidth,int height,boolean rounded){
        if(hostWidth!=640 || hostHeight!=720 || (railWidth!=0 && railWidth!=76 && railWidth!=94)
                || (height!=635 && height!=720))return null;
        int padding=rounded?12:0;
        return new int[]{padding,padding,hostWidth-railWidth-padding,height-padding};
    }
    /**
     * One corner radius for every window this mod draws: widget, banners, call banner,
     * voice bubble (the user, 2026-12-16). The user picks the style: ccNC 10px or Pleos 24px.
     */
    static volatile int CORNER=10;
    /** Applies the chosen style; true when it changed (callers redraw). */
    static boolean style(String name){
        int next="pleos".equals(name)?24:10;
        if(next==CORNER)return false;
        CORNER=next;return true;
    }
    /** The split widget keeps its own shape now that notices have their own look (the user 2026-12-18). */
    static volatile int WIDGET_CORNER=10;
    static boolean widgetStyle(String name){
        int next="pleos".equals(name)?24:10;
        if(next==WIDGET_CORNER)return false;
        WIDGET_CORNER=next;return true;
    }
    static final int MIN_BANNER_HEIGHT=112,MAX_BANNER_HEIGHT=260;
    /** Height that fits the card's content at this width; the fixed height when it cannot be measured. */
    static int fitHeight(View card,int width){
        try{
            card.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
            int h=card.getMeasuredHeight();
            if(h<=0)return BANNER_HEIGHT;
            return Math.max(MIN_BANNER_HEIGHT,Math.min(MAX_BANNER_HEIGHT,h));
        }catch(RuntimeException | LinkageError e){return BANNER_HEIGHT;}
    }
    /** Design C content for the air notices drawn in other hosts: icon, small heading, text. */
    static void fillBanner(LinearLayout card,View icon,String heading,String message,boolean light,boolean rounded){
        Context c=card.getContext();
        card.setOrientation(LinearLayout.HORIZONTAL);card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(26,20,26,26);
        GradientDrawable bg=new GradientDrawable();UiColors.card(bg,light);bg.setCornerRadius(rounded?CORNER:0);card.setBackground(bg);
        card.addView(icon,new LinearLayout.LayoutParams(52,52));
        LinearLayout column=new LinearLayout(c);column.setOrientation(LinearLayout.VERTICAL);column.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams columnParams=new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f);
        columnParams.leftMargin=22;card.addView(column,columnParams);
        TextView title=new TextView(c);title.setText(heading);title.setGravity(Gravity.LEFT);title.setSingleLine(true);
        title.setTextColor(UiColors.sub(light));title.setTextSize(TypedValue.COMPLEX_UNIT_PX,23f);
        column.addView(title,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView body=new TextView(c);body.setText(message);body.setGravity(Gravity.LEFT);body.setMaxLines(3);body.setEllipsize(android.text.TextUtils.TruncateAt.END);
        body.setTextColor(UiColors.text(light));body.setTextSize(TypedValue.COMPLEX_UNIT_PX,29f);
        try{body.setTypeface(Typeface.createFromFile("/system/fonts/Mobis-Regular.ttf"));}
        catch(RuntimeException unavailable){body.setTypeface(Typeface.create("devicedefault",Typeface.NORMAL));}
        LinearLayout.LayoutParams bodyParams=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin=4;column.addView(body,bodyParams);
    }
    private void confirm(long id){
        if(id!=generation || visible || root==null || card==null)return;
        Rect a=new Rect(),b=new Rect();
        if(!root.isAttachedToWindow() || !root.isShown() || !card.isAttachedToWindow()
                || card.getVisibility()!=View.VISIBLE || root.getAlpha()<.99f || card.getAlpha()<.99f
                || Math.abs(card.getTranslationX())>1f || Math.abs(card.getTranslationY())>1f || !card.getGlobalVisibleRect(a)
                || !root.getGlobalVisibleRect(b) || !a.intersect(b)
                || a.right-a.left<card.getWidth()-1 || a.bottom-a.top<card.getHeight()-1)return;
        visible=true;
        try{listener.onVisible();}catch(RuntimeException ignored){}
    }
    /** Call whenever the source priority, window state or settings change. */
    void validate(boolean permitted,Layout current){
        if(root==null)return;
        // the user 2026-12-16: the split folding on voice start changed the panel geometry and wiped the CarPlay
        // Siri hint the moment it drew. A card is its own window, so a geometry change keeps it; only lost
        // permission (reverse camera, call) or a card that is no longer on screen closes it.
        if(!permitted || layout==null || current==null
                || (visible && (!root.isAttachedToWindow() || !root.isShown()))){clear();return;}
        layout=current;
    }
    void clear(){
        generation++;timerStart=0;FrameLayout old=root;LinearLayout oldCard=card;
        root=null;card=null;layout=null;listener=null;visible=false;renderQueued=false;
        if(oldCard!=null)try{oldCard.animate().cancel();}catch(RuntimeException ignored){}
        if(old!=null)try{windows.remove(old);}catch(RuntimeException | LinkageError ignored){}
        if(STACK.remove(this))restack();
    }
    private void unavailable(){Listener old=listener;clear();if(old!=null)try{old.onUnavailable();}catch(RuntimeException ignored){}}
    private void exit(final long id){
        final LinearLayout old=card;if(old==null || layout==null)return;
        old.animate().translationY(-(old.getHeight()+24)).setDuration(220).withEndAction(()->{
            if(generation==id && card==old)clear();
        }).start();
        ui.postDelayed(()->{if(generation==id && card==old)clear();},350);
    }
}
