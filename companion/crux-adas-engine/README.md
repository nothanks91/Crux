# Crux ADAS Engine (Companion APK)

Standalone, F-Droid-reproducible companion service (`com.crux.launcher.adas`) providing Tier 2 ADAS neural inference and optional `libuvc` isochronous USB camera support for **Crux** without adding native `.so` bloat or raising `minSdk 16` in the core launcher APK.

## Architecture & Security

1. **Zero Executable Downloads**: Crux downloads only verified model weights (`manifest.json`, `adas_det_int8.bin`, `adas_lane_int8.bin`) into app-private `files/adas/` via `AdasDownload`, checking SHA-256 digests before atomic rename.
2. **Strict Caller Verification**:
   - `AdasModelProvider` validates `Binder.getCallingUid()` / `getCallingPackage()` belongs to `com.crux.launcher.adas`, `com.crux.launcher.adas.debug`, or Crux itself.
   - `AdasEngineService` validates `Binder.getCallingUid()` belongs exclusively to `com.crux.launcher` or `com.crux.launcher.debug`.
3. **Zero-Copy Binder IPC (`AdasNeuralIpc`)**:
   - `DESCRIPTOR = "com.crux.launcher.adas.IAdasEngine"`
   - `TX_INIT = 1`: passes `MODE_READ_ONLY` model `ParcelFileDescriptor`s + shared frame buffer (`SharedMemory` on API 27+, `MemoryFile` ashmem FD on API 21–26).
   - `TX_DETECT_ASHMEM = 2`: runs native inference on the mapped frame and returns multi-class detections (`CLS_CAR..CLS_PERSON`) + lane geometry.
   - `TX_OPEN_UVC_ISOC = 3`: wraps a USB device FD (`ParcelFileDescriptor`) for `libuvc` isochronous UVC cameras when Android's pure-Java bulk streamer detects an ISOC-only webcam.
   - `TX_RELEASE = 4`, `TX_GET_INFO = 5`: lifecycle and capability inspection.

## `manifest.json` Schema

```json
{
  "version": "1.0.0",
  "files": {
    "adas_det_int8.bin": {
      "size": 2457600,
      "sha256": "<64-hex-lowercase-sha256>"
    },
    "adas_lane_int8.bin": {
      "size": 1048576,
      "sha256": "<64-hex-lowercase-sha256>"
    }
  }
}
```

## Building (F-Droid Reproducible)

This project builds cleanly as a standalone Gradle project with zero proprietary dependencies (`dependenciesInfo` disabled, unsigned release by default unless `CRUX_KEYSTORE` is exported):

```bash
cd companion/crux-adas-engine
gradle assembleRelease   # or ./gradlew assembleDebug from a wrapper
```

### Optional Vendored Backends (`third_party/`)

To enable NCNN, LiteRT, or `libuvc` ISOC UVC capture in reproducible builds, place clean upstream source trees in `<repo-root>/third_party/`:

- `third_party/ncnn/CMakeLists.txt` -> enables `-DCRUX_HAS_NCNN=1`
- `third_party/litert/CMakeLists.txt` -> enables `-DCRUX_HAS_LITERT=1`
- `third_party/libuvc/CMakeLists.txt` -> enables `-DCRUX_HAS_LIBUVC=1`

Without `third_party/` trees present, `adas_jni.cpp` compiles cleanly with its self-contained C++17 baseline detector and `mmap` ashmem/`SharedMemory` reader.
