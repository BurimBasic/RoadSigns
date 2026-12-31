package io.github.burimbasic.roadsigns;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class SignArtwork {
    private static SignArtwork catalog;
    private final Map<String, byte[]> images = new LinkedHashMap<>();
    private final LruCache<String, Bitmap> decoded = new LruCache<String, Bitmap>(2 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getByteCount(); }
    };

    static synchronized SignArtwork load(Context context) {
        if (catalog == null) catalog = new SignArtwork(context);
        return catalog;
    }

    private SignArtwork(Context context) {
        for (int group = 1; group <= 8; group++) {
            try (ZipInputStream zip = new ZipInputStream(context.getAssets().open("pdd-signs-" + group + ".zip"))) {
                byte[] buffer = new byte[8192];
                for (ZipEntry file; (file = zip.getNextEntry()) != null; ) {
                    String name = file.getName();
                    if (file.isDirectory() || !name.endsWith(".png")) continue;
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    for (int count; (count = zip.read(buffer)) != -1; ) bytes.write(buffer, 0, count);
                    images.put(name.substring(0, name.length() - 4), bytes.toByteArray());
                }
            } catch (IOException e) {
                Log.e("RoadSigns", "Could not read the bundled sign illustrations for group " + group, e);
            }
        }
    }

    String visualId(String sign) {
        String legend = numericLegend(sign);
        if (sign.startsWith("city_") || RoadRules.PAID_PARKING.equals(sign)
                || RoadRules.UNKNOWN_RAILWAY_CROSSING.equals(sign)) return sign;
        return legend == null ? code(sign) : template(sign) + "#" + legend;
    }

    boolean canDisplay(String sign) {
        if (RoadRules.UNKNOWN_RAILWAY_CROSSING.equals(sign)) return true;
        if (RoadRules.PAID_PARKING.equals(sign)) return images.containsKey("6.4") && images.containsKey("8.8");
        String template = template(sign);
        if (!template.isEmpty()) return images.containsKey(template);
        return numericLegend(sign) != null || images.containsKey(code(sign));
    }

    Bitmap bitmap(String id) {
        Bitmap bitmap = decoded.get(id);
        if (bitmap != null) return bitmap;
        byte[] source = images.get(id);
        if (source == null) return null;
        bitmap = BitmapFactory.decodeByteArray(source, 0, source.length);
        if (bitmap != null) decoded.put(id, bitmap);
        return bitmap;
    }

    List<String> group(int number) {
        List<String> ids = new ArrayList<>();
        String prefix = number + ".";
        for (String id : images.keySet()) if (id.startsWith(prefix)) ids.add(id);
        return ids;
    }

    static String code(String sign) {
        if (sign.startsWith("city_begin:")) return "5.23.1";
        if (sign.startsWith("city_end:")) return "5.24.1";
        if ("city_begin_outline".equals(sign)) return "5.23.2";
        if ("city_end_outline".equals(sign)) return "5.24.2";
        if (RoadRules.isStop(sign)) return "2.5";
        if (RoadRules.isYield(sign)) return "2.4";
        switch (sign) {
            case "overtaking=":
            case "no_overtaking": return "3.20";
            case "no_entry": return "3.1";
            case "signal_ahead": return "1.8";
            case "roadworks": return "1.25";
            case "roundabout": return "4.3";
            case "children": return "1.23";
            case "roundabout_ahead": return "1.7";
            default:
                if (!sign.startsWith("RU:")) return "";
                String id = sign.substring(3);
                // A catalog example may contain a distance, destination or time
                // that does not apply at the point where this sign is mapped.
                if (id.matches("(?:3\\.1[1-6]|3\\.2[45]|4\\.[67]|5\\.(?:2[3-6]|27|28|3[1-4])"
                        + "|6\\.(?:2|9|10|11|12|13|14|16|17|18|19|20)(?:\\..+)?"
                        + "|8\\.(?:1|2|5|9|11|18|19)(?:\\..+)?)")) return "";
                return id;
        }
    }

    static String template(String sign) {
        return sign.matches("RU:(?:3\\.1[2-6]|4\\.[67]|6\\.2)\\[[0-9]+(?:[.,][0-9]+)?\\]")
                ? sign.substring(3, sign.indexOf('[')) : "";
    }

    static String numericLegend(String sign) {
        if (sign.startsWith("speed=")) return sign.substring(6);
        if (sign.startsWith("weight=")) {
            int tenths = Integer.parseInt(sign.substring(7));
            return (tenths % 10 == 0 ? Integer.toString(tenths / 10) : tenths / 10 + "," + tenths % 10) + " т";
        }
        if (!sign.matches("RU:(?:3\\.(?:1[1-6]|24)|4\\.[67]|6\\.2)\\[[0-9]+(?:[.,][0-9]+)?\\]")) return null;
        int bracket = sign.indexOf('[');
        String value = sign.substring(bracket + 1, sign.length() - 1).replace('.', ',');
        String id = sign.substring(3, bracket);
        if (id.equals("3.11")) return value + " т";
        return value;
    }
}
