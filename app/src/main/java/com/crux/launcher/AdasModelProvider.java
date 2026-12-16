package com.crux.launcher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

/**
 * Read-only ContentProvider serving verified ADAS model files inside files/adas/
 * strictly to Crux itself and the official Crux ADAS Companion Engine packages.
 */
public class AdasModelProvider extends ContentProvider {
    static final String PKG_COMPANION = "com.crux.launcher.adas";
    static final String PKG_COMPANION_DEBUG = "com.crux.launcher.adas.debug";

    static Uri uriFor(Context c, String fileName) {
        return Uri.parse("content://" + c.getPackageName() + ".adas/" + fileName);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        enforceCallerAllowed();
        if (mode == null || !"r".equals(mode)) {
            throw new SecurityException("AdasModelProvider is strictly read-only");
        }
        File target = resolveSafeModelFile(uri);
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        enforceCallerAllowed();
        String name = uri != null ? uri.getLastPathSegment() : null;
        if (AdasDownload.FILE_MANIFEST.equals(name) || AdasDownload.FILE_LYNE_MANIFEST.equals(name)) {
            return "application/json";
        }
        if (AdasDownload.FILE_DET_MODEL.equals(name) || AdasDownload.FILE_LANE_MODEL.equals(name)
                || AdasDownload.FILE_LYNE_DET.equals(name) || AdasDownload.FILE_LYNE_LANE.equals(name)) {
            return "application/octet-stream";
        }
        return null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        enforceCallerAllowed();
        File target;
        try {
            target = resolveSafeModelFile(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = target.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = target.length();
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        enforceCallerAllowed();
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        enforceCallerAllowed();
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        enforceCallerAllowed();
        throw new UnsupportedOperationException("Read-only provider");
    }

    private void enforceCallerAllowed() {
        Context ctx = getContext();
        if (ctx == null) throw new SecurityException("Provider context unavailable");

        int callingUid = Binder.getCallingUid();
        if (callingUid == Process.myUid()) return;

        PackageManager pm = ctx.getPackageManager();
        if (pm == null) throw new SecurityException("PackageManager unavailable");

        String[] uidPackages = pm.getPackagesForUid(callingUid);
        if (uidPackages == null || uidPackages.length == 0) {
            throw new SecurityException("Unknown calling UID: " + callingUid);
        }

        String ownPkg = ctx.getPackageName();
        if (Build.VERSION.SDK_INT >= 19) {
            String callingPkg = getCallingPackage();
            if (callingPkg != null) {
                if (!isAllowedPackage(callingPkg, ownPkg)) {
                    throw new SecurityException("Unauthorized calling package: " + callingPkg);
                }
                boolean matchesUid = false;
                for (String p : uidPackages) {
                    if (callingPkg.equals(p)) {
                        matchesUid = true;
                        break;
                    }
                }
                if (!matchesUid) {
                    throw new SecurityException("Calling package/UID mismatch: " + callingPkg);
                }
            }
        }

        for (String p : uidPackages) {
            if (!isAllowedPackage(p, ownPkg)) {
                throw new SecurityException("Unauthorized UID package: " + p);
            }
        }
    }

    private static boolean isAllowedPackage(String pkg, String ownPkg) {
        return ownPkg.equals(pkg) || PKG_COMPANION.equals(pkg) || PKG_COMPANION_DEBUG.equals(pkg);
    }

    private File resolveSafeModelFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) throw new FileNotFoundException("Invalid URI");

        List<String> segments = uri.getPathSegments();
        if (segments == null || segments.size() != 1) {
            throw new FileNotFoundException("Invalid ADAS model path");
        }
        String name = segments.get(0);
        if (!AdasDownload.isAllowlistedFile(name)) {
            throw new SecurityException("Access restricted to allowlisted ADAS models");
        }

        try {
            File baseDir = AdasDownload.dir(ctx).getCanonicalFile();
            File target = new File(baseDir, name).getCanonicalFile();
            File parent = target.getParentFile();
            if (parent == null || !parent.equals(baseDir) || !target.isFile()) {
                throw new FileNotFoundException("Model file not found: " + name);
            }
            return target;
        } catch (IOException e) {
            throw new FileNotFoundException("Failed to resolve model path");
        }
    }
}
