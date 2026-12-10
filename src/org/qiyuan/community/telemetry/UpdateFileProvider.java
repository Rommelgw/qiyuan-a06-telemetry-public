package org.qiyuan.community.telemetry;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

public final class UpdateFileProvider extends ContentProvider {
    static final String AUTHORITY = "org.qiyuan.community.telemetry.update";
    private static final String FILE_NAME = "a06-update.apk";

    static Uri apkUri() {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(FILE_NAME).build();
    }

    static File apkFile(Context context) {
        return new File(context.getCacheDir(), FILE_NAME);
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public String getType(Uri uri) {
        requireApk(uri);
        return "application/vnd.android.package-archive";
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        requireApk(uri);
        if (!"r".equals(mode)) throw new FileNotFoundException("Read-only");
        Context context = getContext();
        if (context == null) throw new FileNotFoundException("Provider unavailable");
        return ParcelFileDescriptor.open(apkFile(context), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        requireApk(uri);
        MatrixCursor cursor = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        Context context = getContext();
        if (context == null) throw new IllegalStateException("Provider unavailable");
        File file = apkFile(context);
        cursor.addRow(new Object[]{FILE_NAME, file.isFile() ? file.length() : 0});
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    private static void requireApk(Uri uri) {
        if (!AUTHORITY.equals(uri.getAuthority()) || uri.getPathSegments().size() != 1
                || !FILE_NAME.equals(uri.getLastPathSegment())) {
            throw new IllegalArgumentException("Unknown update file");
        }
    }
}
