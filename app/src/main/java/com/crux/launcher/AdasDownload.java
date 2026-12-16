package com.crux.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Resumable HTTPS model pack downloader for ADAS Tier 2 (API 21+ companion engine).
 *
 * Downloads only allowlisted data files (manifest.json, adas_det_int8.bin, adas_lane_int8.bin)
 * into app-private files/adas/ using Net (TLS 1.2 + bundled roots on Android 4.x),
 * HTTP Range .part files, and strict SHA-256 verification before atomic rename.
 * Zero executable code (.dex/.so/.apk/.jar) is ever downloaded or accepted.
 */
public class AdasDownload {
    static final String DEFAULT_BASE_URL = "https://github.com/nothanks91/Crux/releases/download/adas-models-v1/";

    static final String PREF_MODEL_PACK = "adas_model_pack";
    static final String PACK_LYNE = "lyne";
    static final String PACK_CRUX = "crux";

    static final String FILE_MANIFEST = "manifest.json";
    static final String FILE_DET_MODEL = "adas_det_int8.bin";
    static final String FILE_LANE_MODEL = "adas_lane_int8.bin";

    static final String FILE_LYNE_MANIFEST = "manifest_lyne.json";
    static final String FILE_LYNE_DET = "lyne_det_int8.tflite";
    static final String FILE_LYNE_LANE = "lyne_lane_int8.tflite";

    private static final String PREFS = "launcher";
    private static final String PREF_URL = "adas_model_url";
    private static final String PREF_PAUSED = "adas_dl_paused";
    private static final String PREF_ACTIVE_FILE = "adas_dl_file";
    private static final String PREF_DONE = "adas_dl_done";
    private static final String PREF_TOTAL = "adas_dl_total";
    private static final String PREF_ETAG = "adas_dl_etag";
    private static final String PREF_DET_SHA = "adas_dl_det_sha";
    private static final String PREF_LANE_SHA = "adas_dl_lane_sha";

    private static final int MAX_REDIRECTS = 6;
    private static final int TIMEOUT_MS = 20000;
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static volatile boolean running;
    private static volatile boolean stopRequested;
    private static volatile long doneBytes;
    private static volatile long totalBytes;
    private static volatile long speedBps;
    private static volatile String currentFile;
    private static volatile String lastErr;

    private static final class ManifestSpec {
        String detSha256;
        String laneSha256;
        long detSize;
        long laneSize;
    }

    static File dir(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "adas");
    }

    public static String selectedPack(Context c) {
        if (c == null) return PACK_LYNE;
        SharedPreferences p = c.getApplicationContext().getSharedPreferences(PREFS, 0);
        String saved = p.getString(PREF_MODEL_PACK, null);
        if (PACK_CRUX.equals(saved)) return PACK_CRUX;
        if (PACK_LYNE.equals(saved)) return PACK_LYNE;
        File cruxDet = new File(dir(c), FILE_DET_MODEL);
        return cruxDet.isFile() && cruxDet.length() > 0 ? PACK_CRUX : PACK_LYNE;
    }

    public static void setSelectedPack(Context c, String pack) {
        if (c == null) return;
        String clean = PACK_CRUX.equals(pack) ? PACK_CRUX : PACK_LYNE;
        c.getApplicationContext().getSharedPreferences(PREFS, 0)
                .edit().putString(PREF_MODEL_PACK, clean).apply();
    }

    public static String packLabel(String pack) {
        return PACK_CRUX.equals(pack) ? "Crux NanoDet-m (NCNN)" : "Lyne-ADAS (YOLOv8n + TwinLiteNet)";
    }

    static String manifestName(Context c) {
        return PACK_CRUX.equals(selectedPack(c)) ? FILE_MANIFEST : FILE_LYNE_MANIFEST;
    }

    static String detModelName(Context c) {
        return PACK_CRUX.equals(selectedPack(c)) ? FILE_DET_MODEL : FILE_LYNE_DET;
    }

    static String laneModelName(Context c) {
        return PACK_CRUX.equals(selectedPack(c)) ? FILE_LANE_MODEL : FILE_LYNE_LANE;
    }

    static String detSha(Context c) {
        if (c == null) return "";
        SharedPreferences p = c.getApplicationContext().getSharedPreferences(PREFS, 0);
        String pack = selectedPack(c);
        String v = p.getString(PREF_DET_SHA + "_" + pack, "");
        return v.length() > 0 || !PACK_CRUX.equals(pack) ? v : p.getString(PREF_DET_SHA, "");
    }

    static String laneSha(Context c) {
        if (c == null) return "";
        SharedPreferences p = c.getApplicationContext().getSharedPreferences(PREFS, 0);
        String pack = selectedPack(c);
        String v = p.getString(PREF_LANE_SHA + "_" + pack, "");
        return v.length() > 0 || !PACK_CRUX.equals(pack) ? v : p.getString(PREF_LANE_SHA, "");
    }

    static File manifestFile(Context c) {
        return new File(dir(c), manifestName(c));
    }

    static File detModelFile(Context c) {
        return new File(dir(c), detModelName(c));
    }

    static File laneModelFile(Context c) {
        return new File(dir(c), laneModelName(c));
    }

    static boolean isAllowlistedFile(String name) {
        return FILE_MANIFEST.equals(name) || FILE_DET_MODEL.equals(name) || FILE_LANE_MODEL.equals(name)
                || FILE_LYNE_MANIFEST.equals(name) || FILE_LYNE_DET.equals(name) || FILE_LYNE_LANE.equals(name);
    }

    static boolean isRunning() {
        return running;
    }

    static boolean isPaused(Context c) {
        if (running || c == null) return false;
        String detName = detModelName(c);
        String laneName = laneModelName(c);
        String manName = manifestName(c);
        File d = dir(c);
        if (new File(d, detName + ".part").exists() || new File(d, laneName + ".part").exists()) return true;
        SharedPreferences p = c.getApplicationContext().getSharedPreferences(PREFS, 0);
        String active = p.getString(PREF_ACTIVE_FILE, "");
        return p.getBoolean(PREF_PAUSED, false)
                && (detName.equals(active) || laneName.equals(active) || manName.equals(active));
    }

    static int percent() {
        long t = totalBytes;
        return t > 0 ? (int) Math.min(100, (doneBytes * 100L) / t) : 0;
    }

    static String error() {
        return lastErr;
    }

    /** Fast readiness check: manifest + both INT8 model binaries exist, are non-empty, and match manifest sizes. */
    public static boolean isReady(Context c) {
        if (c == null) return false;
        File man = manifestFile(c);
        File det = detModelFile(c);
        File lane = laneModelFile(c);
        if (!man.isFile() || !det.isFile() || !lane.isFile()) return false;
        if (man.length() <= 0 || det.length() <= 0 || lane.length() <= 0) return false;
        try {
            ManifestSpec spec = parseManifest(readBytes(man, 256 * 1024), detModelName(c), laneModelName(c));
            if (spec == null) return false;
            if (spec.detSize > 0 && det.length() != spec.detSize) return false;
            if (spec.laneSize > 0 && lane.length() != spec.laneSize) return false;
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Human-readable localized status string for ADAS settings UI. */
    public static String status(Context c) {
        if (c == null) return "";
        if (running) {
            String f = currentFile != null ? currentFile : detModelName(c);
            String base = I18n.t("Downloading") + " " + f + " · " + percent() + "%";
            if (totalBytes > 0) base += " (" + mb(doneBytes) + " / " + mb(totalBytes) + ")";
            if (speedBps > 0) base += " · " + Math.round(speedBps / 1024.0) + " KB/s";
            return base;
        }
        if (isReady(c)) {
            long total = detModelFile(c).length() + laneModelFile(c).length();
            return I18n.t("Ready") + " (" + mb(total) + ")";
        }
        if (isPaused(c)) {
            SharedPreferences p = c.getApplicationContext().getSharedPreferences(PREFS, 0);
            long d = p.getLong(PREF_DONE, 0);
            long t = p.getLong(PREF_TOTAL, 0);
            String s = I18n.t("Download paused");
            if (t > 0) s += " · " + Math.min(100, (d * 100L) / t) + "%";
            if (lastErr != null && lastErr.length() > 0) s += " · " + lastErr;
            return s;
        }
        if (lastErr != null && lastErr.length() > 0) {
            return I18n.t("Error") + ": " + lastErr;
        }
        return I18n.t("Not downloaded");
    }

    /** Starts or resumes downloading manifest.json + INT8 detection/lane model binaries. */
    public static synchronized void start(Context ctx, final Runnable cb) {
        if (ctx == null || running) return;
        final Context c = ctx.getApplicationContext();
        final SharedPreferences p = c.getSharedPreferences(PREFS, 0);
        running = true;
        stopRequested = false;
        lastErr = null;
        speedBps = 0;
        p.edit().putBoolean(PREF_PAUSED, false).apply();

        new Thread(new Runnable() {
            @Override
            public void run() {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                Net.init(c);
                try {
                    final String pack = selectedPack(c);
                    final String manName = manifestName(c);
                    final String detName = detModelName(c);
                    final String laneName = laneModelName(c);
                    String baseUrl = normalizeBaseUrl(p.getString(PREF_URL, DEFAULT_BASE_URL));
                    File root = dir(c);
                    if (!root.isDirectory() && !root.mkdirs()) {
                        throw new IOException("Cannot create adas directory");
                    }

                    // 1. Download and validate manifest
                    currentFile = manName;
                    notifyCallback(cb);
                    File manFile = new File(root, manName);
                    File manPart = new File(root, manName + ".part");
                    downloadFile(c, p, baseUrl + manName, manPart, false, cb);
                    if (stopRequested) return;
                    byte[] manBytes = readBytes(manPart, 256 * 1024);
                    ManifestSpec spec = parseManifest(manBytes, detName, laneName);
                    if (spec == null) {
                        manPart.delete();
                        throw new IOException("Invalid " + manName);
                    }
                    atomicReplace(manPart, manFile);

                    // If manifest changed hashes, discard stale .part/.bin/.tflite files for that model
                    String detKey = PREF_DET_SHA + "_" + pack;
                    String laneKey = PREF_LANE_SHA + "_" + pack;
                    String prevDetSha = p.getString(detKey, PACK_CRUX.equals(pack) ? p.getString(PREF_DET_SHA, "") : "");
                    if (prevDetSha.length() > 0 && !prevDetSha.equalsIgnoreCase(spec.detSha256)) {
                        new File(root, detName + ".part").delete();
                        new File(root, detName).delete();
                    }
                    String prevLaneSha = p.getString(laneKey, PACK_CRUX.equals(pack) ? p.getString(PREF_LANE_SHA, "") : "");
                    if (prevLaneSha.length() > 0 && !prevLaneSha.equalsIgnoreCase(spec.laneSha256)) {
                        new File(root, laneName + ".part").delete();
                        new File(root, laneName).delete();
                    }
                    SharedPreferences.Editor ed = p.edit().putString(detKey, spec.detSha256).putString(laneKey, spec.laneSha256);
                    if (PACK_CRUX.equals(pack)) ed.putString(PREF_DET_SHA, spec.detSha256).putString(PREF_LANE_SHA, spec.laneSha256);
                    ed.apply();

                    // 2. Download + verify detection model
                    downloadAndVerifyModel(c, p, baseUrl, root, detName, spec.detSha256, spec.detSize, cb);
                    if (stopRequested) return;

                    // 3. Download + verify lane/drivable model
                    downloadAndVerifyModel(c, p, baseUrl, root, laneName, spec.laneSha256, spec.laneSize, cb);
                    if (stopRequested) return;

                    p.edit().remove(PREF_PAUSED).remove(PREF_ACTIVE_FILE).remove(PREF_DONE)
                            .remove(PREF_TOTAL).remove(PREF_ETAG).apply();
                    lastErr = null;
                } catch (Throwable e) {
                    if (!stopRequested) {
                        String msg = e.getMessage();
                        if (e instanceof java.net.UnknownHostException) msg = I18n.t("no internet");
                        lastErr = (msg != null && msg.length() > 0) ? msg : e.getClass().getSimpleName();
                    }
                } finally {
                    if (stopRequested) {
                        p.edit().putBoolean(PREF_PAUSED, true).apply();
                    }
                    running = false;
                    speedBps = 0;
                    notifyCallback(cb);
                }
            }
        }, "Crux-AdasDownload").start();
    }

    /** Pauses active download while keeping .part files for resume. */
    public static void pause(Context c) {
        stopRequested = true;
        if (c != null) {
            c.getApplicationContext().getSharedPreferences(PREFS, 0)
                    .edit().putBoolean(PREF_PAUSED, true).apply();
        }
    }

    /** Cancels any active download and deletes all downloaded ADAS models and .part files. */
    public static void deleteModels(Context c) {
        stopRequested = true;
        if (c == null) return;
        Context app = c.getApplicationContext();
        File root = dir(app);
        String pack = selectedPack(app);
        String manName = manifestName(app);
        String detName = detModelName(app);
        String laneName = laneModelName(app);
        String[] names = {
            manName, detName, laneName,
            manName + ".part", detName + ".part", laneName + ".part",
            manName + ".old", detName + ".old", laneName + ".old"
        };
        for (String n : names) {
            try { new File(root, n).delete(); } catch (Throwable ignored) { }
        }
        lastErr = null;
        doneBytes = 0;
        totalBytes = 0;
        speedBps = 0;
        SharedPreferences.Editor ed = app.getSharedPreferences(PREFS, 0).edit()
                .remove(PREF_PAUSED).remove(PREF_ACTIVE_FILE).remove(PREF_DONE)
                .remove(PREF_TOTAL).remove(PREF_ETAG)
                .remove(PREF_DET_SHA + "_" + pack).remove(PREF_LANE_SHA + "_" + pack);
        if (PACK_CRUX.equals(pack)) ed.remove(PREF_DET_SHA).remove(PREF_LANE_SHA);
        ed.apply();
    }

    private static void downloadAndVerifyModel(Context c, SharedPreferences p, String baseUrl,
                                               File root, String fileName, String expectedSha256,
                                               long expectedSize, Runnable cb) throws Exception {
        if (!isAllowlistedFile(fileName)) throw new SecurityException("Blocked file: " + fileName);
        File dest = new File(root, fileName);
        if (dest.isFile() && dest.length() > 0 && (expectedSize <= 0 || dest.length() == expectedSize)) {
            if (sha256Hex(dest).equalsIgnoreCase(expectedSha256)) {
                return;
            }
            dest.delete();
        }

        currentFile = fileName;
        totalBytes = expectedSize;
        p.edit().putString(PREF_ACTIVE_FILE, fileName).apply();

        File part = new File(root, fileName + ".part");
        int fails = 0;
        while (!stopRequested) {
            try {
                downloadFile(c, p, baseUrl + fileName, part, true, cb);
                break;
            } catch (IOException e) {
                if (stopRequested || ++fails > 5) throw e;
                lastErr = I18n.t("offline, retrying…");
                notifyCallback(cb);
                for (int i = 0; i < fails * 3 && !stopRequested; i++) {
                    try { Thread.sleep(1000); } catch (InterruptedException ie) { break; }
                }
                lastErr = null;
            }
        }
        if (stopRequested) return;

        if (expectedSize > 0 && part.length() != expectedSize) {
            part.delete();
            throw new IOException("Size mismatch for " + fileName);
        }
        String actualSha = sha256Hex(part);
        if (!actualSha.equalsIgnoreCase(expectedSha256)) {
            part.delete();
            throw new IOException("SHA-256 mismatch for " + fileName);
        }
        atomicReplace(part, dest);
    }

    private static void downloadFile(Context c, SharedPreferences p, String fileUrl,
                                     File part, boolean resumable, Runnable cb) throws Exception {
        String etagKey = PREF_ETAG + "_" + part.getName();
        long from = (resumable && part.isFile()) ? part.length() : 0L;
        String etag = resumable ? p.getString(etagKey, null) : null;
        if (!resumable && part.exists()) part.delete();

        HttpURLConnection conn = null;
        try {
            conn = openWithRedirects(fileUrl, from, etag);
            int code = conn.getResponseCode();
            if (resumable && code == 416 && from > 0) {
                doneBytes = from;
                totalBytes = Math.max(totalBytes, from);
                return;
            }
            if (code != 200 && code != 206) {
                throw new IOException("HTTP " + code);
            }

            String newTag = conn.getHeaderField("ETag");
            if (code == 200) {
                from = 0L;
            } else if (etag != null && newTag != null && !etag.equals(newTag)) {
                conn.disconnect();
                conn = null;
                new RandomAccessFile(part, "rw").setLength(0L);
                p.edit().remove(etagKey).apply();
                from = 0L;
                conn = openWithRedirects(fileUrl, 0L, null);
                int retryCode = conn.getResponseCode();
                if (retryCode != 200 && retryCode != 206) throw new IOException("HTTP " + retryCode);
                newTag = conn.getHeaderField("ETag");
            }

            long contentLen = parseLong(conn.getHeaderField("Content-Length"));
            long expectedTotal = contentLen >= 0 ? from + contentLen : totalBytes;
            if (expectedTotal > 0) totalBytes = expectedTotal;

            long avail = freeBytes(part.getParentFile());
            if (avail >= 0 && expectedTotal > 0 && avail < (expectedTotal - from) + 8L * 1024 * 1024) {
                throw new IOException(I18n.t("not enough storage space"));
            }

            if (resumable) {
                p.edit().putString(etagKey, newTag).putLong(PREF_TOTAL, totalBytes).apply();
            }

            RandomAccessFile out = new RandomAccessFile(part, "rw");
            InputStream in = null;
            try {
                out.setLength(from);
                out.seek(from);
                in = conn.getInputStream();
                byte[] buf = new byte[32 * 1024];
                doneBytes = from;
                long t0 = System.currentTimeMillis();
                long b0 = from;
                long lastCb = 0;
                int n;
                while (!stopRequested && (n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    doneBytes += n;
                    long now = System.currentTimeMillis();
                    if (now - t0 >= 1500) {
                        speedBps = (doneBytes - b0) * 1000L / Math.max(1L, now - t0);
                        t0 = now;
                        b0 = doneBytes;
                        if (resumable) p.edit().putLong(PREF_DONE, doneBytes).apply();
                    }
                    if (cb != null && now - lastCb >= 500) {
                        lastCb = now;
                        notifyCallback(cb);
                    }
                }
            } finally {
                if (in != null) try { in.close(); } catch (Throwable ignored) { }
                try { out.close(); } catch (Throwable ignored) { }
            }
            if (resumable) p.edit().putLong(PREF_DONE, doneBytes).apply();
            if (!stopRequested && expectedTotal > 0 && doneBytes < expectedTotal) {
                throw new IOException(I18n.t("download interrupted"));
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static HttpURLConnection openWithRedirects(String url, long from, String etag) throws Exception {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!current.startsWith("https://") && !current.startsWith("http://")) {
                throw new SecurityException("Unsupported URL scheme");
            }
            HttpURLConnection c = Net.open(current, TIMEOUT_MS);
            c.setInstanceFollowRedirects(false);
            if (from > 0) {
                c.setRequestProperty("Range", "bytes=" + from + "-");
                if (etag != null && etag.length() > 0) {
                    c.setRequestProperty("If-Range", etag);
                }
            }
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || loc.length() == 0) throw new IOException("Empty redirect");
                current = new java.net.URL(new java.net.URL(current), loc).toString();
                continue;
            }
            return c;
        }
        throw new IOException("Too many redirects");
    }

    private static ManifestSpec parseManifest(byte[] bytes, String detName, String laneName) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            JSONObject root = new JSONObject(new String(bytes, "UTF-8"));
            ManifestSpec spec = new ManifestSpec();

            JSONObject filesObj = root.optJSONObject("files");
            if (filesObj != null) {
                JSONObject det = filesObj.optJSONObject(detName);
                JSONObject lane = filesObj.optJSONObject(laneName);
                if (det != null) {
                    spec.detSha256 = det.optString("sha256", "");
                    spec.detSize = det.optLong("size", 0L);
                }
                if (lane != null) {
                    spec.laneSha256 = lane.optString("sha256", "");
                    spec.laneSize = lane.optLong("size", 0L);
                }
            }

            if (isEmpty(spec.detSha256)) {
                JSONObject det = root.optJSONObject(detName);
                if (det != null) {
                    spec.detSha256 = det.optString("sha256", "");
                    spec.detSize = det.optLong("size", 0L);
                }
            }
            if (isEmpty(spec.laneSha256)) {
                JSONObject lane = root.optJSONObject(laneName);
                if (lane != null) {
                    spec.laneSha256 = lane.optString("sha256", "");
                    spec.laneSize = lane.optLong("size", 0L);
                }
            }

            if (isEmpty(spec.detSha256) || isEmpty(spec.laneSha256)) {
                JSONArray arr = root.optJSONArray("models");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject item = arr.optJSONObject(i);
                        if (item == null) continue;
                        String n = item.optString("name", "");
                        if (n.endsWith(".dex") || n.endsWith(".so") || n.endsWith(".apk") || n.endsWith(".jar")) {
                            return null;
                        }
                        if (detName.equals(n)) {
                            spec.detSha256 = item.optString("sha256", "");
                            spec.detSize = item.optLong("size", 0L);
                        } else if (laneName.equals(n)) {
                            spec.laneSha256 = item.optString("sha256", "");
                            spec.laneSize = item.optLong("size", 0L);
                        }
                    }
                }
            }

            if (isEmpty(spec.detSha256)) spec.detSha256 = root.optString("det_sha256", "");
            if (isEmpty(spec.laneSha256)) spec.laneSha256 = root.optString("lane_sha256", "");
            if (spec.detSize <= 0) spec.detSize = root.optLong("det_size", 0L);
            if (spec.laneSize <= 0) spec.laneSize = root.optLong("lane_size", 0L);

            if (!isValidSha256(spec.detSha256) || !isValidSha256(spec.laneSha256)) return null;
            return spec;
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean isValidSha256(String s) {
        if (s == null || s.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char ch = s.charAt(i);
            boolean hex = (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
            if (!hex) return false;
        }
        return true;
    }

    private static String sha256Hex(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally {
            in.close();
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(64);
        for (byte b : digest) {
            int v = b & 0xFF;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    private static void atomicReplace(File part, File dest) throws IOException {
        File backup = new File(dest.getAbsolutePath() + ".old");
        if (backup.exists()) backup.delete();
        if (dest.exists() && !dest.renameTo(backup)) {
            if (!dest.delete()) throw new IOException("Cannot replace " + dest.getName());
        }
        if (!part.renameTo(dest)) {
            if (backup.exists()) backup.renameTo(dest);
            throw new IOException("Cannot finalize " + dest.getName());
        }
        if (backup.exists()) backup.delete();
    }

    private static byte[] readBytes(File f, int maxBytes) throws IOException {
        if (f.length() > maxBytes) throw new IOException("File too large: " + f.getName());
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) f.length());
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static String normalizeBaseUrl(String raw) {
        String u = (raw == null || raw.trim().length() == 0) ? DEFAULT_BASE_URL : raw.trim();
        if (!u.startsWith("https://") && !u.startsWith("http://")) u = DEFAULT_BASE_URL;
        return u.endsWith("/") ? u : (u + "/");
    }

    private static long freeBytes(File dir) {
        try {
            StatFs st = new StatFs(dir.getAbsolutePath());
            if (android.os.Build.VERSION.SDK_INT >= 18) return st.getAvailableBytes();
            return (long) st.getAvailableBlocks() * st.getBlockSize();
        } catch (Throwable e) {
            return -1L;
        }
    }

    private static long parseLong(String s) {
        try { return s == null ? -1L : Long.parseLong(s.trim()); } catch (NumberFormatException e) { return -1L; }
    }

    private static boolean isEmpty(String s) {
        return s == null || s.length() == 0;
    }

    private static String mb(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024));
        }
        return Math.max(1L, Math.round(bytes / (1024.0 * 1024))) + " MB";
    }

    private static void notifyCallback(final Runnable cb) {
        if (cb != null) UI.post(cb);
    }
}
