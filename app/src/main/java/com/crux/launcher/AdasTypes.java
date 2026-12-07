package com.crux.launcher;

import android.os.Build;

import android.graphics.Bitmap;

final class AdasTypes {
    private AdasTypes() { }

    static final int MODE_CAMERA  = 0;
    static final int MODE_ROAD_3D = 1;
    static final int MODE_REALITY = 2;

    static final int CLS_CAR        = 0;
    static final int CLS_TRUCK      = 1;
    static final int CLS_BUS        = 2;
    static final int CLS_MOTORCYCLE = 3;
    static final int CLS_BICYCLE    = 4;
    static final int CLS_PERSON     = 5;

    static final int FCW_NONE = 0, FCW_WARN = 1, FCW_CRITICAL = 2;
    static final int LDW_NONE = 0, LDW_LEFT = -1, LDW_RIGHT = 1;

    static final String SRC_AUTO = "auto", SRC_UVC = "uvc", SRC_CAM2 = "cam2", SRC_CAM1 = "cam1", SRC_DEMO = "demo";

    static final class Calibration {
        public final float horizonY;   // default 0.44f
        public final float hoodY;      // default 0.86f
        public final float centerX;    // default 0.50f
        public final int fovDeg;       // 90, 110, 130, 150 (default 120)

        public Calibration(float horizonY, float hoodY, float centerX, int fovDeg) {
            this.horizonY = horizonY;
            this.hoodY = hoodY;
            this.centerX = centerX;
            this.fovDeg = fovDeg;
        }

        public float focalPx(int frameW) {
            double halfRad = Math.toRadians(Math.max(60, Math.min(165, fovDeg)) * 0.5);
            return (float) ((frameW * 0.5) / Math.tan(halfRad));
        }
    }

    static final class DetectedObject {
        public int id;
        public int cls;
        public float score;
        public float x1, y1, x2, y2; // normalized [0..1]
        public float xMeters;        // +right, -left
        public float zMeters;        // forward distance (m)
        public float relSpeedMps;    // negative = closing
        public float ttcSec;
        public boolean inCorridor;
    }

    static final class LaneState {
        public boolean valid;
        public float confidence;
        public float leftTopX, leftBotX;
        public float rightTopX, rightBotX;
        public float curvature;
    }

    static final class FrameState {
        public long timestampMs;
        public float speedKmh;
        public int speedLimitKmh;
        public boolean tier2Active;
        public boolean thermalPaused;
        public String statusNote;
        public float fps;
        public float procMs;
        public LaneState lane = new LaneState();
        public DetectedObject[] objects = new DetectedObject[0];
        public int fcwLevel;
        public float leadDistM = Float.NaN;
        public float leadTtcS = Float.NaN;
        public int ldwSide;
        public boolean lvdaDeparted;
        public float autoHorizonSuggestionY = Float.NaN;
    }

    static final class VisionFrame {
        public static final int W = 160, H = 120;
        public static final int NN_W = 320, NN_H = 320;
        public final byte[] y8 = new byte[W * H];
        public byte[] rgb320 = Build.VERSION.SDK_INT >= 21 ? new byte[NN_W * NN_H * 3] : null;
        public int srcW = 640, srcH = 480;
        public long timestampMs;
    }

    interface Detector {
        boolean isAvailable();
        boolean isNeural();
        void detect(VisionFrame frame, Calibration cal, float speedKmh, FrameState out);
        void release();
    }

    interface FrameSink {
        VisionFrame acquireVisionFrame();
        void onVisionFrame(VisionFrame frame);
        void onPreviewBitmap(Bitmap bmp);
        void onCameraStatus(String status, boolean error);
    }

    static final class RealityWay {
        public boolean isBuilding;
        public int roadClass;      // 0..10 when !isBuilding
        public String name;
        public float[] xzMeters;   // interleaved [x0, z0, x1, z1, ...] in ego-relative meters
    }

    interface MapBridge {
        boolean hasMapFix();
        RealityWay[] queryWays(float radiusM);
        float[] activeRouteXZ();   // interleaved [x0, z0, ...] of Nav.active ahead, or null
        String nextStreetSummary();
    }
}
