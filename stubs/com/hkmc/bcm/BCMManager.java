package com.hkmc.bcm;

import android.content.Context;

/** Compile-only stub of the firmware class (automotive.odex). Only read-only calls are listed. */
public class BCMManager {
    public BCMManager(Context context) { throw new RuntimeException("stub"); }
    public void addDoorListener(BCMDoorListener listener) { throw new RuntimeException("stub"); }
    public void removeDoorListener(BCMDoorListener listener) { throw new RuntimeException("stub"); }
    public void addLampListener(BCMLampListener listener) { throw new RuntimeException("stub"); }
    public void removeLampListener(BCMLampListener listener) { throw new RuntimeException("stub"); }
    public void addParkBrakeListener(BCMParkBrakeListener listener) { throw new RuntimeException("stub"); }
    public void removeParkBrakeListener(BCMParkBrakeListener listener) { throw new RuntimeException("stub"); }
    public void addWindowListener(BCMWindowListener listener) { throw new RuntimeException("stub"); }
    public void removeWindowListener(BCMWindowListener listener) { throw new RuntimeException("stub"); }
    public int getDrvWdwOpenState() { throw new RuntimeException("stub"); }
    public int getAstWdwOpenState() { throw new RuntimeException("stub"); }
    public int getRLWdwOpenState() { throw new RuntimeException("stub"); }
    public int getRRWdwOpenState() { throw new RuntimeException("stub"); }
    public int getSunRoofOpnSta() { throw new RuntimeException("stub"); }
    public int getTrunkStatus() { throw new RuntimeException("stub"); }
    public int getEpbStatus() { throw new RuntimeException("stub"); }
    public int getBrakeNotchStatus() { throw new RuntimeException("stub"); }
}
