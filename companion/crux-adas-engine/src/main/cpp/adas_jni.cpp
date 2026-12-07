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
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#ifdef CRUX_HAS_NCNN
#include "net.h"
#include "cpu.h"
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
    ncnn::UnlockedPoolAllocator blobPool;
    ncnn::PoolAllocator workspacePool;
    std::string ncnnParamCopy;
    void* ncnnBinAligned = nullptr;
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

#ifdef CRUX_HAS_NCNN
struct RawBox {
    int cls;
    float score;
    float x1, y1, x2, y2; // in 0..320 input space
};

static inline int mapCocoToAdasClass(int cocoId, float& minScore, float& nominalWidthM) {
    switch (cocoId) {
        case 0: minScore = 0.38f; nominalWidthM = 0.58f; return CLS_PERSON;
        case 1: minScore = 0.36f; nominalWidthM = 0.72f; return CLS_BICYCLE;
        case 2: minScore = 0.36f; nominalWidthM = 1.80f; return CLS_CAR;
        case 3: minScore = 0.35f; nominalWidthM = 0.85f; return CLS_MOTORCYCLE;
        case 5: minScore = 0.38f; nominalWidthM = 2.50f; return CLS_BUS;
        case 7: minScore = 0.38f; nominalWidthM = 2.35f; return CLS_TRUCK;
        default: return -1;
    }
}

static void decodeNanoDetStride(const ncnn::Mat& clsPred, const ncnn::Mat& disPred,
                                int stride, int inW, int inH, std::vector<RawBox>& out) {
    if (clsPred.empty() || disPred.empty()) return;
    const int numGridX = inW / stride;
    const int numGridY = clsPred.h / std::max(1, numGridX);
    const int numClass = clsPred.w;
    const int regMax1 = disPred.w / 4;
    if (numGridX <= 0 || numGridY <= 0 || numClass < 8 || regMax1 < 2 || regMax1 > 32) return;

    static const int kRoadCocoIds[6] = {0, 1, 2, 3, 5, 7};

    for (int i = 0; i < numGridY; ++i) {
        for (int j = 0; j < numGridX; ++j) {
            const int idx = i * numGridX + j;
            const float* scores = clsPred.row(idx);

            int bestCoco = -1;
            int bestAdas = -1;
            float bestScore = 0.0f;
            for (int c = 0; c < 6; ++c) {
                int cocoId = kRoadCocoIds[c];
                if (cocoId >= numClass) continue;
                float minS = 0.5f, nomW = 1.8f;
                int adasCls = mapCocoToAdasClass(cocoId, minS, nomW);
                float s = scores[cocoId];
                if (s >= minS && s > bestScore) {
                    bestScore = s;
                    bestCoco = cocoId;
                    bestAdas = adasCls;
                }
            }
            if (bestCoco < 0 || bestAdas < 0) continue;

            // Pure C++ DFL softmax over 4 sides x regMax1 bins
            const float* disRow = disPred.row(idx);
            float ltrb[4];
            for (int k = 0; k < 4; ++k) {
                const float* side = disRow + k * regMax1;
                float maxV = side[0];
                for (int l = 1; l < regMax1; ++l) {
                    if (side[l] > maxV) maxV = side[l];
                }
                float sumExp = 0.0f;
                float expected = 0.0f;
                for (int l = 0; l < regMax1; ++l) {
                    float e = std::exp(side[l] - maxV);
                    sumExp += e;
                    expected += l * e;
                }
                ltrb[k] = (sumExp > 1e-6f ? (expected / sumExp) : 0.0f) * stride;
            }

            float cx = (j + 0.5f) * stride;
            float cy = (i + 0.5f) * stride;
            RawBox b {};
            b.cls = bestAdas;
            b.score = bestScore;
            b.x1 = clampf(cx - ltrb[0], 0.0f, static_cast<float>(inW));
            b.y1 = clampf(cy - ltrb[1], 0.0f, static_cast<float>(inH));
            b.x2 = clampf(cx + ltrb[2], 0.0f, static_cast<float>(inW));
            b.y2 = clampf(cy + ltrb[3], 0.0f, static_cast<float>(inH));
            if (b.x2 > b.x1 + 4.0f && b.y2 > b.y1 + 4.0f) {
                out.push_back(b);
            }
        }
    }
}

static float boxIou(const RawBox& a, const RawBox& b) {
    float ix1 = std::max(a.x1, b.x1);
    float iy1 = std::max(a.y1, b.y1);
    float ix2 = std::min(a.x2, b.x2);
    float iy2 = std::min(a.y2, b.y2);
    float iw = std::max(0.0f, ix2 - ix1);
    float ih = std::max(0.0f, iy2 - iy1);
    float inter = iw * ih;
    if (inter <= 0.0f) return 0.0f;
    float areaA = std::max(1.0f, (a.x2 - a.x1) * (a.y2 - a.y1));
    float areaB = std::max(1.0f, (b.x2 - b.x1) * (b.y2 - b.y1));
    return inter / (areaA + areaB - inter);
}

void analyzeNcnnNanoDet(const uint8_t* src, int byteLen, int w, int h, int format,
                        float horizonY, float hoodY, float centerX, int fovDeg,
                        std::vector<Detection>& detections,
                        bool& laneValid, float& laneConf,
                        float& leftTopX, float& leftBotX,
                        float& rightTopX, float& rightBotX,
                        float& curvature) {
    // Run lightweight lane scan first (keeps lane geometry active alongside neural objects)
    analyzeBaseline(src, byteLen, w, h, format,
                    horizonY, hoodY, centerX, fovDeg,
                    detections, laneValid, laneConf,
                    leftTopX, leftBotX, rightTopX, rightBotX, curvature);
    detections.clear();

    if (!src || byteLen <= 0 || w < 32 || h < 32) return;

    constexpr int kTarget = 320;
    ncnn::Mat in;
    if (format == FMT_RGB888 && byteLen >= w * h * 3) {
        in = (w == kTarget && h == kTarget)
                ? ncnn::Mat::from_pixels(src, ncnn::Mat::PIXEL_RGB2BGR, w, h)
                : ncnn::Mat::from_pixels_resize(src, ncnn::Mat::PIXEL_RGB2BGR, w, h, kTarget, kTarget);
    } else if (byteLen >= w * h) {
        in = (w == kTarget && h == kTarget)
                ? ncnn::Mat::from_pixels(src, ncnn::Mat::PIXEL_GRAY2BGR, w, h)
                : ncnn::Mat::from_pixels_resize(src, ncnn::Mat::PIXEL_GRAY2BGR, w, h, kTarget, kTarget);
    } else {
        return;
    }

    const float meanVals[3] = {103.53f, 116.28f, 123.675f};
    const float normVals[3] = {1.0f / 57.375f, 1.0f / 57.12f, 1.0f / 58.395f};
    in.substract_mean_normalize(meanVals, normVals);

    ncnn::Extractor ex = gEngine.ncnnDetNet.create_extractor();
    ex.input("input.1", in);

    std::vector<RawBox> proposals;
    proposals.reserve(64);
    const int strides[3] = {8, 16, 32};
    const char* clsNames[3] = {"cls_pred_stride_8", "cls_pred_stride_16", "cls_pred_stride_32"};
    const char* disNames[3] = {"dis_pred_stride_8", "dis_pred_stride_16", "dis_pred_stride_32"};

    for (int s = 0; s < 3; ++s) {
        ncnn::Mat clsPred, disPred;
        ex.extract(clsNames[s], clsPred);
        ex.extract(disNames[s], disPred);
        decodeNanoDetStride(clsPred, disPred, strides[s], kTarget, kTarget, proposals);
    }

    std::sort(proposals.begin(), proposals.end(),
              [](const RawBox& a, const RawBox& b) { return a.score > b.score; });

    // Class-agnostic NMS (IoU > 0.45) + road-plane sanity check
    std::vector<RawBox> kept;
    for (const auto& cand : proposals) {
        bool suppressed = false;
        for (const auto& k : kept) {
            if (boxIou(cand, k) > 0.45f) {
                suppressed = true;
                break;
            }
        }
        if (suppressed) continue;

        float nx1 = cand.x1 / kTarget;
        float ny1 = cand.y1 / kTarget;
        float nx2 = cand.x2 / kTarget;
        float ny2 = cand.y2 / kTarget;
        float bw = nx2 - nx1;
        float bh = ny2 - ny1;
        if (bw < 0.025f || bh < 0.025f) continue;
        // Reject detections floating completely in the sky above horizon
        if (ny2 < clampf(horizonY, 0.15f, 0.75f) - 0.06f) continue;

        kept.push_back(cand);
        if (static_cast<int>(kept.size()) >= MAX_OBJECTS) break;
    }

    const float fPx = focalPx(kTarget, fovDeg);
    for (const auto& b : kept) {
        float nx1 = b.x1 / kTarget;
        float ny1 = b.y1 / kTarget;
        float nx2 = b.x2 / kTarget;
        float ny2 = b.y2 / kTarget;
        float nomW = 1.80f;
        if (b.cls == CLS_PERSON) nomW = 0.58f;
        else if (b.cls == CLS_BICYCLE) nomW = 0.72f;
        else if (b.cls == CLS_MOTORCYCLE) nomW = 0.85f;
        else if (b.cls == CLS_BUS) nomW = 2.50f;
        else if (b.cls == CLS_TRUCK) nomW = 2.35f;

        float boxPxW = std::max(6.0f, b.x2 - b.x1);
        float zMeters = clampf((nomW * fPx) / boxPxW, 2.0f, 80.0f);
        float midX = 0.5f * (nx1 + nx2);
        float xMeters = ((midX - centerX) * kTarget * zMeters) / std::max(20.0f, fPx);

        Detection d {};
        d.id = gEngine.nextTrackId++;
        if (gEngine.nextTrackId > 100000) gEngine.nextTrackId = 1;
        d.cls = b.cls;
        d.score = b.score;
        d.x1 = nx1;
        d.y1 = ny1;
        d.x2 = nx2;
        d.y2 = ny2;
        d.xMeters = xMeters;
        d.zMeters = zMeters;
        detections.push_back(d);
    }
}
#endif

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
        analyzeNcnnNanoDet(ptr, byteLen, width, height, format,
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
    #ifdef CRUX_HAS_NCNN
    gEngine.ncnnDetNet.clear();
    gEngine.ncnnParamCopy.clear();
    if (gEngine.ncnnBinAligned) {
        free(gEngine.ncnnBinAligned);
        gEngine.ncnnBinAligned = nullptr;
    }
    gEngine.ncnnReady = false;
#endif
    gEngine.detModel.reset();
        gEngine.laneModel.reset();
        gEngine.initialized = false;
        LOGW("nativeInit failed: detOk=%d laneOk=%d", detOk ? 1 : 0, laneOk ? 1 : 0);
        return -1;
    }

    gEngine.initialized = true;
#ifdef CRUX_HAS_NCNN
    gEngine.ncnnDetNet.clear();
    if (gEngine.ncnnBinAligned) {
        free(gEngine.ncnnBinAligned);
        gEngine.ncnnBinAligned = nullptr;
    }
    gEngine.ncnnReady = false;
    if (gEngine.detModel.addr && gEngine.detModel.size > 16 &&
        std::memcmp(gEngine.detModel.addr, "CRUXNCN1", 8) == 0) {
        const auto* base = static_cast<const uint8_t*>(gEngine.detModel.addr);
        uint32_t paramLen = static_cast<uint32_t>(base[8])
                | (static_cast<uint32_t>(base[9]) << 8)
                | (static_cast<uint32_t>(base[10]) << 16)
                | (static_cast<uint32_t>(base[11]) << 24);
        uint32_t binLen = static_cast<uint32_t>(base[12])
                | (static_cast<uint32_t>(base[13]) << 8)
                | (static_cast<uint32_t>(base[14]) << 16)
                | (static_cast<uint32_t>(base[15]) << 24);
        if (paramLen > 0 && binLen > 0 &&
            16ULL + paramLen + binLen <= static_cast<uint64_t>(gEngine.detModel.size)) {
            gEngine.ncnnParamCopy.assign(reinterpret_cast<const char*>(base + 16), paramLen);
            // 64-byte aligned copy of .bin weights prevents ARM32 NEON SIGBUS on odd paramLen offsets
            void* alignedBuf = nullptr;
            if (posix_memalign(&alignedBuf, 64, binLen) == 0 && alignedBuf != nullptr) {
                std::memcpy(alignedBuf, base + 16 + paramLen, binLen);
                gEngine.ncnnBinAligned = alignedBuf;
                gEngine.blobPool.clear();
                gEngine.workspacePool.clear();
                gEngine.blobPool.set_size_compare_ratio(0.f);
                gEngine.workspacePool.set_size_compare_ratio(0.f);
                gEngine.ncnnDetNet.opt = ncnn::Option();
                gEngine.ncnnDetNet.opt.num_threads = 2; // Balanced for 2 GB quad-core head units
                gEngine.ncnnDetNet.opt.use_fp16_packed = false;
                gEngine.ncnnDetNet.opt.use_fp16_storage = false;
                gEngine.ncnnDetNet.opt.use_fp16_arithmetic = false;
                gEngine.ncnnDetNet.opt.blob_allocator = &gEngine.blobPool;
                gEngine.ncnnDetNet.opt.workspace_allocator = &gEngine.workspacePool;
                int rp = gEngine.ncnnDetNet.load_param_mem(gEngine.ncnnParamCopy.c_str());
                size_t rb = (rp == 0) ? gEngine.ncnnDetNet.load_model(static_cast<const unsigned char*>(alignedBuf)) : 0;
                gEngine.ncnnReady = (rp == 0 && rb > 0);
                LOGI("NCNN NanoDet init: rp=%d rb=%zu ready=%d", rp, rb, gEngine.ncnnReady ? 1 : 0);
            }
        }
    }
#endif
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
#ifdef CRUX_HAS_NCNN
    gEngine.ncnnDetNet.clear();
    gEngine.ncnnParamCopy.clear();
    if (gEngine.ncnnBinAligned) {
        free(gEngine.ncnnBinAligned);
        gEngine.ncnnBinAligned = nullptr;
    }
    gEngine.ncnnReady = false;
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
    return env->NewStringUTF(gEngine.ncnnReady ? "ncnn-nanodet-m" : "ncnn-baseline");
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
