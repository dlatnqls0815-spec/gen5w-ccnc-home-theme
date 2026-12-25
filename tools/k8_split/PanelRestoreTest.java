import kr.blackr.split.hook.PanelRestore;

public class PanelRestoreTest {
    public static void main(String[] args) {
        PanelRestore r=new PanelRestore();
        assert !r.sample(0,0,true,false);
        r.begin(true,true);
        assert !r.sample(5000,0,false,false) && r.saved();
        assert !r.sample(5100,0,true,false);
        assert !r.sample(6700,0,true,true); // incoming call
        assert !r.sample(7000,0,true,false);
        assert !r.sample(8499,0,true,false);
        assert r.sample(8500,0,true,false);
        assert !r.sample(9000,0,true,false);
        assert !r.sample(10000,1,true,false);
        assert r.camera(10100,10099,true,true);
        assert !r.sample(13000,0,true,false);
        assert r.saved();
        assert !r.camera(13000,9000,true,false) && r.blocked();
        assert r.camera(13000,12999,false,false);
        assert !r.camera(13500,13499,true,false) && !r.blocked();
        assert !r.sample(14000,0,true,false);
        assert r.sample(15500,0,true,false);
        assert !r.sample(15700,1,true,false);
        assert !r.sample(16000,0,true,false) && !r.saved();
        assert !r.sample(20000,0,true,false);
        PanelRestore manual=new PanelRestore();
        manual.begin(true,true);
        manual.sample(0,1,false,false);
        manual.sample(20,0,true,false);
        assert !manual.sample(2000,0,true,false) && !manual.saved();
        for(boolean boot:new boolean[]{true,false}){
            PanelRestore closed=new PanelRestore();
            closed.begin(boot,!boot);
            assert !closed.sample(100,0,true,false);
            assert !closed.sample(5000,0,true,false);
        }
        PanelRestore once=new PanelRestore();
        once.begin(true,true);
        once.sample(0,0,true,false);
        assert once.sample(1500,0,true,false);
        assert !once.sample(5600,0,true,false) && !once.saved();
        assert !once.sample(10000,0,true,false);
        for(boolean open:new boolean[]{false,true}){
            PanelRestore m=new PanelRestore();
            m.begin(false,open);
            m.sample(0,open?1:0,true,false);
            assert m.manager("com.nemesis.manager") && m.blocked();
            assert !m.manager(null) && !m.manager("com.android.systemui") && m.inManager();
            assert !m.sample(2500,0,true,false) && m.saved()==open;
            assert m.manager("com.mnsoft.navi") && !m.blocked();
            assert !m.sample(3000,0,true,false);
            assert m.sample(4500,0,true,false)==open;
        }
        // T12: OverlayCoordinator safety_blocked (rearview/AVM/screen-off) must always block restore.
        PanelRestore safe=new PanelRestore();
        safe.begin(true,true);
        assert safe.safety(true) && safe.blocked();
        assert !safe.sample(2000,0,true,false) && safe.saved();
        assert !safe.safety(false) && !safe.blocked();
        assert !safe.sample(2100,0,true,false);
        assert safe.sample(3600,0,true,false);
        System.out.println("K8_RESTORE_OK");
    }
}
