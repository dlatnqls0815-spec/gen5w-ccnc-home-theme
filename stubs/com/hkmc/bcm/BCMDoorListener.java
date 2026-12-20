package com.hkmc.bcm;

public class BCMDoorListener {
    public BCMDoorListener() { throw new RuntimeException("stub"); }
    public void onDoorStateChanged(int which, int state) { }
    public void onDoorStateChanged(int which, boolean opened) { }
    public void onHoodStatusChanged(int state) { }
    public void onHoodStatusChanged(boolean opened) { }
    public void onDoorLockChanged(int which, boolean locked) { }
    public void onDoorLockStateChanged(int state) { }
    public void onDoorLockStateChanged(boolean locked) { }
}
