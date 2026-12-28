package com.mobis.splitscreen.right.a;

import com.mobis.splitscreen.right.r.i;
import hmgapi.hook.Bridge;

/** Emulator lab only: stock SplitScreenViewErgoSeat.aa() = set the mode text, then RightSideOsd.show(). */
public class d {
    public int mSeatPosition;
    public final i osd = new i();
    public void aa() {
        Bridge.before("com.mobis.splitscreen.right", d.class, "aa", this);
        osd.show(0, 5000);
        Bridge.after("com.mobis.splitscreen.right", d.class, "aa", this, null);
    }
}
