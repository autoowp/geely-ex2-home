package com.ex2.launcher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;

/** Read-only: the current album/video art of the bridged apps (content://AUTHORITY/app number/n), for the car's bottom bar. */
public class ArtProvider extends ContentProvider {
    static final String AUTHORITY = "com.ex2.launcher.art";

    /** A number only: no other text from the Uri reaches the path. */
    static String file(String app) throws FileNotFoundException {
        try { return "art_" + Integer.parseInt(app) + ".jpg"; }
        catch (NumberFormatException e) { throw new FileNotFoundException(); }
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(new File(getContext().getCacheDir(), file(uri.getPathSegments().isEmpty() ? null : uri.getPathSegments().get(0))), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public String getType(Uri uri) { return "image/jpeg"; }
    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
