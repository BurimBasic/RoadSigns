package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class RoadStore extends SQLiteOpenHelper {
    private static final int CANDIDATE_CAP = 500;

    RoadStore(Context context) {
        this(context, "roads.db");
    }

    RoadStore(Context context, String name) {
        super(context, name, null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE roads(a REAL, b REAL, c REAL, d REAL, f INTEGER, r INTEGER,"
                + " south REAL, north REAL, west REAL, east REAL)");
        db.execSQL("CREATE INDEX roads_south ON roads(south)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        throw new IllegalStateException("Unsupported roads database migration");
    }

    int replace(InputStream source) throws IOException {
        return replace(source, false);
    }

    int replace(InputStream source, boolean allowEmpty) throws IOException {
        if (source == null) throw new IOException("Cannot read input");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(source, "UTF-8"));
             SQLiteStatement row = db.compileStatement("INSERT INTO roads VALUES (?,?,?,?,?,?,?,?,?,?)")) {
            if (!"lat_a,lon_a,lat_b,lon_b,forward_kmh,backward_kmh".equals(reader.readLine())) {
                throw new IOException("Invalid roads CSV header");
            }
            db.delete("roads", null, null);
            int count = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                if (++count > 1000000) throw new IOException("Road database too large");
                String[] columns = line.split(",", -1);
                if (columns.length != 6) throw new IOException("Invalid roads CSV row " + count);
                RoadMatcher.Segment s = new RoadMatcher.Segment(
                        Double.parseDouble(columns[0]), Double.parseDouble(columns[1]),
                        Double.parseDouble(columns[2]), Double.parseDouble(columns[3]),
                        Integer.parseInt(columns[4]), Integer.parseInt(columns[5]));
                row.bindDouble(1, s.latA);
                row.bindDouble(2, s.lonA);
                row.bindDouble(3, s.latB);
                row.bindDouble(4, s.lonB);
                row.bindLong(5, s.forward);
                row.bindLong(6, s.backward);
                row.bindDouble(7, Math.min(s.latA, s.latB));
                row.bindDouble(8, Math.max(s.latA, s.latB));
                row.bindDouble(9, Math.min(s.lonA, s.lonB));
                row.bindDouble(10, Math.max(s.lonA, s.lonB));
                row.executeInsert();
            }
            if (count == 0 && !allowEmpty) throw new IOException("Empty road database");
            db.setTransactionSuccessful();
            return count;
        } finally {
            db.endTransaction();
        }
    }

    List<RoadMatcher.Segment> nearby(double lat, double lon) {
        if (Math.abs(lat) >= 89.9) return Collections.emptyList();
        double latRadius = 0.00025;
        double lonRadius = 0.00025 / Math.cos(Math.toRadians(lat));
        String[] params = {Double.toString(lat - latRadius - 0.01),
                Double.toString(lat + latRadius), Double.toString(lat - latRadius),
                Double.toString(lon + lonRadius), Double.toString(lon - lonRadius),
                Double.toString(lon + lonRadius - 360), Double.toString(lon - lonRadius - 360),
                Double.toString(lon + lonRadius + 360), Double.toString(lon - lonRadius + 360)};
        List<RoadMatcher.Segment> result = new ArrayList<>();
        String query = "SELECT a,b,c,d,f,r FROM roads WHERE south BETWEEN ? AND ? AND north>=?"
                + " AND ((west<=? AND east>=?) OR (west<=? AND east>=?) OR (west<=? AND east>=?))"
                + " LIMIT " + (CANDIDATE_CAP + 1);
        try (Cursor rows = getReadableDatabase().rawQuery(query, params)) {
            while (rows.moveToNext()) {
                if (result.size() == CANDIDATE_CAP) return Collections.emptyList();
                result.add(new RoadMatcher.Segment(rows.getDouble(0), rows.getDouble(1),
                        rows.getDouble(2), rows.getDouble(3), rows.getInt(4), rows.getInt(5)));
            }
        }
        return result;
    }
}
