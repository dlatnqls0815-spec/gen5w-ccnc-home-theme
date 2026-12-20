package kr.blackr.split;

import android.app.Activity;
import android.content.ClipData;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import kr.blackr.split.addons.AddonDiscovery;
import kr.blackr.split.core.WidgetRegistry;

/**
 * K8 settings for the split-panel widgets (replaces upstream 1.0.3 screen).
 * Left: simple on/off options. Right: "사용 중" list in screen order, with the built-in media and
 * heat/vent pages placed like any widget. No bottom-bar option (the K8 home draws its own bar).
 */
public final class SettingsActivity extends Activity {
    private static final int BG=0xff0e1317, CARD=0xff182027, ROW=0xff202a32, LINE=0xff2b3640,
            TEXT=0xfff1f5f7, MUTED=0xff8e9ba6, ACCENT=0xff3cc4b1, ACCENT_DARK=0xff1d5d56, OFF=0xff47525c;
    private SharedPreferences prefs;
    private WidgetRegistry registry;
    private LinearLayout available, active, body;
    private TextView activeCount;

    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private GradientDrawable round(int color,float radius){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;}
    private TextView text(String value,float sp,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(sp);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;
    }

    /** Large pill switch: easy to hit while parked, and reads clearly as on/off. */
    private final class Toggle extends View {
        boolean on;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);final RectF box=new RectF();
        Toggle(boolean on){super(SettingsActivity.this);this.on=on;setClickable(true);}
        @Override protected void onDraw(Canvas c){
            float h=getHeight(),w=getWidth();box.set(0,0,w,h);
            paint.setColor(on?ACCENT:OFF);c.drawRoundRect(box,h/2,h/2,paint);
            paint.setColor(0xffffffff);float r=h/2-dp(4);c.drawCircle(on?w-h/2:h/2,h/2,r,paint);
        }
    }

    /** Chevron drawn by hand: the car font has only tiny ▲▼ glyphs. */
    private final class Arrow extends View {
        final boolean up;final boolean usable;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);final android.graphics.Path path=new android.graphics.Path();
        Arrow(boolean up,boolean usable){super(SettingsActivity.this);this.up=up;this.usable=usable;
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(3.5f));paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);}
        @Override protected void onDraw(Canvas c){
            float x=getWidth()/2f,y=getHeight()/2f,w=dp(9),h=dp(5);
            paint.setColor(usable?TEXT:0xff46525b);path.reset();
            if(up){path.moveTo(x-w,y+h);path.lineTo(x,y-h);path.lineTo(x+w,y+h);}
            else{path.moveTo(x-w,y-h);path.lineTo(x,y+h);path.lineTo(x+w,y-h);}
            c.drawPath(path,paint);
        }
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("split-widgets",MODE_PRIVATE);
        BuiltinDefaults.ensure(prefs);
        List<WidgetRegistry.Widget> widgets=new ArrayList<WidgetRegistry.Widget>();
        widgets.add(new WidgetRegistry.Widget(BuiltinDefaults.MEDIA,"미디어"));
        widgets.add(new WidgetRegistry.Widget(BuiltinDefaults.CLIMATE,"열선 · 통풍"));
        for(AddonDiscovery.Addon addon:AddonDiscovery.find(this)){
            if(BuiltinDefaults.isBuiltin(addon.key()))continue;
            try{widgets.add(new WidgetRegistry.Widget(addon.key(),addon.title));}catch(IllegalArgumentException ignored){}
        }
        Set<String> enabled=prefs.getStringSet("enabled",new HashSet<String>());
        registry=new WidgetRegistry(widgets,BuiltinDefaults.split(prefs.getString("order","")),enabled);

        LinearLayout page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);page.setPadding(dp(28),dp(14),dp(28),dp(16));

        // Header: title, one-line explanation, master switch.
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles=new LinearLayout(this);titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(text("분할화면 위젯",28,TEXT,true));
        titles.addView(text("지도 오른쪽에 표시할 위젯을 고르세요. 변경 내용은 자동으로 저장돼요.",15,MUTED,false));
        header.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
        final LinearLayout master=new LinearLayout(this);master.setGravity(Gravity.CENTER_VERTICAL);
        master.setPadding(dp(22),dp(10),dp(18),dp(10));master.setBackground(round(CARD,16));
        final TextView masterLabel=text("",19,TEXT,true);
        master.addView(masterLabel,new LinearLayout.LayoutParams(-2,-2));
        final Toggle masterToggle=new Toggle(prefs.getBoolean("panel-active",true));
        LinearLayout.LayoutParams mt=new LinearLayout.LayoutParams(dp(76),dp(42));mt.leftMargin=dp(16);
        master.addView(masterToggle,mt);
        header.addView(master,new LinearLayout.LayoutParams(-2,-2));
        page.addView(header);

        body=new LinearLayout(this);
        LinearLayout.LayoutParams bodyAt=new LinearLayout.LayoutParams(-1,0,1);bodyAt.topMargin=dp(12);
        page.addView(body,bodyAt);
        final Runnable masterSync=new Runnable(){public void run(){
            masterLabel.setText(masterToggle.on?"위젯 켜짐":"위젯 꺼짐");
            masterLabel.setTextColor(masterToggle.on?TEXT:MUTED);
            masterToggle.invalidate();
        }};
        View.OnClickListener masterClick=new View.OnClickListener(){public void onClick(View v){
            masterToggle.on=!masterToggle.on;prefs.edit().putBoolean("panel-active",masterToggle.on).apply();masterSync.run();
        }};
        master.setOnClickListener(masterClick);masterToggle.setOnClickListener(masterClick);masterSync.run();

        // Left card: options.
        LinearLayout options=new LinearLayout(this);options.setOrientation(LinearLayout.VERTICAL);
        options.setPadding(dp(20),dp(12),dp(20),dp(8));
        ScrollView optionScroll=new ScrollView(this);optionScroll.setBackground(round(CARD,18));optionScroll.addView(options);
        LinearLayout.LayoutParams left=new LinearLayout.LayoutParams(0,-1,40);left.rightMargin=dp(16);
        body.addView(optionScroll,left);
        options.addView(sectionTitle("화면 옵션"));
        switchRow(options,"둥근 모서리","위젯 테두리를 둥글게 표시해요","rounded-panel",true);
        switchRow(options,"순정 화면 버튼","오른쪽 위에 순정 화면으로 돌아가는 버튼을 표시해요","show-stock-button",true);
        choiceRow(options,"시계 모양","","clock-style",new String[]{"analog","digital"},new String[]{"아날로그","디지털"},"analog",false);
        choiceRow(options,"열선·통풍 버튼을 누르면","","climate-display",
                new String[]{"stock","popup","split"},new String[]{"순정 화면","팝업","분할화면"},"stock",true);

        // Right card: widget order.
        LinearLayout right=new LinearLayout(this);right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(20),dp(16),dp(20),dp(14));right.setBackground(round(CARD,18));
        body.addView(right,new LinearLayout.LayoutParams(0,-1,60));
        LinearLayout listHead=new LinearLayout(this);listHead.setGravity(Gravity.CENTER_VERTICAL);
        listHead.addView(sectionTitle("위젯 순서"),new LinearLayout.LayoutParams(0,-2,1));
        TextView hint=text("‘추가’를 누르고 화살표로 순서를 바꾸세요. 길게 눌러 옮겨도 돼요.",14,MUTED,false);
        listHead.addView(hint);right.addView(listHead);
        LinearLayout columns=new LinearLayout(this);
        LinearLayout.LayoutParams colsAt=new LinearLayout.LayoutParams(-1,0,1);colsAt.topMargin=dp(10);
        right.addView(columns,colsAt);
        available=column(columns,"추가 가능",false,null,45);
        activeCount=text("",14,ACCENT,true);
        active=column(columns,"사용 중 · 표시 순서",true,activeCount,55);
        setContentView(page);
        render();
    }

    private TextView sectionTitle(String value){TextView t=text(value,20,TEXT,true);t.setPadding(0,0,0,dp(6));return t;}

    private LinearLayout optionRow(LinearLayout parent,String title,String desc){
        View line=new View(this);line.setBackgroundColor(LINE);parent.addView(line,new LinearLayout.LayoutParams(-1,1));
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dp(60));
        row.setPadding(0,dp(5),0,dp(5));
        LinearLayout texts=new LinearLayout(this);texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(title,18,TEXT,true));
        TextView d=text(desc,14,MUTED,false);d.setPadding(0,dp(2),dp(10),0);if(!desc.isEmpty())texts.addView(d);
        row.addView(texts,new LinearLayout.LayoutParams(0,-2,1));
        parent.addView(row);return row;
    }

    private void switchRow(LinearLayout parent,String title,String desc,final String key,boolean fallback){
        final LinearLayout row=optionRow(parent,title,desc);
        final Toggle toggle=new Toggle(prefs.getBoolean(key,fallback));
        row.addView(toggle,new LinearLayout.LayoutParams(dp(72),dp(40)));
        View.OnClickListener click=new View.OnClickListener(){public void onClick(View v){
            toggle.on=!toggle.on;toggle.invalidate();prefs.edit().putBoolean(key,toggle.on).apply();
        }};
        row.setOnClickListener(click);toggle.setOnClickListener(click);
    }

    private void choiceRow(LinearLayout parent,String title,String desc,final String key,final String[] values,String[] labels,String fallback,boolean stacked){
        LinearLayout row=optionRow(parent,title,desc);
        if(stacked){row.setOrientation(LinearLayout.VERTICAL);row.setGravity(Gravity.LEFT);row.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(-1,-2));}
        final LinearLayout seg=new LinearLayout(this);seg.setBackground(round(ROW,12));seg.setPadding(dp(4),dp(4),dp(4),dp(4));
        String saved=prefs.getString(key,fallback);
        boolean known=false;for(String v:values)if(v.equals(saved))known=true;
        if(!known)saved=fallback;
        for(int i=0;i<values.length;i++){
            final String value=values[i];
            TextView b=text(labels[i],16,TEXT,true);b.setGravity(Gravity.CENTER);b.setTag(value);
            b.setPadding(dp(14),0,dp(14),0);b.setMinWidth(dp(78));
            seg.addView(b,new LinearLayout.LayoutParams(-2,dp(44)));
            b.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
                prefs.edit().putString(key,value).apply();paint(seg,value);
            }});
        }
        paint(seg,saved);
        if(stacked){LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(-1,-2);at.topMargin=dp(10);row.addView(seg,at);
            for(int i=0;i<seg.getChildCount();i++)seg.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(0,dp(44),1));}
        else row.addView(seg);
    }

    private void paint(LinearLayout seg,String value){
        for(int i=0;i<seg.getChildCount();i++){
            TextView b=(TextView)seg.getChildAt(i);boolean on=value.equals(b.getTag());
            b.setBackground(on?round(ACCENT,9):null);b.setTextColor(on?0xff06201c:MUTED);
        }
    }

    private LinearLayout column(LinearLayout parent,String heading,final boolean enabled,TextView badge,int weight){
        LinearLayout col=new LinearLayout(this);col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12),dp(12),dp(12),dp(8));
        GradientDrawable box=round(enabled?0xff15302d:0xff131a20,14);box.setStroke(dp(1),enabled?ACCENT_DARK:LINE);col.setBackground(box);
        LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(0,-1,weight);
        if(enabled)at.leftMargin=dp(12);
        parent.addView(col,at);
        LinearLayout head=new LinearLayout(this);head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h=text(heading,16,enabled?ACCENT:MUTED,true);h.setSingleLine(true);h.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(h,new LinearLayout.LayoutParams(0,-2,1));
        if(badge!=null)head.addView(badge);
        col.addView(head);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        LinearLayout rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);rows.setPadding(0,dp(8),0,0);
        scroll.addView(rows);col.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        // Long-press drag still works for people who prefer it.
        rows.setOnDragListener(new View.OnDragListener(){public boolean onDrag(View v,DragEvent e){
            switch(e.getAction()){
                case DragEvent.ACTION_DRAG_STARTED:return e.getLocalState() instanceof String;
                case DragEvent.ACTION_DROP:
                    if(!(e.getLocalState() instanceof String))return false;
                    String id=(String)e.getLocalState();LinearLayout target=(LinearLayout)v;
                    int position=0;
                    for(int i=0;i<target.getChildCount();i++){
                        View child=target.getChildAt(i);if(!(child.getTag() instanceof String))continue;
                        if(e.getY()<child.getTop()+child.getHeight()/2f)break;
                        if(!id.equals(child.getTag()))position++;
                    }
                    try{registry.moveToGroup(id,enabled,position);save();render();return true;}
                    catch(IllegalArgumentException ignored){return false;}
                default:return true;
            }
        }});
        return rows;
    }

    private void render(){
        available.removeAllViews();active.removeAllViews();
        List<WidgetRegistry.Widget> on=registry.active();
        List<WidgetRegistry.Widget> all=registry.all();
        int number=0;
        for(int i=0;i<on.size();i++)active.addView(row(on.get(i),true,++number,i,on.size()));
        for(WidgetRegistry.Widget w:all)if(!registry.isEnabled(w.id))available.addView(row(w,false,0,0,0));
        if(on.isEmpty())active.addView(empty("위젯을 추가하면 여기에 보여요"));
        if(available.getChildCount()==0)available.addView(empty("모두 사용 중이에요"));
        activeCount.setText(on.size()+"개");
    }

    private TextView empty(String value){
        TextView t=text(value,15,MUTED,false);t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(72)));return t;
    }

    private View row(final WidgetRegistry.Widget widget,final boolean enabled,int number,final int index,final int count){
        final LinearLayout row=new LinearLayout(this);row.setTag(widget.id);row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(round(ROW,12));row.setPadding(dp(12),0,dp(8),0);
        LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(-1,dp(52));at.bottomMargin=dp(5);row.setLayoutParams(at);
        if(enabled){
            TextView n=text(String.valueOf(number),16,0xff06201c,true);n.setGravity(Gravity.CENTER);
            GradientDrawable dot=new GradientDrawable();dot.setShape(GradientDrawable.OVAL);dot.setColor(ACCENT);n.setBackground(dot);
            LinearLayout.LayoutParams na=new LinearLayout.LayoutParams(dp(32),dp(32));na.rightMargin=dp(12);row.addView(n,na);
        }

        TextView name=text(widget.title,18,TEXT,true);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);

        row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        View.OnLongClickListener drag=new View.OnLongClickListener(){public boolean onLongClick(View v){
            return row.startDrag(ClipData.newPlainText("widget",widget.id),new View.DragShadowBuilder(row),widget.id,0);
        }};
        row.setOnLongClickListener(drag);
        if(enabled){
            row.addView(small(true,index>0,new Runnable(){public void run(){moveActive(widget.id,index-1);}}));
            row.addView(small(false,index<count-1,new Runnable(){public void run(){moveActive(widget.id,index+1);}}));
            row.addView(action("빼기",false,new Runnable(){public void run(){registry.setEnabled(widget.id,false);save();render();}}));
        }else{
            row.addView(action("추가",true,new Runnable(){public void run(){registry.moveToGroup(widget.id,true,Integer.MAX_VALUE);save();render();}}));
        }
        return row;
    }

    private void moveActive(String id,int position){registry.moveToGroup(id,true,position);save();render();}

    private View small(boolean up,boolean usable,final Runnable run){
        Arrow b=new Arrow(up,usable);
        b.setBackground(round(usable?0xff2c3943:0xff1c252c,10));
        LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(dp(50),dp(46));at.leftMargin=dp(6);b.setLayoutParams(at);
        b.setEnabled(usable);if(usable)b.setOnClickListener(new View.OnClickListener(){public void onClick(View v){run.run();}});
        b.setContentDescription(up?"위로":"아래로");
        return b;
    }

    private TextView action(String label,boolean primary,final Runnable run){
        TextView b=text(label,16,primary?0xff06201c:TEXT,true);b.setGravity(Gravity.CENTER);
        b.setBackground(round(primary?ACCENT:0xff3a4650,10));
        LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(dp(72),dp(46));at.leftMargin=dp(8);b.setLayoutParams(at);
        b.setOnClickListener(new View.OnClickListener(){public void onClick(View v){run.run();}});
        return b;
    }

    private void save(){
        StringBuilder order=new StringBuilder();
        List<String> saved=registry.savedOrder();
        for(String id:saved){if(order.length()>0)order.append(',');order.append(id);}
        Set<String> enabled=new HashSet<String>(registry.savedEnabled());
        // Keep unavailable widgets for a later reinstall.
        for(String id:BuiltinDefaults.split(prefs.getString("order","")))
            if(!id.isEmpty()&&!saved.contains(id)){order.append(order.length()>0?",":"").append(id);}
        Set<String> previous=prefs.getStringSet("enabled",new HashSet<String>());
        for(String id:previous)if(!saved.contains(id))enabled.add(id);
        prefs.edit().putString("order",order.toString()).putStringSet("enabled",enabled)
            .putBoolean(MediaOptions.PAGE,enabled.contains(BuiltinDefaults.MEDIA))
            .putBoolean("climate-page",enabled.contains(BuiltinDefaults.CLIMATE)).apply();
    }
}
