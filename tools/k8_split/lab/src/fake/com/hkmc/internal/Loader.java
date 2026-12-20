package com.hkmc.internal;

/** Emulator lab stand-in for the K8 framework loader of automotive-service.jar. */
public class Loader {
    private ClassLoader mClassLoader;
    public Loader(ClassLoader cl) { mClassLoader = cl; }
    public Object getAutomotiveServiceJar(android.content.Context c) { return this; }
}
