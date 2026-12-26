package io.github.burimbasic.roadsigns;

import android.app.*;
import android.content.*;
import android.graphics.PixelFormat;
import android.location.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import java.util.List;

public final class OverlayService extends Service implements LocationListener {
    static final String PREFS = "roadsigns";
    static final String SIGN_STATUS = "sign_status";
    static final String DRIVE_STATUS = "last_drive_status";
    private SharedPreferences prefs;
    private final Handler handler = new Handler();
    private WindowManager windows;
    private SignView view;
    private LocationManager gps;
    private SignStore store;
    private RoadStore roads;
    private OnlineRoads online;
    private OfflineArea offlineArea;
    private WindowManager.LayoutParams layout;
    private Location lastFix;
    private final Runnable tick = new Runnable() {
        public void run() { render(); handler.postDelayed(this,1000); }
    };

    static boolean permitted(Context c) {
        return (Build.VERSION.SDK_INT < 23 || (Settings.canDrawOverlays(c) &&
            c.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED));
    }
    static void startIfEnabled(Context c) {
        if (!c.getSharedPreferences(PREFS,0).getBoolean("enabled",false) || !permitted(c)) return;
        Intent i = new Intent(c,OverlayService.class);
        if (Build.VERSION.SDK_INT>=26) c.startForegroundService(i); else c.startService(i);
    }
    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, 0);
        store = new SignStore(this);
        roads = new RoadStore(this);
        online = new OnlineRoads(this);
        offlineArea = new OfflineArea(getSharedPreferences(PREFS, 0), online);
        windows = (WindowManager)getSystemService(WINDOW_SERVICE);
        gps = (LocationManager)getSystemService(LOCATION_SERVICE);
    }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if (!permitted(this) || !getSharedPreferences(PREFS,0).getBoolean("enabled",false)) {
            stopSelf(); return START_NOT_STICKY;
        }
        try {
            foreground();
            gps.removeUpdates(this);
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER,1000,0,this);
            handler.removeCallbacks(tick);
            handler.post(tick);
        } catch (RuntimeException e) {
            signStatus("Could not start GPS overlay (" + e.getClass().getSimpleName() + ")", false);
            hide(); stopSelf(); return START_NOT_STICKY;
        }
        return START_STICKY;
    }
    private void foreground() {
        NotificationManager nm = (NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if(Build.VERSION.SDK_INT>=26) {
            nm.createNotificationChannel(new NotificationChannel("roadsigns",getString(R.string.app_name),NotificationManager.IMPORTANCE_LOW));
            b=new Notification.Builder(this,"roadsigns");
        } else b=new Notification.Builder(this);
        Intent open=new Intent(this,SettingsActivity.class);
        PendingIntent p=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT>=23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        startForeground(1,b.setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentTitle(getString(R.string.app_name))
            .setContentText("GPS overlay active").setContentIntent(p).setOngoing(true).build());
    }
    private void render() {
        if (!permitted(this) || !prefs.getBoolean("enabled",false)) {
            hide(); stopSelf(); return;
        }
        Location l = lastFix;
        long age = l == null ? Long.MAX_VALUE :
                (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1000000;
        boolean auto = prefs.getBoolean("auto_area", true);
        boolean driving = l != null && l.hasSpeed() && l.getSpeed() >= 2.5 && age >= 0 && age <= 3000;
        if (auto) offlineArea.poll(l, age);
        if (l == null || !l.hasAccuracy()) {
            noSign(l == null ? "No GPS position" : "GPS accuracy unavailable", driving);
            return;
        }
        if (age < 0 || age > 3000) {
            noSign("GPS position is stale", false);
            return;
        }
        int limit;
        try {
            if (auto && l.getAccuracy() > 0 && l.getAccuracy() <= 50) {
                online.request(l.getLatitude(), l.getLongitude());
            }
            if (!l.hasSpeed() || !l.hasBearing()) {
                noSign(!l.hasSpeed() ? "GPS speed unavailable" : "GPS direction unavailable", driving);
                return;
            }
            SignMatcher.Fix fix = new SignMatcher.Fix(l.getLatitude(), l.getLongitude(),
                    l.getBearing(), l.getSpeed(), l.getAccuracy(), age);
            boolean roadMode = prefs.getBoolean("road_mode", false);
            if (auto || roadMode) {
                String problem = RoadMatcher.fixProblem(fix);
                if (problem != null) {
                    noSign(problem, driving);
                    return;
                }
                MapTile tile = auto ? MapTile.at(fix.lat, fix.lon) : null;
                if (auto && (tile == null || !online.contains(tile.name))) {
                    noSign("Current map cell is not stored offline", driving);
                    return;
                }
                RoadMatcher.Match match = RoadMatcher.match(fix,
                        auto ? online.nearby(fix.lat, fix.lon) : roads.nearby(fix.lat, fix.lon));
                if (match.limit == 0) {
                    noSign(match.reason, driving);
                    return;
                }
                limit = match.limit;
            } else {
                List<SignMatcher.Sign> candidates = store.nearby(fix.lat, fix.lon);
                SignMatcher.Sign sign = SignMatcher.match(fix, candidates);
                if (sign == null) {
                    noSign("No matching point sign", driving);
                    return;
                }
                limit = sign.limit;
            }
        } catch (RuntimeException e) {
            noSign("Could not read map data (" + e.getClass().getSimpleName() + ")", driving);
            return;
        }
        try {
            show(limit);
            signStatus("Showing " + limit + " km/h", driving);
        } catch (RuntimeException e) {
            noSign("Android blocked the overlay (" + e.getClass().getSimpleName() + ")", driving);
        }
    }

    private void noSign(String reason, boolean driving) {
        hide();
        signStatus(reason, driving);
    }

    private void signStatus(String value, boolean driving) {
        boolean mainChanged = !value.equals(prefs.getString(SIGN_STATUS, ""));
        boolean driveChanged = driving && !value.equals(prefs.getString(DRIVE_STATUS, ""));
        if (!mainChanged && !driveChanged) return;
        SharedPreferences.Editor edit = prefs.edit();
        if (mainChanged) edit.putString(SIGN_STATUS, value);
        if (driveChanged) edit.putString(DRIVE_STATUS, value);
        edit.apply();
    }

    private void show(int limit) {
        SharedPreferences p=getSharedPreferences(PREFS,0);
        int size=SignView.clampSize(p.getInt("size", SignView.DEFAULT_SIZE_PX));
        android.graphics.Point screen=new android.graphics.Point();
        windows.getDefaultDisplay().getSize(screen);
        if(view==null) {
            view=new SignView(this);
            layout=new WindowManager.LayoutParams(size,size,
                Build.VERSION.SDK_INT>=26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
            layout.gravity=Gravity.TOP|Gravity.LEFT;
            position(p,size,screen);
            try { windows.addView(view,layout); } catch(RuntimeException e) { view=null; throw e; }
        } else {
            position(p,size,screen); windows.updateViewLayout(view,layout);
        }
        view.showLimit(limit);
    }
    private void position(SharedPreferences p,int size,android.graphics.Point screen) {
        layout.width=size; layout.height=size;
        layout.x=Math.max(0,screen.x-size)*p.getInt("x",100)/100;
        layout.y=Math.max(0,screen.y-size)*p.getInt("y",0)/100;
    }
    private void hide() {
        if(view!=null) {
            try { windows.removeView(view); } catch(RuntimeException ignored) {}
            view=null;
        }
    }
    @Override public void onLocationChanged(Location location) { lastFix=location; render(); }
    @Override public void onProviderDisabled(String provider) { lastFix=null; hide(); }
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onStatusChanged(String provider,int status,Bundle extras) { if(status!=LocationProvider.AVAILABLE) { lastFix=null; hide(); } }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null); hide();
        if(gps!=null) gps.removeUpdates(this);
        if(store!=null) store.close();
        if(roads!=null) roads.close();
        if (online != null) online.close();
        stopForeground(true); super.onDestroy();
    }
}
