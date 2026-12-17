package com.crux.launcher.adas;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;

import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * Standalone Companion ADAS Engine service matching Crux's AdasNeuralIpc protocol verbatim.
 * Validates caller UID against official Crux launcher packages before accepting frames or FDs.
 */
public class AdasEngineService extends Service {
    private static final String DESCRIPTOR = "com.crux.launcher.adas.IAdasEngine";
    private static final int PROTOCOL_VERSION = 1;
    private static final int ENGINE_VERSION_CODE = 4;
    private static final String ENGINE_NAME = "Crux ADAS Engine";

    private static final int TX_INIT = 1;
    private static final int TX_DETECT_ASHMEM = 2;
    private static final int TX_OPEN_UVC_ISOC = 3;
    private static final int TX_RELEASE = 4;
    private static final int TX_GET_INFO = 5;
    private static final int TX_START_UVC_ISOC = 6;
    private static final int TX_STOP_UVC_ISOC = 7;

    private static final int BUF_INLINE = 0;
    private static final int BUF_SHARED_MEMORY = 1;
    private static final int BUF_MEMORY_FILE_FD = 2;

    private static final int MAX_OBJECTS = 32;
    private static final String PKG_CRUX = "com.crux.launcher";
    private static final String PKG_CRUX_DEBUG = "com.crux.launcher.debug";

    private final Object sessionLock = new Object();
    private boolean modelsLoaded;
    private boolean useLyne;
    private LyneTfliteEngine lyneEngine;
    private byte[] frameCopyBuf;
    private int sharedKind = BUF_INLINE;
    private int sharedCapacity;
    private Object sharedMemory;       // android.os.SharedMemory (API 27+)
    private ByteBuffer mappedReadOnly;
    private ParcelFileDescriptor sharedPfd;

    private final Binder binder = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                reply.writeString(DESCRIPTOR);
                return true;
            }
            enforceCruxCaller();
            switch (code) {
                case TX_INIT:
                    return handleInit(data, reply);
                case TX_DETECT_ASHMEM:
                    return handleDetect(data, reply);
                case TX_OPEN_UVC_ISOC:
                    return handleOpenUvcIsoc(data, reply);
                case TX_RELEASE:
                    return handleRelease(data, reply);
                case TX_GET_INFO:
                    return handleGetInfo(data, reply);
                case TX_START_UVC_ISOC:
                    return handleStartUvcIsoc(data, reply);
                case TX_STOP_UVC_ISOC:
                    return handleStopUvcIsoc(data, reply);
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        releaseSession();
        super.onDestroy();
    }

    private void enforceCruxCaller() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid()) return;
        PackageManager pm = getPackageManager();
        String[] pkgs = pm != null ? pm.getPackagesForUid(uid) : null;
        if (pkgs == null || pkgs.length == 0) {
            throw new SecurityException("Unauthorized caller UID: " + uid);
        }
        for (String p : pkgs) {
            if (!PKG_CRUX.equals(p) && !PKG_CRUX_DEBUG.equals(p)) {
                throw new SecurityException("Unauthorized package: " + p);
            }
        }
    }

    private boolean handleInit(Parcel data, Parcel reply) {
        data.enforceInterface(DESCRIPTOR);
        int clientProto = data.readInt();

        ParcelFileDescriptor detPfd = data.readInt() != 0 ? ParcelFileDescriptor.CREATOR.createFromParcel(data) : null;
        ParcelFileDescriptor lanePfd = data.readInt() != 0 ? ParcelFileDescriptor.CREATOR.createFromParcel(data) : null;
        String detSha = data.readString();
        String laneSha = data.readString();
        int frameW = data.readInt();
        int frameH = data.readInt();
        int channels = data.readInt();
        int bufCapacity = data.readInt();
        int bufKind = data.readInt();

        Object newShm = null;
        ByteBuffer newMapped = null;
        ParcelFileDescriptor newPfd = null;

        try {
            if (bufKind == BUF_SHARED_MEMORY && Build.VERSION.SDK_INT >= 27) {
                Class<?> shmCls = Class.forName("android.os.SharedMemory");
                newShm = data.readParcelable(shmCls.getClassLoader());
                if (newShm != null) {
                    Method mapRo = shmCls.getMethod("mapReadOnly");
                    newMapped = (ByteBuffer) mapRo.invoke(newShm);
                }
            } else if (bufKind == BUF_MEMORY_FILE_FD) {
                newPfd = ParcelFileDescriptor.CREATOR.createFromParcel(data);
            }
        } catch (Throwable e) {
            closeSharedHandles(newShm, newMapped, newPfd);
            newShm = null;
            newMapped = null;
            newPfd = null;
            bufKind = BUF_INLINE;
        }

        int status;
        String info;
        try {
            if (clientProto != PROTOCOL_VERSION) {
                status = -11;
                info = "protocol mismatch";
            } else if (LyneTfliteEngine.isTflitePfd(detPfd)) {
                LyneTfliteEngine lyne = new LyneTfliteEngine();
                status = lyne.init(detPfd, lanePfd);
                synchronized (sessionLock) {
                    closeSharedHandles(sharedMemory, mappedReadOnly, sharedPfd);
                    if (lyneEngine != null) lyneEngine.release();
                    lyneEngine = (status == 0) ? lyne : null;
                    useLyne = (status == 0);
                    sharedKind = bufKind;
                    sharedCapacity = bufCapacity;
                    sharedMemory = newShm;
                    mappedReadOnly = newMapped;
                    sharedPfd = newPfd;
                    frameCopyBuf = null;
                    modelsLoaded = (status == 0);
                }
                if (status != 0) lyne.release();
                newShm = null;
                newMapped = null;
                newPfd = null;
                info = (status == 0) ? lyne.getBackendName() : ("tflite init err " + status);
            } else if (!NativeBridge.isLoaded()) {
                status = -10;
                info = "native library unavailable";
            } else {
                int detFd = detPfd != null ? detPfd.getFd() : -1;
                int laneFd = lanePfd != null ? lanePfd.getFd() : -1;
                status = NativeBridge.nativeInit(detFd, laneFd, frameW, frameH, channels);
                synchronized (sessionLock) {
                    closeSharedHandles(sharedMemory, mappedReadOnly, sharedPfd);
                    if (lyneEngine != null) {
                        lyneEngine.release();
                        lyneEngine = null;
                    }
                    useLyne = false;
                    sharedKind = bufKind;
                    sharedCapacity = bufCapacity;
                    sharedMemory = newShm;
                    mappedReadOnly = newMapped;
                    sharedPfd = newPfd;
                    frameCopyBuf = null;
                    modelsLoaded = (status == 0);
                }
                newShm = null;
                newMapped = null;
                newPfd = null;
                info = NativeBridge.nativeGetBackend();
            }
        } finally {
            closeSharedHandles(newShm, newMapped, newPfd);
            if (detPfd != null) try { detPfd.close(); } catch (Throwable ignored) { }
            if (lanePfd != null) try { lanePfd.close(); } catch (Throwable ignored) { }
        }

        reply.writeNoException();
        reply.writeInt(status);
        reply.writeString(info != null ? info : "");
        return true;
    }

    private boolean handleDetect(Parcel data, Parcel reply) {
        data.enforceInterface(DESCRIPTOR);
        int byteLen = data.readInt();
        int width = data.readInt();
        int height = data.readInt();
        int format = data.readInt();
        float horizonY = data.readFloat();
        float hoodY = data.readFloat();
        float centerX = data.readFloat();
        int fovDeg = data.readInt();
        float speedKmh = data.readFloat();
        long timestampMs = data.readLong();

        boolean hasInline = data.readInt() != 0;
        byte[] inlineBytes = null;
        if (hasInline) {
            int n = data.readInt();
            if (n > 0 && n <= 4 * 1024 * 1024) {
                inlineBytes = new byte[n];
                data.readByteArray(inlineBytes);
            }
        }

        float[] packed = null;
        synchronized (sessionLock) {
            if (useLyne && lyneEngine != null) {
                byte[] src = null;
                int avail = 0;
                if (hasInline && inlineBytes != null) {
                    src = inlineBytes;
                    avail = Math.min(byteLen, inlineBytes.length);
                } else if (sharedKind == BUF_SHARED_MEMORY && mappedReadOnly != null) {
                    avail = Math.min(byteLen, sharedCapacity);
                    src = copyMappedBytes(avail);
                } else if (sharedKind == BUF_MEMORY_FILE_FD && sharedPfd != null) {
                    avail = Math.min(byteLen, sharedCapacity);
                    src = copyPfdBytes(avail);
                }
                if (src != null && avail > 0) {
                    packed = lyneEngine.detect(src, avail, width, height, horizonY, hoodY, centerX, fovDeg, speedKmh);
                }
            } else if (NativeBridge.isLoaded()) {
                if (hasInline && inlineBytes != null) {
                    packed = NativeBridge.nativeDetectInline(
                            inlineBytes, Math.min(byteLen, inlineBytes.length),
                            width, height, format, horizonY, hoodY, centerX, fovDeg, speedKmh, timestampMs
                    );
                } else if (sharedKind == BUF_SHARED_MEMORY && mappedReadOnly != null) {
                    packed = NativeBridge.nativeDetectBuffer(
                            mappedReadOnly, Math.min(byteLen, sharedCapacity),
                            width, height, format, horizonY, hoodY, centerX, fovDeg, speedKmh, timestampMs
                    );
                } else if (sharedKind == BUF_MEMORY_FILE_FD && sharedPfd != null) {
                    packed = NativeBridge.nativeDetectFd(
                            sharedPfd.getFd(), sharedCapacity, byteLen,
                            width, height, format, horizonY, hoodY, centerX, fovDeg, speedKmh, timestampMs
                    );
                }
            }
        }

        reply.writeNoException();
        if (packed == null || packed.length < 10) {
            reply.writeInt(-1);
            reply.writeInt(0);
            reply.writeInt(0);
            reply.writeFloat(0f);
            return true;
        }

        int status = (int) packed[0];
        float procMs = packed[1];
        boolean laneValid = packed[2] > 0.5f;
        int objCount = Math.max(0, Math.min(MAX_OBJECTS, (int) packed[9]));
        int maxAllowed = (packed.length - 10) / 9;
        if (objCount > maxAllowed) objCount = maxAllowed;

        reply.writeInt(status);
        reply.writeInt(objCount);
        for (int i = 0; i < objCount; i++) {
            int base = 10 + i * 9;
            reply.writeInt((int) packed[base]);       // id
            reply.writeInt((int) packed[base + 1]);   // cls
            reply.writeFloat(packed[base + 2]);       // score
            reply.writeFloat(packed[base + 3]);       // x1
            reply.writeFloat(packed[base + 4]);       // y1
            reply.writeFloat(packed[base + 5]);       // x2
            reply.writeFloat(packed[base + 6]);       // y2
            reply.writeFloat(packed[base + 7]);       // xMeters
            reply.writeFloat(packed[base + 8]);       // zMeters
        }
        reply.writeInt(laneValid ? 1 : 0);
        if (laneValid) {
            reply.writeFloat(packed[3]); // confidence
            reply.writeFloat(packed[4]); // leftTopX
            reply.writeFloat(packed[5]); // leftBotX
            reply.writeFloat(packed[6]); // rightTopX
            reply.writeFloat(packed[7]); // rightBotX
            reply.writeFloat(packed[8]); // curvature
        }
        reply.writeFloat(procMs);
        return true;
    }

    private boolean handleOpenUvcIsoc(Parcel data, Parcel reply) {
        data.enforceInterface(DESCRIPTOR);
        ParcelFileDescriptor usbPfd = data.readInt() != 0
                ? ParcelFileDescriptor.CREATOR.createFromParcel(data)
                : null;
        int vid = data.readInt();
        int pid = data.readInt();
        int width = data.readInt();
        int height = data.readInt();
        int fps = data.readInt();

        int status;
        String msg;
        try {
            if (!NativeBridge.isLoaded() || usbPfd == null) {
                status = -1;
                msg = "Invalid USB FD or native library";
            } else {
                status = NativeBridge.nativeOpenUvcIsoc(usbPfd.getFd(), vid, pid, width, height, fps);
                msg = status == 0 ? "ISOC stream opened" : "libuvc ISOC not compiled in this build";
            }
        } finally {
            if (usbPfd != null) try { usbPfd.close(); } catch (Throwable ignored) { }
        }

        reply.writeNoException();
        reply.writeInt(status);
        reply.writeString(msg);
        return true;
    }

    private boolean handleStartUvcIsoc(Parcel data, Parcel reply) {
        data.enforceInterface(DESCRIPTOR);
        ParcelFileDescriptor usbPfd = data.readInt() != 0
                ? ParcelFileDescriptor.CREATOR.createFromParcel(data) : null;
        ParcelFileDescriptor pipePfd = data.readInt() != 0
                ? ParcelFileDescriptor.CREATOR.createFromParcel(data) : null;
        int vsIface = data.readInt();
        int altSetting = data.readInt();
        int epAddr = data.readInt();
        int maxPktSize = data.readInt();
        int isMjpeg = data.readInt();

        int status;
        String msg;
        try {
            if (!NativeBridge.isLoaded() || usbPfd == null || pipePfd == null) {
                status = -1;
                msg = "Invalid USB/pipe FD or native library";
            } else {
                status = NativeBridge.nativeStartUvcIsoc(
                        usbPfd.getFd(), pipePfd.getFd(), vsIface, altSetting, epAddr, maxPktSize, isMjpeg);
                msg = status == 0 ? "ISOC stream started" : ("ISOC start error (" + status + ")");
            }
        } finally {
            if (usbPfd != null) try { usbPfd.close(); } catch (Throwable ignored) { }
            if (pipePfd != null) try { pipePfd.close(); } catch (Throwable ignored) { }
        }

        reply.writeNoException();
        reply.writeInt(status);
        reply.writeString(msg);
        return true;
    }

    private boolean handleStopUvcIsoc(Parcel data, Parcel reply) {
        data.enforceInterface(DESCRIPTOR);
        if (NativeBridge.isLoaded()) {
            NativeBridge.nativeStopUvcIsoc();
        }
        reply.writeNoException();
        reply.writeInt(0);
        return true;
    }

    private boolean handleRelease(Parcel data, Parcel reply) {
        data.enforceInterface(DESCRIPTOR);
        releaseSession();
        reply.writeNoException();
        reply.writeInt(0);
        return true;
    }

    private boolean handleGetInfo(Parcel data, Parcel reply) {
        data.enforceInterface(DESCRIPTOR);
        reply.writeNoException();
        reply.writeInt(PROTOCOL_VERSION);
        reply.writeInt(ENGINE_VERSION_CODE);
        reply.writeString(ENGINE_NAME);
        String backendStr;
        boolean loaded;
        synchronized (sessionLock) {
            loaded = modelsLoaded;
            backendStr = (useLyne && lyneEngine != null)
                    ? lyneEngine.getBackendName()
                    : (NativeBridge.isLoaded() ? NativeBridge.nativeGetBackend() : "lyne-tflite-ready");
        }
        reply.writeString(backendStr);
        reply.writeInt(loaded ? 1 : 0);
        reply.writeInt(NativeBridge.isLoaded() && NativeBridge.nativeSupportsIsocUvc() ? 1 : 0);
        return true;
    }

    private byte[] copyMappedBytes(int len) {
        if (len <= 0 || mappedReadOnly == null) return null;
        if (frameCopyBuf == null || frameCopyBuf.length < len) frameCopyBuf = new byte[Math.max(len, sharedCapacity)];
        ByteBuffer dup = mappedReadOnly.duplicate();
        dup.position(0);
        dup.get(frameCopyBuf, 0, len);
        return frameCopyBuf;
    }

    private byte[] copyPfdBytes(int len) {
        if (len <= 0 || sharedPfd == null) return null;
        if (frameCopyBuf == null || frameCopyBuf.length < len) frameCopyBuf = new byte[Math.max(len, sharedCapacity)];
        try {
            FileInputStream fis = new FileInputStream(sharedPfd.getFileDescriptor());
            FileChannel ch = fis.getChannel();
            ByteBuffer wrap = ByteBuffer.wrap(frameCopyBuf, 0, len);
            int read = 0;
            while (read < len) {
                int n = ch.read(wrap, read);
                if (n <= 0) break;
                read += n;
            }
            return read > 0 ? frameCopyBuf : null;
        } catch (Throwable e) {
            return null;
        }
    }

    private void releaseSession() {
        synchronized (sessionLock) {
            if (lyneEngine != null) {
                lyneEngine.release();
                lyneEngine = null;
            }
            useLyne = false;
            frameCopyBuf = null;
            closeSharedHandles(sharedMemory, mappedReadOnly, sharedPfd);
            sharedMemory = null;
            mappedReadOnly = null;
            sharedPfd = null;
            sharedCapacity = 0;
            sharedKind = BUF_INLINE;
            modelsLoaded = false;
        }
        if (NativeBridge.isLoaded()) {
            NativeBridge.nativeRelease();
        }
    }

    private static void closeSharedHandles(Object shm, ByteBuffer mapped, ParcelFileDescriptor pfd) {
        if (mapped != null && shm != null) {
            try {
                Class<?> shmCls = Class.forName("android.os.SharedMemory");
                shmCls.getMethod("unmap", ByteBuffer.class).invoke(null, mapped);
            } catch (Throwable ignored) { }
        }
        if (shm != null) {
            try { shm.getClass().getMethod("close").invoke(shm); } catch (Throwable ignored) { }
        }
        if (pfd != null) {
            try { pfd.close(); } catch (Throwable ignored) { }
        }
    }
}
