package kr.blackr.split.hook;

/** Called only on the UI thread. Temporary overlays never overwrite a user's choice. */
public final class PanelRestore {
    private boolean started, pending, wasOpen, safety, camera, topCamera, manager;
    private long readySince=-1, cameraAt=-1, settleUntil;
    private int previous=-1;

    public void begin(boolean newBoot,boolean saved) {
        if(started)return;
        started=true;pending=newBoot && saved;wasOpen=saved;
    }
    public boolean safety(boolean blocked) {
        if(blocked==safety)return blocked();
        safety=blocked;
        if(safety)interrupt();
        return blocked();
    }
    public boolean camera(long now,long at,boolean known,boolean visible) {
        if(at<=cameraAt || at>now || now-at>1800)return false;
        cameraAt=at;
        if(known)camera=visible;
        if(camera)interrupt();
        return blocked();
    }
    public void foreground(boolean isCamera,boolean known){
        if(known)topCamera=isCamera;
        if(topCamera)interrupt();
    }
    private void interrupt(){
        if(started && wasOpen)pending=true;
        readySince=-1;previous=-1;
    }
    public boolean manager(String pkg){
        if(pkg==null || "com.android.systemui".equals(pkg))return false;
        boolean next="com.nemesis.manager".equals(pkg);
        if(next==manager)return false;
        manager=next;
        if(manager)interrupt();
        return true;
    }
    public boolean inManager(){return manager;}
    public boolean blocked(){return safety || camera || topCamera || manager;}
    public void close(){
        pending=false;wasOpen=false;previous=0;readySince=-1;settleUntil=0;
    }
    public boolean saved(){return wasOpen;}
    public boolean pending(){return pending;}
    public boolean sample(long now,int state,boolean map,boolean priority){
        if(!started || blocked() || priority || state<0 || state>1){
            readySince=-1;return false;
        }
        if(previous==1 && state==0 && (map || pending))close();
        previous=state;
        if(!map){readySince=-1;return false;}
        if(state==1){pending=false;wasOpen=true;settleUntil=0;return false;}
        if(!pending){
            if(now>=settleUntil)wasOpen=false;
            return false;
        }
        if(readySince<0)readySince=now;
        if(now-readySince<1500)return false;
        pending=false;settleUntil=now+4000;
        return true;
    }
}
