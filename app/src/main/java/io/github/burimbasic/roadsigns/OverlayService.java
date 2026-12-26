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
        SharedPreferences prefs = getSharedPreferences(PREFS, 0);
        if (!permitted(this) || !prefs.getBoolean("enabled",false)) {
            hide(); stopSelf(); return;
        }
        Location l=lastFix;
        long age = l == null ? Long.MAX_VALUE :
                (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1000000;
        if (prefs.getBoolean("auto_area", true)) offlineArea.poll(l, age);
        if (l == null || !l.hasAccuracy()) { hide(); return; }
        if(age<0 || age>3000) { hide(); return; }
        try {
            boolean auto = prefs.getBoolean("auto_area", true);
            if (auto && l.getAccuracy() > 0 && l.getAccuracy() <= 50) {
                online.request(l.getLatitude(), l.getLongitude());
            }
            if (!l.hasBearing() || !l.hasSpeed()) { hide(); return; }
            SignMatcher.Fix fix = new SignMatcher.Fix(l.getLatitude(), l.getLongitude(),
                    l.getBearing(), l.getSpeed(), l.getAccuracy(), age);
            boolean roadMode = prefs.getBoolean("road_mode", false);
            int limit;
            if (auto) {
                limit = RoadMatcher.limitAt(fix, online.nearby(fix.lat, fix.lon));
            } else if (roadMode) {
                limit = RoadMatcher.limitAt(fix, roads.nearby(fix.lat, fix.lon));
            } else {
                List<SignMatcher.Sign> candidates = store.nearby(fix.lat, fix.lon);
                SignMatcher.Sign sign = SignMatcher.match(fix, candidates);
                limit = sign == null ? 0 : sign.limit;
            }
            if (limit == 0) hide(); else show(limit);
        } catch (RuntimeException e) { hide(); }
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
