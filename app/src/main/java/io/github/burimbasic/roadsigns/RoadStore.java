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
        super(context, name, null, 4);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE roads(a REAL, b REAL, c REAL, d REAL, f INTEGER, r INTEGER,"
                + " south REAL, north REAL, west REAL, east REAL,"
                + " fo INTEGER NOT NULL DEFAULT 0, bo INTEGER NOT NULL DEFAULT 0,"
                + " fw INTEGER NOT NULL DEFAULT 0, bw INTEGER NOT NULL DEFAULT 0,"
                + " fs TEXT NOT NULL DEFAULT '', bs TEXT NOT NULL DEFAULT '',"
                + " fp TEXT NOT NULL DEFAULT '', bp TEXT NOT NULL DEFAULT '',"
                + " fc INTEGER NOT NULL DEFAULT 0, fm REAL NOT NULL DEFAULT 0,"
                + " bc INTEGER NOT NULL DEFAULT 0, bm REAL NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX roads_south ON roads(south)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        if (from < 2) {
            for (String col : new String[]{"fo", "bo", "fw", "bw"}) {
                db.execSQL("ALTER TABLE roads ADD COLUMN " + col + " INTEGER NOT NULL DEFAULT 0");
            }
        }
        if (from < 3) {
            for (String col : new String[]{"fs", "bs", "fp", "bp"}) {
                db.execSQL("ALTER TABLE roads ADD COLUMN " + col + " TEXT NOT NULL DEFAULT ''");
            }
        }
        if (from < 4) {
            for (String col : new String[]{"fc", "bc"}) db.execSQL("ALTER TABLE roads ADD COLUMN " + col + " INTEGER NOT NULL DEFAULT 0");
            for (String col : new String[]{"fm", "bm"}) db.execSQL("ALTER TABLE roads ADD COLUMN " + col + " REAL NOT NULL DEFAULT 0");
        }
    }

    int replace(InputStream source) throws IOException {
        return replace(source, false);
    }

    int replace(InputStream source, boolean allowEmpty) throws IOException {
        if (source == null) throw new IOException("Cannot read input");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(source, "UTF-8"));
             SQLiteStatement row = db.compileStatement("INSERT INTO roads (a,b,c,d,f,r,south,north,west,east,fo,bo,fw,bw,fs,bs,fp,bp,fc,fm,bc,bm) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            String header = reader.readLine();
            String legacy = "lat_a,lon_a,lat_b,lon_b,forward_kmh,backward_kmh";
            String withRules = legacy + ",forward_no_overtaking,backward_no_overtaking,"
                    + "forward_weight_tenths,backward_weight_tenths";
            String withSigns = withRules + ",forward_signs,backward_signs,forward_points,backward_points";
            boolean cameras = (withSigns + ",forward_camera,forward_camera_m,backward_camera,backward_camera_m").equals(header);
            boolean mapped = cameras || withSigns.equals(header);
            boolean extended = mapped || withRules.equals(header);
            if (!extended && !legacy.equals(header)) throw new IOException("Invalid roads CSV header");
            db.delete("roads", null, null);
            int count = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                if (++count > 1000000) throw new IOException("Road database too large");
                String[] columns = line.split(",", -1);
                if (columns.length != (cameras ? 18 : mapped ? 14 : extended ? 10 : 6)) throw new IOException("Invalid roads CSV row " + count);
                RoadMatcher.Segment s = new RoadMatcher.Segment(
                        Double.parseDouble(columns[0]), Double.parseDouble(columns[1]),
                        Double.parseDouble(columns[2]), Double.parseDouble(columns[3]),
                        new RoadRules(Integer.parseInt(columns[4]), extended && readFlag(columns[6]),
                                extended ? Integer.parseInt(columns[8]) : 0, RoadRules.mappedSigns(mapped ? columns[10] : "")),
                        new RoadRules(Integer.parseInt(columns[5]), extended && readFlag(columns[7]),
                                extended ? Integer.parseInt(columns[9]) : 0, RoadRules.mappedSigns(mapped ? columns[11] : "")),
                        RoadRules.mappedSigns(mapped ? columns[12] : ""), RoadRules.mappedSigns(mapped ? columns[13] : ""));
                row.bindDouble(1, s.latA);
                row.bindDouble(2, s.lonA);
                row.bindDouble(3, s.latB);
                row.bindDouble(4, s.lonB);
                row.bindLong(5, s.forward.speed);
                row.bindLong(6, s.backward.speed);
                row.bindDouble(7, Math.min(s.latA, s.latB));
                row.bindDouble(8, Math.max(s.latA, s.latB));
                row.bindDouble(9, Math.min(s.lonA, s.lonB));
                row.bindDouble(10, Math.max(s.lonA, s.lonB));
                row.bindLong(11, s.forward.noOvertaking ? 1 : 0);
                row.bindLong(12, s.backward.noOvertaking ? 1 : 0);
                row.bindLong(13, s.forward.weightTenths);
                row.bindLong(14, s.backward.weightTenths);
                row.bindString(15, RoadRules.encoded(s.forward.mapped));
                row.bindString(16, RoadRules.encoded(s.backward.mapped));
                row.bindString(17, RoadRules.encoded(s.forwardPoints));
                row.bindString(18, RoadRules.encoded(s.backwardPoints));
                row.bindLong(19, cameras ? Long.parseLong(columns[14]) : 0);
                row.bindDouble(20, cameras ? cameraMeters(columns[15]) : 0);
                row.bindLong(21, cameras ? Long.parseLong(columns[16]) : 0);
                row.bindDouble(22, cameras ? cameraMeters(columns[17]) : 0);
                row.executeInsert();
            }
            if (count == 0 && !allowEmpty) throw new IOException("Empty road database");
            db.setTransactionSuccessful();
            return count;
        } finally {
            db.endTransaction();
        }
    }

    private static double cameraMeters(String raw) throws IOException {
        double meters = Double.parseDouble(raw);
        if (!(meters >= 0 && meters <= CameraApproach.MAX_METERS * 2)) throw new IOException("Invalid camera distance");
        return meters;
    }

    private static CameraApproach readCamera(Cursor row, int column) {
        long id = row.getLong(column);
        return id == 0 ? null : new CameraApproach(id, row.getDouble(column + 1));
    }

    private static boolean readFlag(String value) throws IOException {
        if ("0".equals(value)) return false;
        if ("1".equals(value)) return true;
        throw new IOException("Invalid no-overtaking flag");
    }

    List<RoadMatcher.Segment> nearby(double lat, double lon) {
        if (Math.abs(lat) >= 89.9) return Collections.emptyList();
        List<RoadMatcher.Segment> area = nearby(lat, lon, 0.00135);
        if (area != null) return area;
        area = nearby(lat, lon, 0.00057);
        return area != null ? area : Collections.emptyList();
    }

    private List<RoadMatcher.Segment> nearby(double lat, double lon, double latRadius) {
        double lonRadius = latRadius / Math.cos(Math.toRadians(lat));
        String[] params = {Double.toString(lat - latRadius - 0.01),
                Double.toString(lat + latRadius), Double.toString(lat - latRadius),
                Double.toString(lon + lonRadius), Double.toString(lon - lonRadius),
                Double.toString(lon + lonRadius - 360), Double.toString(lon - lonRadius - 360),
                Double.toString(lon + lonRadius + 360), Double.toString(lon - lonRadius + 360)};
        List<RoadMatcher.Segment> result = new ArrayList<>();
        String query = "SELECT a,b,c,d,f,r,fo,bo,fw,bw,fs,bs,fp,bp,fc,fm,bc,bm FROM roads WHERE south BETWEEN ? AND ? AND north>=?"
                + " AND ((west<=? AND east>=?) OR (west<=? AND east>=?) OR (west<=? AND east>=?))"
                + " LIMIT " + (CANDIDATE_CAP + 1);
        try (Cursor rows = getReadableDatabase().rawQuery(query, params)) {
            while (rows.moveToNext()) {
                if (result.size() == CANDIDATE_CAP) return null;
                result.add(new RoadMatcher.Segment(rows.getDouble(0), rows.getDouble(1),
                        rows.getDouble(2), rows.getDouble(3), new RoadRules(rows.getInt(4), rows.getInt(6) == 1, rows.getInt(8), RoadRules.mappedSigns(rows.getString(10))),
                        new RoadRules(rows.getInt(5), rows.getInt(7) == 1, rows.getInt(9), RoadRules.mappedSigns(rows.getString(11))),
                        RoadRules.mappedSigns(rows.getString(12)), RoadRules.mappedSigns(rows.getString(13)),
                        readCamera(rows, 14), readCamera(rows, 16)));
            }
        }
        return result;
    }
}
