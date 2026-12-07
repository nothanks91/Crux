package com.crux.launcher;

import android.os.Build;
import android.os.IBinder;
import android.os.MemoryFile;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;
import android.os.RemoteException;

import java.io.FileDescriptor;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

/**
 * Explicit IBinder.transact + Parcel IPC protocol between Crux and the Companion ADAS Engine.
 * Avoids AIDL build-plugin dependencies in the core Crux APK while maintaining zero-copy
 * frame transfer via SharedMemory (reflective API 27+) or MemoryFile ashmem FD (API 1+).
 */
final class AdasNeuralIpc {
    private AdasNeuralIpc() { }

    static final String DESCRIPTOR = "com.crux.launcher.adas.IAdasEngine";
    static final int PROTOCOL_VERSION = 1;

    static final int TX_INIT = 1;
    static final int TX_DETECT_ASHMEM = 2;
    static final int TX_OPEN_UVC_ISOC = 3;
    static final int TX_RELEASE = 4;
    static final int TX_GET_INFO = 5;
    static final int TX_START_UVC_ISOC = 6;
    static final int TX_STOP_UVC_ISOC = 7;

    static final int BUF_INLINE = 0;
    static final int BUF_SHARED_MEMORY = 1;
    static final int BUF_MEMORY_FILE_FD = 2;

    static final int FMT_RGB888 = 1;
    static final int FMT_GRAY8 = 2;

    static final int MAX_OBJECTS = 32;

    static final class EngineInfo {
        int protocolVersion;
        int engineVersionCode;
        String engineName;
        String backend;
        boolean hasModelsLoaded;
        boolean supportsIsocUvc;
    }

    static final class InitResult {
        int status;
        String engineInfo;
    }

    static final class DetectResult {
        int status;
        AdasTypes.DetectedObject[] objects = new AdasTypes.DetectedObject[0];
        boolean laneValid;
        float laneConfidence;
        float leftTopX, leftBotX, rightTopX, rightBotX;
        float curvature;
        float procMs;
    }

    static final class IsocResult {
        int status;
        String message;
    }

    /**
     * Shared frame buffer backed by android.os.SharedMemory on API 27+ (reflective)
     * or android.os.MemoryFile + ashmem ParcelFileDescriptor on API 1..26.
     */
    static final class SharedFrameBuffer {
        final int capacity;
        final int kind;
        private Object sharedMemory;       // android.os.SharedMemory on API 27+
        private ByteBuffer mappedRw;
        private MemoryFile memoryFile;     // API 1+
        private ParcelFileDescriptor pfd;  // dup'd ashmem FD
        private byte[] inlineCopy;         // fallback if ashmem FD reflection is blocked

        private SharedFrameBuffer(int capacity, int kind) {
            this.capacity = capacity;
            this.kind = kind;
        }

        static SharedFrameBuffer create(String name, int capacityBytes) {
            if (Build.VERSION.SDK_INT >= 27) {
                SharedFrameBuffer shmBuf = tryCreateSharedMemory(name, capacityBytes);
                if (shmBuf != null) return shmBuf;
            }
            SharedFrameBuffer mfBuf = tryCreateMemoryFile(name, capacityBytes);
            if (mfBuf != null) return mfBuf;

            SharedFrameBuffer inline = new SharedFrameBuffer(capacityBytes, BUF_INLINE);
            inline.inlineCopy = new byte[capacityBytes];
            return inline;
        }

        private static SharedFrameBuffer tryCreateSharedMemory(String name, int capacityBytes) {
            try {
                Class<?> shmCls = Class.forName("android.os.SharedMemory");
                Method createM = shmCls.getMethod("create", String.class, int.class);
                Object shm = createM.invoke(null, name, capacityBytes);
                Method mapRwM = shmCls.getMethod("mapReadWrite");
                ByteBuffer rw = (ByteBuffer) mapRwM.invoke(shm);
                SharedFrameBuffer buf = new SharedFrameBuffer(capacityBytes, BUF_SHARED_MEMORY);
                buf.sharedMemory = shm;
                buf.mappedRw = rw;
                return buf;
            } catch (Throwable ignored) {
                return null;
            }
        }

        @SuppressWarnings("deprecation")
        private static SharedFrameBuffer tryCreateMemoryFile(String name, int capacityBytes) {
            MemoryFile mf = null;
            try {
                mf = new MemoryFile(name, capacityBytes);
                if (Build.VERSION.SDK_INT < 26) {
                    try { mf.allowPurging(false); } catch (Throwable ignored) { }
                }
                Method getFd = MemoryFile.class.getDeclaredMethod("getFileDescriptor");
                getFd.setAccessible(true);
                FileDescriptor fd = (FileDescriptor) getFd.invoke(mf);
                if (fd == null || !fd.valid()) {
                    mf.close();
                    return null;
                }
                ParcelFileDescriptor dup = ParcelFileDescriptor.dup(fd);
                SharedFrameBuffer buf = new SharedFrameBuffer(capacityBytes, BUF_MEMORY_FILE_FD);
                buf.memoryFile = mf;
                buf.pfd = dup;
                return buf;
            } catch (Throwable ignored) {
                if (mf != null) {
                    try { mf.close(); } catch (Throwable ignored2) { }
                }
                return null;
            }
        }

        synchronized void writeFrame(byte[] src, int offset, int length) throws IOException {
            int n = Math.min(length, capacity);
            if (kind == BUF_SHARED_MEMORY && mappedRw != null) {
                mappedRw.position(0);
                mappedRw.put(src, offset, n);
            } else if (kind == BUF_MEMORY_FILE_FD && memoryFile != null) {
                memoryFile.writeBytes(src, offset, 0, n);
            } else if (inlineCopy != null) {
                System.arraycopy(src, offset, inlineCopy, 0, n);
            }
        }

        synchronized void writeHandleToParcel(Parcel out) {
            if (kind == BUF_SHARED_MEMORY && sharedMemory instanceof Parcelable) {
                out.writeInt(BUF_SHARED_MEMORY);
                out.writeParcelable((Parcelable) sharedMemory, 0);
            } else if (kind == BUF_MEMORY_FILE_FD && pfd != null) {
                out.writeInt(BUF_MEMORY_FILE_FD);
                pfd.writeToParcel(out, 0);
            } else {
                out.writeInt(BUF_INLINE);
            }
        }

        synchronized byte[] inlineBytesOrNull() {
            return kind == BUF_INLINE ? inlineCopy : null;
        }

        synchronized void close() {
            if (mappedRw != null && sharedMemory != null) {
                try {
                    Class<?> shmCls = Class.forName("android.os.SharedMemory");
                    Method unmapM = shmCls.getMethod("unmap", ByteBuffer.class);
                    unmapM.invoke(null, mappedRw);
                } catch (Throwable ignored) { }
                mappedRw = null;
            }
            if (sharedMemory != null) {
                try {
                    sharedMemory.getClass().getMethod("close").invoke(sharedMemory);
                } catch (Throwable ignored) { }
                sharedMemory = null;
            }
            if (pfd != null) {
                try { pfd.close(); } catch (Throwable ignored) { }
                pfd = null;
            }
            if (memoryFile != null) {
                try { memoryFile.close(); } catch (Throwable ignored) { }
                memoryFile = null;
            }
            inlineCopy = null;
        }
    }

    static EngineInfo transactGetInfo(IBinder binder) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            binder.transact(TX_GET_INFO, data, reply, 0);
            reply.readException();
            EngineInfo info = new EngineInfo();
            info.protocolVersion = reply.readInt();
            info.engineVersionCode = reply.readInt();
            info.engineName = reply.readString();
            info.backend = reply.readString();
            info.hasModelsLoaded = reply.readInt() != 0;
            info.supportsIsocUvc = reply.readInt() != 0;
            return info;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    static InitResult transactInit(IBinder binder, ParcelFileDescriptor detPfd,
                                   ParcelFileDescriptor lanePfd, String detSha, String laneSha,
                                   int frameW, int frameH, int channels,
                                   SharedFrameBuffer sharedBuf) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(PROTOCOL_VERSION);

            if (detPfd != null) {
                data.writeInt(1);
                detPfd.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }

            if (lanePfd != null) {
                data.writeInt(1);
                lanePfd.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }

            data.writeString(detSha != null ? detSha : "");
            data.writeString(laneSha != null ? laneSha : "");
            data.writeInt(frameW);
            data.writeInt(frameH);
            data.writeInt(channels);
            if (sharedBuf != null) {
                data.writeInt(sharedBuf.capacity);
                sharedBuf.writeHandleToParcel(data);
            } else {
                data.writeInt(0);
                data.writeInt(BUF_INLINE);
            }

            binder.transact(TX_INIT, data, reply, 0);
            reply.readException();
            InitResult res = new InitResult();
            res.status = reply.readInt();
            res.engineInfo = reply.readString();
            return res;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    static DetectResult transactDetect(IBinder binder, SharedFrameBuffer sharedBuf,
                                       int byteLen, int width, int height, int format,
                                       AdasTypes.Calibration cal, float speedKmh,
                                       long timestampMs) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(byteLen);
            data.writeInt(width);
            data.writeInt(height);
            data.writeInt(format);
            data.writeFloat(cal != null ? cal.horizonY : 0.44f);
            data.writeFloat(cal != null ? cal.hoodY : 0.86f);
            data.writeFloat(cal != null ? cal.centerX : 0.50f);
            data.writeInt(cal != null ? cal.fovDeg : 120);
            data.writeFloat(speedKmh);
            data.writeLong(timestampMs);

            byte[] inline = sharedBuf != null ? sharedBuf.inlineBytesOrNull() : null;
            if (inline != null) {
                data.writeInt(1);
                int n = Math.min(byteLen, inline.length);
                data.writeInt(n);
                data.writeByteArray(inline, 0, n);
            } else {
                data.writeInt(0);
            }

            binder.transact(TX_DETECT_ASHMEM, data, reply, 0);
            reply.readException();

            DetectResult res = new DetectResult();
            res.status = reply.readInt();
            int count = Math.max(0, Math.min(MAX_OBJECTS, reply.readInt()));
            res.objects = new AdasTypes.DetectedObject[count];
            for (int i = 0; i < count; i++) {
                AdasTypes.DetectedObject obj = new AdasTypes.DetectedObject();
                obj.id = reply.readInt();
                obj.cls = reply.readInt();
                obj.score = reply.readFloat();
                obj.x1 = reply.readFloat();
                obj.y1 = reply.readFloat();
                obj.x2 = reply.readFloat();
                obj.y2 = reply.readFloat();
                obj.xMeters = reply.readFloat();
                obj.zMeters = reply.readFloat();
                res.objects[i] = obj;
            }
            res.laneValid = reply.readInt() != 0;
            if (res.laneValid) {
                res.laneConfidence = reply.readFloat();
                res.leftTopX = reply.readFloat();
                res.leftBotX = reply.readFloat();
                res.rightTopX = reply.readFloat();
                res.rightBotX = reply.readFloat();
                res.curvature = reply.readFloat();
            }
            res.procMs = reply.readFloat();
            return res;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    static IsocResult transactOpenUvcIsoc(IBinder binder, ParcelFileDescriptor usbPfd,
                                            int vid, int pid, int width, int height, int fps) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            if (usbPfd != null) {
                data.writeInt(1);
                usbPfd.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            data.writeInt(vid);
            data.writeInt(pid);
            data.writeInt(width);
            data.writeInt(height);
            data.writeInt(fps);

            binder.transact(TX_OPEN_UVC_ISOC, data, reply, 0);
            reply.readException();
            IsocResult res = new IsocResult();
            res.status = reply.readInt();
            res.message = reply.readString();
            return res;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    static IsocResult transactStartUvcIsoc(IBinder binder, ParcelFileDescriptor usbPfd,
                                           ParcelFileDescriptor pipeWritePfd, int vsIface,
                                           int altSetting, int epAddr, int maxPktSize,
                                           boolean isMjpeg) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            if (usbPfd != null) {
                data.writeInt(1);
                usbPfd.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            if (pipeWritePfd != null) {
                data.writeInt(1);
                pipeWritePfd.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            data.writeInt(vsIface);
            data.writeInt(altSetting);
            data.writeInt(epAddr);
            data.writeInt(maxPktSize);
            data.writeInt(isMjpeg ? 1 : 0);

            binder.transact(TX_START_UVC_ISOC, data, reply, 0);
            reply.readException();
            IsocResult res = new IsocResult();
            res.status = reply.readInt();
            res.message = reply.readString();
            return res;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    static int transactStopUvcIsoc(IBinder binder) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            binder.transact(TX_STOP_UVC_ISOC, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    static int transactRelease(IBinder binder) throws RemoteException {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            binder.transact(TX_RELEASE, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
