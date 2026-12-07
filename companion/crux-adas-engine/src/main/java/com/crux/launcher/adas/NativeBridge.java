package com.crux.launcher.adas;

import java.nio.ByteBuffer;

/**
 * JNI bridge to libcrux_adas_engine.so for ashmem/SharedMemory frame mapping,
 * model execution (NCNN/LiteRT hooks + self-contained C++ baseline), and libuvc ISOC.
 */
final class NativeBridge {
    private static final boolean LOADED;

    static {
        boolean ok = false;
        try {
            System.loadLibrary("crux_adas_engine");
            ok = true;
        } catch (Throwable ignored) {
        }
        LOADED = ok;
    }

    private NativeBridge() { }

    static boolean isLoaded() {
        return LOADED;
    }

    static native int nativeInit(int detFd, int laneFd, int frameW, int frameH, int channels);

    static native float[] nativeDetectFd(int shmFd, int shmCapacity, int byteLen,
                                         int width, int height, int format,
                                         float horizonY, float hoodY, float centerX,
                                         int fovDeg, float speedKmh, long timestampMs);

    static native float[] nativeDetectBuffer(ByteBuffer directBuf, int byteLen,
                                             int width, int height, int format,
                                             float horizonY, float hoodY, float centerX,
                                             int fovDeg, float speedKmh, long timestampMs);

    static native float[] nativeDetectInline(byte[] bytes, int byteLen,
                                             int width, int height, int format,
                                             float horizonY, float hoodY, float centerX,
                                             int fovDeg, float speedKmh, long timestampMs);

    static native int nativeOpenUvcIsoc(int usbFd, int vid, int pid, int width, int height, int fps);

    static native int nativeStartUvcIsoc(int usbFd, int pipeFd, int vsIface, int altSetting,
                                         int epAddr, int maxPktSize, int isMjpeg);

    static native void nativeStopUvcIsoc();

    static native void nativeRelease();

    static native String nativeGetBackend();

    static native boolean nativeSupportsIsocUvc();
}
