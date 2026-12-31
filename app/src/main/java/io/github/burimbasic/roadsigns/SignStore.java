package io.github.burimbasic.roadsigns;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.io.*;
import java.util.*;

final class SignStore extends SQLiteOpenHelper {
    SignStore(Context c) { super(c,"signs.db",null,1); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE signs(lat REAL NOT NULL, lon REAL NOT NULL, heading REAL NOT NULL, limit_kmh INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX signs_lat ON signs(lat)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion) {
        throw new IllegalStateException("Unsupported migration");
    }
    int replace(InputStream source) throws IOException {
        if (source == null) throw new IOException("Cannot read input");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        int count = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(source,"UTF-8"))) {
            if (!"lat,lon,approach_deg,limit_kmh".equals(r.readLine())) throw new IOException("Invalid CSV header");
            db.delete("signs",null,null);
            String line;
            while ((line = r.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                if (++count > 1000000) throw new IOException("Database too large");
                String[] a = line.split(",",-1);
                if (a.length != 4) throw new IOException("Invalid CSV row "+count);
                SignMatcher.Sign s = new SignMatcher.Sign(Double.parseDouble(a[0]), Double.parseDouble(a[1]), Double.parseDouble(a[2]), Integer.parseInt(a[3]));
                ContentValues v = new ContentValues();
                v.put("lat",s.lat); v.put("lon",s.lon); v.put("heading",s.approach); v.put("limit_kmh",s.limit);
                db.insertOrThrow("signs",null,v);
            }
            if (count == 0) throw new IOException("Empty database");
            db.setTransactionSuccessful();
            return count;
        } finally { db.endTransaction(); }
    }
    List<SignMatcher.Sign> nearby(double lat,double lon) {
        double dy=.001, dx=Math.min(180,.001/Math.max(.00001,Math.cos(Math.toRadians(lat))));
        ArrayList<SignMatcher.Sign> signs = new ArrayList<>();
        String where="lat BETWEEN ? AND ? AND (abs(lon-?) <= ? OR abs(lon-?) >= ?)";
        String[] args={String.valueOf(lat-dy),String.valueOf(lat+dy),String.valueOf(lon),String.valueOf(dx),String.valueOf(lon),String.valueOf(360-dx)};
        try (Cursor c = getReadableDatabase().query("signs",null,where,args,null,null,null,"501")) {
            while(c.moveToNext()) {
                if(signs.size()>=500) return Collections.emptyList();
                signs.add(new SignMatcher.Sign(c.getDouble(0),c.getDouble(1),c.getDouble(2),c.getInt(3)));
            }
        }
        return signs;
    }
}
