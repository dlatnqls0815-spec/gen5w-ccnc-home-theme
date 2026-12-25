package kr.blackr.split.hook;

import static kr.blackr.split.hook.PanelEdgeHandle.*;

/** JVM test of the production clock and foreground decision. Run with -ea. */
public final class PanelTransitionTest {
    public static void main(String[] args) {
        assert resolvePhase(-1,false,false,false,0,0,0)==OFF;
        assert resolvePhase(-1,false,false,true,0,0,0)==SHOWN;
        assert resolvePhase(OFF,false,false,true,0,0,0)==OFF;
        assert resolvePhase(OFF,false,true,false,0,0,0)==SHOWN;
        assert shouldMaskButton(OFF,false,true,SHOWN);
        assert !shouldMaskButton(SHOWN,false,true,SHOWN);
        assert resolvePhase(OFF,true,true,false,0,0,0)==OFF;
        assert shouldMaskButton(OFF,true,true,OFF);
        assert resolvePhase(ENTER,true,true,true,0,0,160)==OFF;
        assert resolvePhase(PREPARE,false,false,false,0,0,0)==PREPARE;
        assert alphaAt(PREPARE,80,0,1)==0f;
        assert resolvePhase(ENTER,false,false,false,900,80,160)==ENTER;
        assert resolvePhase(ENTER,false,false,false,1000,1200,160)==OFF;
        assert resolvePhase(HOLD,false,false,false,1500,500,550)==HOLD;
        assert resolvePhase(HOLD,false,false,false,1500,550,550)==OFF;
        assert resolvePhase(LEAVE,false,false,false,1500,169,170)==LEAVE;
        assert resolvePhase(LEAVE,false,false,true,0,170,170)==OFF;
        assert alphaAt(ENTER,-1,160,0)==0f;
        assert alphaAt(ENTER,0,0,0)==1f;
        assert alphaAt(LEAVE,0,0,1)==0f;
        assert alphaAt(ENTER,10000,160,0)==1f;
        assert alphaAt(LEAVE,10000,170,1)==0f;
        // Every possible interrupt time and late receiver, including partial entry.
        for(int i=0;i<=160;i++){
            float held=alphaAt(ENTER,i,160,0);
            float remaining=1f-i/160f;
            assert held==1f-remaining*remaining;
            assert alphaAt(HOLD,549,550,held)==held;
            assert alphaAt(HOLD,550,550,held)==0f;
            for(int j=0;j<=170;j++){
                float left=1f-j/170f;
                assert alphaAt(LEAVE,j,170,held)==held*left*left;
                assert alphaAt(SHOWN,j,0,0)==1f;
                assert alphaAt(OFF,j,0,1)==0f;
            }
        }
        System.out.println("K8_TRANSITION_OK 27531 entry/exit pairs");
    }
}
