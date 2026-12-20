// K8: copied from neev-c5g/new-gen-theme-for-5w 1.3.22 split/hook with the author's permission (2026-12-18).
package kr.blackr.split.hook;

import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.ResultReceiver;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Arrays;

/** UID-gated, expiring event receiver. Binder work and reply send never run on the UI thread. */
final class BluetoothNoticeHost extends ResultReceiver {
    interface Evidence { State snapshot(); }
    static final class State {
        final boolean permitted; final BluetoothConnectionNotice.Layout layout;
        State(boolean permitted,BluetoothConnectionNotice.Layout layout){this.permitted=permitted;this.layout=layout;}
    }
    private final int senderUid,airSenderUid;
    private final Handler ui,worker;
    private final Evidence evidence;
    private final BluetoothConnectionNotice notice;
    private final ArrayList<byte[]> seen=new ArrayList<byte[]>();
    private final ArrayList<byte[]> cancelled=new ArrayList<byte[]>();
    private byte[] activeNonce;
    private ResultReceiver activeReply;
    private long activeGeneration;
    private BluetoothConnectionNotice.Layout activeLayout;
    private boolean answered;

    BluetoothNoticeHost(int senderUid,Handler ui,Handler worker,Evidence evidence,BluetoothConnectionNotice notice){
        this(senderUid,-1,ui,worker,evidence,notice);
    }
    /** Air delivery is opt-in; its provider must verify the exact originating process. */
    BluetoothNoticeHost(int senderUid,int airSenderUid,Handler ui,Handler worker,Evidence evidence,BluetoothConnectionNotice notice){
        super(null);
        if(senderUid<0 || ui==null || worker==null || evidence==null || notice==null)throw new IllegalArgumentException();
        this.senderUid=senderUid;this.airSenderUid=airSenderUid;this.ui=ui;this.worker=worker;this.evidence=evidence;this.notice=notice;
    }
    @Override protected void onReceiveResult(int code,Bundle data){
        receive(code,data,false);
    }
    /** Different Binder capability from the Bluetooth endpoint, even for a shared UID. */
    ResultReceiver airEndpoint(){
        if(airSenderUid<0)return null;
        return new ResultReceiver(null){@Override protected void onReceiveResult(int code,Bundle data){receive(code,data,true);}};
    }
    private void receive(int code,Bundle data,boolean airSource){
        // This receiver was created with a null Handler: identity is still the
        // remote Binder caller here, before anything is posted to the UI thread.
        final int callerUid=Binder.getCallingUid();
        if(callerUid!=(airSource?airSenderUid:senderUid) || data==null)return;
        try {
            byte[] raw=data.getByteArray("nonce");if(raw==null || raw.length!=16)return;
            final byte[] nonce=raw.clone();
            if(code==2){
                synchronized(this){remember(cancelled,nonce);}
                ui.post(()->cancel(nonce));return;
            }
            if(code!=1)return;
            Object replyValue=data.getParcelable("reply");if(!(replyValue instanceof ResultReceiver))return;
            final ResultReceiver reply=(ResultReceiver)replyValue;
            final BluetoothNoticeEvent event=airSource?null:BluetoothNoticeEvent.parse(data.getString("event"));
            final AirCirculationEvent air=airSource?AirCirculationEvent.parse(data.getString("event")):null;
            final long expires=data.getLong("expires",0),now=SystemClock.elapsedRealtime();
            if((event==null && air==null)
                    || expires<=now || expires-now>2000){send(reply,0,nonce,0);return;}
            synchronized(this){
                if(contains(cancelled,nonce) || contains(seen,nonce)){send(reply,0,nonce,0);return;}
                remember(seen,nonce);
            }
            ui.post(()->start(nonce,reply,event,air,expires));
        }catch(RuntimeException | LinkageError ignored){}
    }
    private void start(final byte[] nonce,final ResultReceiver reply,BluetoothNoticeEvent event,AirCirculationEvent air,final long expiry){
        synchronized(this){if(contains(cancelled,nonce)){send(reply,0,nonce,0);return;}}
        long now=SystemClock.elapsedRealtime();State state=snapshot();
        if(now>=expiry || state==null || !state.permitted || state.layout==null || !state.layout.valid()){
            send(reply,0,nonce,0);return;
        }
        if(activeNonce!=null && !answered)fail();else clear();
        final long generation=++activeGeneration;
        activeNonce=nonce;activeReply=reply;activeLayout=state.layout;answered=false;
        BluetoothConnectionNotice.Listener listener=new BluetoothConnectionNotice.Listener(){
            @Override public void onVisible(){
                if(generation!=activeGeneration || activeNonce==null || answered)return;
                State current=snapshot();
                if(SystemClock.elapsedRealtime()>=expiry || current==null || !current.permitted || current.layout==null){fail();return;}
                notice.validate(true,current.layout);
                // Layout can change while the card animates. Never acknowledge
                // a card which validate just removed.
                if(!state.layout.same(current.layout)){fail();return;}
                answered=true;send(reply,1,nonce,expiry);
            }
            @Override public void onUnavailable(){if(generation==activeGeneration)fail();}
        };
        boolean shown=air!=null?notice.showAir(true,state.layout,air,listener)
                :notice.show(true,state.layout,event.kind,event.connected,listener);
        if(!shown){fail();return;}
        ui.postDelayed(()->{if(generation==activeGeneration && !answered)fail();},Math.max(0,expiry-now));
    }
    /** Called on UI thread when phone/voice/reverse, settings or geometry may change. */
    void validate(){
        if(activeNonce==null)return;
        State state=snapshot();
        if(state==null || !state.permitted || state.layout==null || !state.layout.valid()
                || activeLayout==null || !activeLayout.same(state.layout)){
            if(answered)clear();else fail();return;
        }
        notice.validate(true,state.layout);
    }
    void clear(){
        activeGeneration++;activeNonce=null;activeReply=null;activeLayout=null;answered=false;notice.clear();
    }
    private void cancel(byte[] nonce){if(activeNonce!=null && Arrays.equals(activeNonce,nonce))clear();}
    private void fail(){ResultReceiver reply=activeReply;byte[] nonce=activeNonce;boolean needsReply=!answered;clear();if(needsReply && reply!=null && nonce!=null)send(reply,0,nonce,0);}
    private State snapshot(){try{return evidence.snapshot();}catch(RuntimeException | LinkageError ignored){return null;}}
    private void send(final ResultReceiver reply,final int code,final byte[] nonce,final long expiry){
        if(reply==null || nonce==null)return;
        boolean queued=worker.post(()->{
            int result=code;
            if(result==1 && (expiry<=0 || SystemClock.elapsedRealtime()>=expiry))result=0;
            Bundle ack=new Bundle();ack.putByteArray("nonce",nonce.clone());
            try{reply.send(result,ack);}catch(RuntimeException | LinkageError ignored){result=0;}
            if(code==1 && result==0)ui.post(()->cancel(nonce));
        });
        // If the reply looper is shutting down, the sender must fall back and
        // an unacknowledged card must not linger beside the stock notification.
        if(!queued && code==1)ui.post(()->cancel(nonce));
    }
    private static boolean contains(ArrayList<byte[]> values,byte[] candidate){for(byte[] value:values)if(Arrays.equals(value,candidate))return true;return false;}
    private static void remember(ArrayList<byte[]> values,byte[] value){if(contains(values,value))return;if(values.size()>=32)values.remove(0);values.add(value.clone());}
}
