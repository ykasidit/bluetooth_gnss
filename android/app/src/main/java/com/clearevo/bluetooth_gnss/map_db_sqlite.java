package com.clearevo.bluetooth_gnss;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** map_file.db on Android's SQLite: the picked MBTiles file opened read only (this app's copy of it, mbtiles_copy). */
final class map_db_sqlite implements map_file.db {
    static final String LOOKUP = "SELECT tile_data FROM tiles WHERE zoom_level = CAST(? AS INTEGER) AND tile_column = CAST(? AS INTEGER)"
            + " AND tile_row = CAST(? AS INTEGER)";

    final SQLiteDatabase d;

    map_db_sqlite(String path) {
        d = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
    }

    @Override
    public @Nullable String meta(String name) {
        try (Cursor c = d.rawQuery("SELECT value FROM metadata WHERE name = ?", new String[] {name})) {
            return c.moveToFirst() ? c.getString(0) : null;
        } catch (RuntimeException e) {
            return null; // no metadata table: the tiles tell
        }
    }

    @Override
    public List<String> plan() {
        final ArrayList<String> l = new ArrayList<>();
        try (Cursor c = d.rawQuery("EXPLAIN QUERY PLAN " + LOOKUP, new String[] {"0", "0", "0"})) {
            final int col = c.getColumnIndex("detail");
            while (c.moveToNext())
                l.add(col >= 0 ? c.getString(col) : "");
        }
        return l;
    }

    @Override
    public byte @Nullable [] tile(int z, long x, long row) {
        try (Cursor c = d.rawQuery(LOOKUP, new String[] {Integer.toString(z), Long.toString(x), Long.toString(row)})) {
            return c.moveToFirst() ? c.getBlob(0) : null;
        }
    }

    @Override
    public byte @Nullable [] any_tile() {
        try (Cursor c = d.rawQuery("SELECT tile_data FROM tiles LIMIT 1", null)) {
            return c.moveToFirst() ? c.getBlob(0) : null;
        }
    }

    @Override
    public int @Nullable [] zooms() {
        try (Cursor c = d.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null)) {
            if (!c.moveToFirst() || c.isNull(0) || c.isNull(1))
                return null;
            final int lo = c.getInt(0), hi = c.getInt(1);
            return lo >= 0 && hi <= 30 && lo <= hi ? new int[] {lo, hi} : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public void close() {
        try {
            d.close();
        } catch (RuntimeException e) {
            // already closed
        }
    }
}
