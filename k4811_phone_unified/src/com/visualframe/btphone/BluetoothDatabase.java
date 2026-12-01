package com.visualframe.btphone;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/** Stub compatibility provider matching OEM com.visualframe.btphone authority. */
public class BluetoothDatabase extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri uri, String[] proj, String sel, String[] selArgs, String sort) {
        return new MatrixCursor(proj != null ? proj : new String[]{"_id", "name", "number"});
    }
    @Override public String getType(Uri uri) { return "vnd.android.cursor.dir/vnd.btphone"; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String sel, String[] selArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String sel, String[] selArgs) { return 0; }
}
