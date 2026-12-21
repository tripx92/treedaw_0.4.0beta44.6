// Только для проверки JNI-библиотеки без Kotlin: те же имена и подписи, что у `object Native` (экземплярные external-методы).
package com.minidaw.app;
public class Native {
    public native boolean nativeStart(boolean input);
    public native void nativeStop();
    public native int nativeXRuns();
    public native void nativePerf(float[] o);
    public native int nativeSetBufferMode(int mode);
    public native boolean paramSet(int scope, int obj, int idx, float v);
    public native String paramFormat(int scope, int idx, float v);
}
