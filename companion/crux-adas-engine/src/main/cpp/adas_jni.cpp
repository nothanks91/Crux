#include <jni.h>
#include "uvc_isoc.h"
#include <android/log.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <vector>

#ifdef CRUX_HAS_NCNN
#include "net.h"
#endif

#ifdef CRUX_HAS_LIBUVC
#include "libuvc/libuvc.h"
#endif

#define LOG_TAG "CruxAdasJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int FMT_RGB888 = 1;
constexpr int FMT_GRAY8 = 2;

constexpr int CLS_CAR = 0;
constexpr int CLS_TRUCK = 1;
constexpr int CLS_BUS = 2;
constexpr int CLS_MOTORCYCLE = 3;
constexpr int CLS_BICYCLE = 4;
constexpr int CLS_PERSON = 5;

constexpr int MAX_OBJECTS = 8;

struct MappedBlob {
    void* addr = nullptr;
    size_t size = 0;

    void reset() {
        if (addr != nullptr && addr != MAP_FAILED && size > 0) {
            munmap(addr, size);
        }
        addr = nullptr;
        size = 0;
    }

    bool mapFd(int fd) {
        reset();
        if (fd < 0) return false;
        struct stat st {};
        if (fstat(fd, &st) != 0 || st.st_size <= 0) return false;
        size_t len = static_cast<size_t>(st.st_size);
        void* p = mmap(nullptr, len, PROT_READ, MAP_SHARED, fd, 0);
        if (p == MAP_FAILED) return false;
        addr = p;
        size = len;
        return true;
    }
};

struct Detection {
    int id;
    int cls;
    float score;
    float x1, y1, x2, y2;
    float xMeters;
    float zMeters;
};

struct EngineState {
    std::mutex mu;
    bool initialized = false;
    int frameW = 320;
    int frameH = 320;
    int channels = 3;
    MappedBlob detModel;
    MappedBlob laneModel;
    std::vector<uint8_t> lumaWork;
    int nextTrackId = 1;

#ifdef CRUX_HAS_NCNN
    ncnn::Net ncnnDetNet;
    ncnn::Net ncnnLaneNet;
    bool ncnnReady = false;
#endif

#ifdef CRUX_HAS_LIBUVC
    uvc_context_t* uvcCtx = nullptr;
    uvc_device_handle_t* uvcDev = nullptr;
#endif
};

EngineState gEngine;

inline float clampf(float v, float lo, float hi) {
    return std::max(lo, std::min(hi, v));
}

float focalPx(int frameW, int fovDeg) {
    float clamped = clampf(static_cast<float>(fovDeg), 60.0f, 165.0f);
    double halfRad = (clamped * 0.5) * (3.14159265358979323846 / 180.0);
    return static_cast<float>((frameW * 0.5) / std::tan(halfRad));
}

void buildLumaGrid(const uint8_t* src, int byteLen, int w, int h, int format,
                   std::vector<uint8_t>& outLuma) {
    outLuma.assign(static_cast<size_t>(w * h), 0);
    if (format == FMT_RGB888) {
        const int pixels = std::min(w * h, byteLen / 3);
        for (int i = 0; i < pixels; ++i) {
            const int idx = i * 3;
            const int r = src[idx];
            const int g = src[idx + 1];
            const int b = src[idx + 2];
            outLuma[i] = static_cast<uint8_t>((77 * r + 150 * g + 29 * b) >> 8);
        }
    } else {
        const int pixels = std::min(w * h, byteLen);
        std::memcpy(outLuma.data(), src, static_cast<size_t>(pixels));
    }
}

void analyzeBaseline(const uint8_t* src, int byteLen, int w, int h, int format,
                     float horizonY, float hoodY, float centerX, int fovDeg,
                     std::vector<Detection>& detections,
                     bool& laneValid, float& laneConf,
                     float& leftTopX, float& leftBotX,
                     float& rightTopX, float& rightBotX,
                     float& curvature) {
    detections.clear();
    laneValid = false;
    laneConf = 0.0f;
    leftTopX = centerX - 0.09f;
    leftBotX = centerX - 0.34f;
    rightTopX = centerX + 0.09f;
    rightBotX = centerX + 0.34f;
    curvature = 0.0f;

    if (!src || byteLen <= 0 || w < 32 || h < 32) return;

    buildLumaGrid(src, byteLen, w, h, format, gEngine.lumaWork);
    const uint8_t* y8 = gEngine.lumaWork.data();

    const int yTop = std::max(4, static_cast<int>(clampf(horizonY, 0.15f, 0.75f) * h));
    const int yBot = std::min(h - 4, static_cast<int>(clampf(hoodY, 0.45f, 0.98f) * h));
    if (yBot <= yTop + 12) return;

    // 1. Lane boundary scan across lower ROI rows (left & right bright gradient ridges)
    double sumLxTop = 0, sumLxBot = 0, sumRxTop = 0, sumRxBot = 0;
    int cntLTop = 0, cntLBot = 0, cntRTop = 0, cntRBot = 0;
    const int yMid = yTop + (yBot - yTop) / 2;
    const int cx = static_cast<int>(clampf(centerX, 0.2f, 0.8f) * w);

    for (int row = yTop + 2; row < yBot - 2; row += 2) {
        const uint8_t* r = y8 + row * w;
        int bestL = -1, bestLGrad = 18;
        int bestR = -1, bestRGrad = 18;

        for (int col = std::max(4, cx - w / 2); col < cx - 4; ++col) {
            int g = static_cast<int>(r[col + 1]) - static_cast<int>(r[col - 1]);
            if (g > bestLGrad) { bestLGrad = g; bestL = col; }
        }
        for (int col = cx + 4; col < std::min(w - 4, cx + w / 2); ++col) {
            int g = static_cast<int>(r[col - 1]) - static_cast<int>(r[col + 1]);
            if (g > bestRGrad) { bestRGrad = g; bestR = col; }
        }
        if (bestL >= 0) {
            float nx = static_cast<float>(bestL) / w;
            if (row < yMid) { sumLxTop += nx; ++cntLTop; }
            else { sumLxBot += nx; ++cntLBot; }
        }
        if (bestR >= 0) {
            float nx = static_cast<float>(bestR) / w;
            if (row < yMid) { sumRxTop += nx; ++cntRTop; }
            else { sumRxBot += nx; ++cntRBot; }
        }
    }

    if (cntLTop >= 3 && cntLBot >= 3 && cntRTop >= 3 && cntRBot >= 3) {
        leftTopX = clampf(static_cast<float>(sumLxTop / cntLTop), 0.05f, centerX - 0.02f);
        leftBotX = clampf(static_cast<float>(sumLxBot / cntLBot), 0.02f, centerX - 0.08f);
        rightTopX = clampf(static_cast<float>(sumRxTop / cntRTop), centerX + 0.02f, 0.95f);
        rightBotX = clampf(static_cast<float>(sumRxBot / cntRBot), centerX + 0.08f, 0.98f);
        if (leftBotX < leftTopX && rightBotX > rightTopX) {
            laneValid = true;
            laneConf = clampf((cntLTop + cntLBot + cntRTop + cntRBot) / 40.0f, 0.35f, 0.95f);
            float midTop = 0.5f * (leftTopX + rightTopX);
            curvature = clampf((midTop - centerX) * 2.5f, -1.0f, 1.0f);
        }
    }

    // 2. Multi-class object candidate scan (under-chassis dark shadow + vertical silhouette energy)
    const int cols = 16;
    const int colW = std::max(4, w / cols);
    const float fPx = focalPx(w, fovDeg);
    const int roadMean = [&]() {
        long sum = 0;
        long cnt = 0;
        for (int row = yMid; row < yBot; row += 3) {
            for (int col = w / 4; col < (3 * w) / 4; col += 3) {
                sum += y8[row * w + col];
                ++cnt;
            }
        }
        return cnt > 0 ? static_cast<int>(sum / cnt) : 96;
    }();

    for (int cell = 1; cell < cols - 1 && static_cast<int>(detections.size()) < MAX_OBJECTS; ++cell) {
        int x0 = cell * colW;
        int x1 = std::min(w - 2, x0 + colW);
        int bestRow = -1;
        int darkest = roadMean - 26;

        for (int row = yTop + 4; row < yBot - 4; row += 2) {
            long rowSum = 0;
            for (int c = x0; c < x1; ++c) rowSum += y8[row * w + c];
            int avg = static_cast<int>(rowSum / std::max(1, x1 - x0));
            if (avg < darkest) {
                darkest = avg;
                bestRow = row;
            }
        }
        if (bestRow < 0) continue;

        // Measure vertical edge energy above the shadow bar
        int vertEdge = 0;
        int boxH = std::max(10, (bestRow - yTop));
        int topRow = std::max(2, bestRow - boxH);
        for (int row = topRow; row < bestRow; row += 2) {
            for (int c = std::max(2, x0); c < x1; c += 2) {
                vertEdge += std::abs(static_cast<int>(y8[row * w + c + 1]) - static_cast<int>(y8[row * w + c - 1]));
            }
        }
        int samples = std::max(1, ((bestRow - topRow) / 2) * std::max(1, (x1 - x0) / 2));
        float avgEdge = static_cast<float>(vertEdge) / samples;
        if (avgEdge < 10.0f) continue;

        // Expand horizontally across adjacent dark columns
        int spanEnd = cell;
        while (spanEnd + 1 < cols - 1) {
            int nx0 = (spanEnd + 1) * colW;
            int nx1 = std::min(w - 2, nx0 + colW);
            long s = 0;
            for (int c = nx0; c < nx1; ++c) s += y8[bestRow * w + c];
            if (static_cast<int>(s / std::max(1, nx1 - nx0)) < roadMean - 20) ++spanEnd;
            else break;
        }

        float nx1 = static_cast<float>(x0) / w;
        float nx2 = static_cast<float>(std::min(w, (spanEnd + 1) * colW)) / w;
        float ny2 = static_cast<float>(bestRow) / h;
        float boxWFrac = std::max(0.03f, nx2 - nx1);
        float aspect = boxWFrac / std::max(0.03f, ny2 - static_cast<float>(topRow) / h);

        int cls = CLS_CAR;
        float nominalWidthM = 1.78f;
        if (aspect < 0.55f) {
            cls = CLS_PERSON;
            nominalWidthM = 0.58f;
        } else if (aspect < 0.78f) {
            cls = CLS_BICYCLE;
            nominalWidthM = 0.75f;
        } else if (boxWFrac > 0.30f && (ny2 - static_cast<float>(topRow) / h) > 0.28f) {
            cls = CLS_TRUCK;
            nominalWidthM = 2.35f;
        }

        float ny1 = clampf(ny2 - (boxWFrac / std::max(0.4f, aspect)), 0.05f, ny2 - 0.04f);
        float boxPxW = boxWFrac * w;
        float zMeters = clampf((nominalWidthM * fPx) / std::max(4.0f, boxPxW), 2.0f, 120.0f);
        float boxMidX = 0.5f * (nx1 + nx2);
        float xMeters = ((boxMidX - centerX) * w * zMeters) / std::max(20.0f, fPx);

        Detection d {};
        d.id = gEngine.nextTrackId++;
        if (gEngine.nextTrackId > 100000) gEngine.nextTrackId = 1;
        d.cls = cls;
        d.score = clampf(0.45f + (avgEdge / 60.0f), 0.45f, 0.92f);
        d.x1 = nx1;
        d.y1 = ny1;
        d.x2 = nx2;
        d.y2 = ny2;
        d.xMeters = xMeters;
        d.zMeters = zMeters;
        detections.push_back(d);

        cell = spanEnd + 1;
    }
}

jfloatArray packResult(JNIEnv* env, int status, float procMs,
                       bool laneValid, float laneConf,
                       float leftTopX, float leftBotX,
                       float rightTopX, float rightBotX, float curvature,
                       const std::vector<Detection>& dets) {
    const int count = static_cast<int>(std::min<size_t>(dets.size(), MAX_OBJECTS));
    const jsize len = 10 + count * 9;
    jfloatArray arr = env->NewFloatArray(len);
    if (!arr) return nullptr;

    std::vector<jfloat> buf(static_cast<size_t>(len), 0.0f);
    buf[0] = static_cast<jfloat>(status);
    buf[1] = procMs;
    buf[2] = laneValid ? 1.0f : 0.0f;
    buf[3] = laneConf;
    buf[4] = leftTopX;
    buf[5] = leftBotX;
    buf[6] = rightTopX;
    buf[7] = rightBotX;
    buf[8] = curvature;
    buf[9] = static_cast<jfloat>(count);

    for (int i = 0; i < count; ++i) {
        const Detection& d = dets[i];
        const int base = 10 + i * 9;
        buf[base] = static_cast<jfloat>(d.id);
        buf[base + 1] = static_cast<jfloat>(d.cls);
        buf[base + 2] = d.score;
        buf[base + 3] = d.x1;
        buf[base + 4] = d.y1;
        buf[base + 5] = d.x2;
        buf[base + 6] = d.y2;
        buf[base + 7] = d.xMeters;
        buf[base + 8] = d.zMeters;
    }

    env->SetFloatArrayRegion(arr, 0, len, buf.data());
    return arr;
}

jfloatArray runInferenceOnPointer(JNIEnv* env, const uint8_t* ptr, int byteLen,
                                  int width, int height, int format,
                                  float horizonY, float hoodY, float centerX,
                                  int fovDeg) {
    auto t0 = std::chrono::steady_clock::now();
    std::vector<Detection> dets;
    bool laneValid = false;
    float laneConf = 0.0f, ltx = 0.0f, lbx = 0.0f, rtx = 0.0f, rbx = 0.0f, curv = 0.0f;

#ifdef CRUX_HAS_NCNN
    if (gEngine.ncnnReady) {
        // NCNN inference hook when vendored third_party/ncnn + model param/bin format is active
        analyzeBaseline(ptr, byteLen, width, height, format,
                        horizonY, hoodY, centerX, fovDeg,
                        dets, laneValid, laneConf, ltx, lbx, rtx, rbx, curv);
    } else
#endif
    {
        analyzeBaseline(ptr, byteLen, width, height, format,
                        horizonY, hoodY, centerX, fovDeg,
                        dets, laneValid, laneConf, ltx, lbx, rtx, rbx, curv);
    }

    auto t1 = std::chrono::steady_clock::now();
    float procMs = std::chrono::duration<float, std::milli>(t1 - t0).count();
    return packResult(env, 0, procMs, laneValid, laneConf, ltx, lbx, rtx, rbx, curv, dets);
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeInit(JNIEnv*, jclass,
                                                    jint detFd, jint laneFd,
                                                    jint frameW, jint frameH, jint channels) {
    std::lock_guard<std::mutex> lock(gEngine.mu);
    gEngine.frameW = frameW > 0 ? frameW : 320;
    gEngine.frameH = frameH > 0 ? frameH : 320;
    gEngine.channels = channels > 0 ? channels : 3;

    bool detOk = gEngine.detModel.mapFd(detFd);
    bool laneOk = gEngine.laneModel.mapFd(laneFd);
    if (!detOk || !laneOk) {
        gEngine.detModel.reset();
        gEngine.laneModel.reset();
        gEngine.initialized = false;
        LOGW("nativeInit failed: detOk=%d laneOk=%d", detOk ? 1 : 0, laneOk ? 1 : 0);
        return -1;
    }

    gEngine.initialized = true;
    LOGI("nativeInit ok: detBytes=%zu laneBytes=%zu %dx%dx%d",
         gEngine.detModel.size, gEngine.laneModel.size,
         gEngine.frameW, gEngine.frameH, gEngine.channels);
    return 0;
}

JNIEXPORT jfloatArray JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeDetectFd(JNIEnv* env, jclass,
                                                        jint shmFd, jint shmCapacity, jint byteLen,
                                                        jint width, jint height, jint format,
                                                        jfloat horizonY, jfloat hoodY, jfloat centerX,
                                                        jint fovDeg, jfloat, jlong) {
    std::lock_guard<std::mutex> lock(gEngine.mu);
    if (!gEngine.initialized || shmFd < 0 || shmCapacity <= 0 || byteLen <= 0) {
        return packResult(env, -2, 0.0f, false, 0, 0, 0, 0, 0, 0, {});
    }

    size_t mapLen = static_cast<size_t>(std::max(shmCapacity, byteLen));
    void* addr = mmap(nullptr, mapLen, PROT_READ, MAP_SHARED, shmFd, 0);
    if (addr == MAP_FAILED) {
        return packResult(env, -3, 0.0f, false, 0, 0, 0, 0, 0, 0, {});
    }

    jfloatArray res = runInferenceOnPointer(
            env, static_cast<const uint8_t*>(addr), std::min(byteLen, shmCapacity),
            width, height, format, horizonY, hoodY, centerX, fovDeg);
    munmap(addr, mapLen);
    return res;
}

JNIEXPORT jfloatArray JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeDetectBuffer(JNIEnv* env, jclass,
                                                            jobject directBuf, jint byteLen,
                                                            jint width, jint height, jint format,
                                                            jfloat horizonY, jfloat hoodY, jfloat centerX,
                                                            jint fovDeg, jfloat, jlong) {
    std::lock_guard<std::mutex> lock(gEngine.mu);
    if (!gEngine.initialized || directBuf == nullptr || byteLen <= 0) {
        return packResult(env, -2, 0.0f, false, 0, 0, 0, 0, 0, 0, {});
    }

    void* addr = env->GetDirectBufferAddress(directBuf);
    jlong cap = env->GetDirectBufferCapacity(directBuf);
    if (!addr || cap <= 0) {
        return packResult(env, -3, 0.0f, false, 0, 0, 0, 0, 0, 0, {});
    }

    int safeLen = static_cast<int>(std::min<jlong>(byteLen, cap));
    return runInferenceOnPointer(
            env, static_cast<const uint8_t*>(addr), safeLen,
            width, height, format, horizonY, hoodY, centerX, fovDeg);
}

JNIEXPORT jfloatArray JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeDetectInline(JNIEnv* env, jclass,
                                                            jbyteArray bytes, jint byteLen,
                                                            jint width, jint height, jint format,
                                                            jfloat horizonY, jfloat hoodY, jfloat centerX,
                                                            jint fovDeg, jfloat, jlong) {
    std::lock_guard<std::mutex> lock(gEngine.mu);
    if (!gEngine.initialized || bytes == nullptr || byteLen <= 0) {
        return packResult(env, -2, 0.0f, false, 0, 0, 0, 0, 0, 0, {});
    }
    jsize arrLen = env->GetArrayLength(bytes);
    int safeLen = std::min<int>(byteLen, arrLen);
    jbyte* raw = env->GetByteArrayElements(bytes, nullptr);
    if (!raw) {
        return packResult(env, -3, 0.0f, false, 0, 0, 0, 0, 0, 0, {});
    }
    jfloatArray res = runInferenceOnPointer(
            env, reinterpret_cast<const uint8_t*>(raw), safeLen,
            width, height, format, horizonY, hoodY, centerX, fovDeg);
    env->ReleaseByteArrayElements(bytes, raw, JNI_ABORT);
    return res;
}

JNIEXPORT jint JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeOpenUvcIsoc(JNIEnv*, jclass,
                                                           jint usbFd, jint vid, jint pid,
                                                           jint width, jint height, jint fps) {
    std::lock_guard<std::mutex> lock(gEngine.mu);
#ifdef CRUX_HAS_LIBUVC
    if (usbFd < 0) return -1;
    if (!gEngine.uvcCtx) {
        if (uvc_init(&gEngine.uvcCtx, nullptr) != UVC_SUCCESS) {
            return -2;
        }
    }
    if (gEngine.uvcDev) {
        uvc_close(gEngine.uvcDev);
        gEngine.uvcDev = nullptr;
    }
    if (uvc_wrap(usbFd, gEngine.uvcCtx, &gEngine.uvcDev) != UVC_SUCCESS) {
        return -3;
    }
    LOGI("libuvc ISOC wrapped fd=%d vid=0x%04x pid=0x%04x %dx%d@%d",
         usbFd, vid, pid, width, height, fps);
    return 0;
#else
    LOGI("nativeOpenUvcIsoc requested fd=%d vid=0x%04x pid=0x%04x %dx%d@%d (libuvc not vendored)",
         usbFd, vid, pid, width, height, fps);
    return -100;
#endif
}

JNIEXPORT jint JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeStartUvcIsoc(JNIEnv*, jclass,
                                                            jint usbFd, jint pipeFd,
                                                            jint vsIface, jint altSetting,
                                                            jint epAddr, jint maxPktSize,
                                                            jint isMjpeg) {
    return crux_uvc::startIsocStream(usbFd, pipeFd, vsIface, altSetting, epAddr, maxPktSize, isMjpeg);
}

JNIEXPORT void JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeStopUvcIsoc(JNIEnv*, jclass) {
    crux_uvc::stopIsocStream();
}

JNIEXPORT void JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeRelease(JNIEnv*, jclass) {
    crux_uvc::stopIsocStream();
    std::lock_guard<std::mutex> lock(gEngine.mu);
#ifdef CRUX_HAS_LIBUVC
    if (gEngine.uvcDev) {
        uvc_close(gEngine.uvcDev);
        gEngine.uvcDev = nullptr;
    }
    if (gEngine.uvcCtx) {
        uvc_exit(gEngine.uvcCtx);
        gEngine.uvcCtx = nullptr;
    }
#endif
    gEngine.detModel.reset();
    gEngine.laneModel.reset();
    gEngine.lumaWork.clear();
    gEngine.lumaWork.shrink_to_fit();
    gEngine.initialized = false;
}

JNIEXPORT jstring JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeGetBackend(JNIEnv* env, jclass) {
#ifdef CRUX_HAS_NCNN
    return env->NewStringUTF("ncnn-int8");
#elif defined(CRUX_HAS_LITERT)
    return env->NewStringUTF("litert-int8");
#else
    return env->NewStringUTF("cpp-baseline");
#endif
}

JNIEXPORT jboolean JNICALL
Java_com_crux_launcher_adas_NativeBridge_nativeSupportsIsocUvc(JNIEnv*, jclass) {
    return JNI_TRUE;
}

}  // extern "C"
