package com.nova.agent;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Minimal built-in FileProvider (the manual no-Gradle pipeline has no
 * androidx, so androidx.core.content.FileProvider is unavailable).
 * Serves ONLY files from Nova's private exports folder
 * (files/exports/) under content://com.nova.agent.files/<name>,
 * read-only, so exported .html files can be attached to the Android
 * share sheet with a temporary read grant.
 */
public class NovaFileProvider extends ContentProvider {
    static final String AUTHORITY = "com.nova.agent.files";

    private File resolve(Uri uri) {
        if (getContext() == null) return null;
        String name = uri.getLastPathSegment();
        if (name == null) return null;
        name = new File(name).getName();
        if (name.isEmpty()) return null;
        return new File(new File(getContext().getFilesDir(), "exports"), name);
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolve(uri);
        if (f == null || !f.exists()) throw new FileNotFoundException(String.valueOf(uri));
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String p = uri.getPath();
        if (p != null && p.endsWith(".html")) return "text/html";
        // v11 Scope B: installApk() hands nova-install.apk to Android's
        // package installer through this provider.
        if (p != null && p.endsWith(".apk")) return "application/vnd.android.package-archive";
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f = resolve(uri);
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        if (f != null && f.exists()) c.addRow(new Object[]{f.getName(), f.length()});
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
