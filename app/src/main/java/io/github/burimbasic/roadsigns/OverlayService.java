package io.github.burimbasic.roadsigns;

import android.app.*;
import android.content.*;
import android.graphics.PixelFormat;
import android.location.*;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import java.util.List;

public final class OverlayService extends Service implements LocationListener {
    static final String PREFS = "roadsigns";
    static final String ACTION_PREVIEW = "io.github.burimbasic.roadsigns.PREVIEW";
    static final String GPS_STATUS = "gps_status";
    static final String MAX_SIGNS = "max_signs";
    static final int MAX_SIGN_SETTING = 8;
    static final String GPS_THRESHOLD = "gps_threshold";
    static final String SHOW_SPEED = "show_speed";
    static final String WARNING_FIRST = "warning_first";
    static final String WARNING_SECOND = "warning_second";
    static final String CAMERA_SHOW = "camera_show";
    static final String CAMERA_SHOW_METERS = "camera_show_meters";
    static final String CAMERA_CHIME = "camera_chime";
    static final String CAMERA_SOUND_METERS = "camera_sound_meters";
    static final String SIGN_STATUS = "sign_status";
    static final String DRIVE_STATUS = "last_drive_status";
    private SharedPreferences prefs;
    private final Handler handler = new Handler();
    private WindowManager windows;
    private SignArtwork artwork;
    private SignView view;
    private LocationManager gps;
    private SignStore store;
    private RoadStore roads;
    private OnlineRoads online;
    private OfflineArea offlineArea;
    private LiveConditions conditions;
    private NetworkState<Boolean> network;
    private NetworkState<Integer> wifi;
    private static NetworkState<Boolean> sharedNetwork;
    private static NetworkState<Integer> sharedWifi;
    private static final java.util.concurrent.Executor CONNECTIVITY_WORKER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final java.util.concurrent.Executor WIFI_WORKER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private WindowManager.LayoutParams layout;
    private static final long LIMIT_HOLD_MS = 5000;
    private Location lastFix;
    private Location previousFix;
    private Location stopAnchor;
    private double lastMovingHeading = Double.NaN;
    private long lastMovingHeadingTime;
    private long previewUntil;
    private boolean listening;
    private final DriveDisplay driveDisplay = new DriveDisplay();
    private final DriveDisplay.SpeedReadout speedReadout = new DriveDisplay.SpeedReadout();
    private final RoadTrace roadTrace = new RoadTrace();
    private final PointSignDisplay pointSigns = new PointSignDisplay();
    private final RoadLabels.Tracker roadLabels = new RoadLabels.Tracker();
    private final Runnable signDeadline = this::render;
    private final Runnable stripSettled = this::render;
    private boolean traceAuto;
    private final CameraApproach.SoundGate cameraSound = new CameraApproach.SoundGate();
    private ToneGenerator chime;
    private long limitFixTime = -1;
    private int confirmedLimit;
    private boolean heldToll;
    private List<String> heldSigns = java.util.Collections.emptyList();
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
    static void startPreview(Context c) {
        Intent intent = new Intent(c, OverlayService.class).setAction(ACTION_PREVIEW);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(intent);
        else c.startService(intent);
    }
    static int maxAccuracy(SharedPreferences prefs) {
        return Math.max(5, Math.min(50, prefs.getInt(GPS_THRESHOLD, 10)));
    }
    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, 0);
        store = new SignStore(this);
        roads = new RoadStore(this);
        online = new OnlineRoads(this);
        online.maintainCache();
        online.installBundledCells();
        offlineArea = new OfflineArea(prefs, online);
        if (sharedNetwork == null) {
            Context app = getApplicationContext();
            sharedNetwork = new NetworkState<>(CONNECTIVITY_WORKER, SystemClock::elapsedRealtime, false, () -> {
                android.net.ConnectivityManager manager = (android.net.ConnectivityManager)
                        app.getSystemService(Context.CONNECTIVITY_SERVICE);
                android.net.NetworkInfo active = manager == null ? null : manager.getActiveNetworkInfo();
                return active != null && active.isConnected();
            });
        }
        if (sharedWifi == null) {
            Context app = getApplicationContext();
            sharedWifi = new NetworkState<>(WIFI_WORKER, SystemClock::elapsedRealtime,
                    LiveBadge.WIFI_DISCONNECTED, () -> wifiSignal(app));
        }
        network = sharedNetwork;
        wifi = sharedWifi;
        conditions = new LiveConditions(this, prefs, handler, network);
        windows = (WindowManager)getSystemService(WINDOW_SERVICE);
        gps = (LocationManager)getSystemService(LOCATION_SERVICE);
    }
    private static int wifiSignal(Context app) {
        android.net.ConnectivityManager connectivity = (android.net.ConnectivityManager)
                app.getSystemService(Context.CONNECTIVITY_SERVICE);
        android.net.NetworkInfo link = connectivity == null ? null
                : connectivity.getNetworkInfo(android.net.ConnectivityManager.TYPE_WIFI);
        if (link == null || !link.isConnected()) return LiveBadge.WIFI_DISCONNECTED;
        android.net.wifi.WifiManager manager = (android.net.wifi.WifiManager)
                app.getSystemService(Context.WIFI_SERVICE);
        if (manager == null || !manager.isWifiEnabled()) return LiveBadge.WIFI_DISCONNECTED;
        android.net.wifi.WifiInfo connection = manager.getConnectionInfo();
        return connection == null ? LiveBadge.WIFI_DISCONNECTED : LiveBadge.wifiLevel(true, connection.getRssi());
    }

    @Override public int onStartCommand(Intent intent,int flags,int id) {
        boolean demo = intent != null && ACTION_PREVIEW.equals(intent.getAction());
        boolean enabled = prefs.getBoolean("enabled", false);
        if (!permitted(this) || (!enabled && !demo)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            foreground();
            if (enabled && !listening) {
                try {
                    gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this);
                } catch (SecurityException permissionRevoked) {
                    signStatus("GPS permission is required", false);
                    hide();
                    stopSelf();
                    return START_NOT_STICKY;
                }
                listening = true;
            }
            if (demo) {
                previewUntil = SystemClock.elapsedRealtime() + 5000;
                handler.removeCallbacks(finishPreview);
                handler.postDelayed(finishPreview, 5000);
            }
            handler.removeCallbacks(tick);
            handler.post(tick);
        } catch (RuntimeException e) {
            signStatus("Could not start overlay (" + e.getClass().getSimpleName() + ")", false);
            hide();
            stopSelf();
            return START_NOT_STICKY;
        }
        return enabled ? START_STICKY : START_NOT_STICKY;
    }
    private final Runnable finishPreview = () -> {
        previewUntil = 0;
        render();
    };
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
        boolean enabled = prefs.getBoolean("enabled", false);
        boolean demo = SystemClock.elapsedRealtime() < previewUntil;
        if (!permitted(this) || (!enabled && !demo)) {
            hide();
            stopSelf();
            return;
        }
        if (demo) {
            try {
                show(displaySigns(RoadRules.SAMPLE, true), true, 50, 0,
                        prefs.getBoolean(CAMERA_SHOW, true)
                                && previewUntil - SystemClock.elapsedRealtime() > 2500 ? CameraApproach.label(400) : null,
                        true, new RoadLabels.Plaque(new RoadLabels.Road("Сосновая улица", "", "residential"), "12"));
            } catch (RuntimeException e) {
                signStatus("Android blocked the preview (" + e.getClass().getSimpleName() + ")", false);
            }
        }
        if (!enabled) return;
        Location l = lastFix;
        long age = l == null ? Long.MAX_VALUE :
                (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1000000;
        String gpsStatus = l == null ? "Waiting for GPS" : !l.hasAccuracy()
                ? "Accuracy unavailable" : "±" + Math.round(l.getAccuracy()) + " m"
                        + (age < 0 || age > 3000 ? " · stale" : "");
        if (!gpsStatus.equals(prefs.getString(GPS_STATUS, ""))) {
            prefs.edit().putString(GPS_STATUS, gpsStatus).apply();
        }
        boolean auto = prefs.getBoolean("auto_area", true);
        boolean roadMode = prefs.getBoolean("road_mode", false);
        boolean useCache = auto || (!roadMode && prefs.getInt("count", 0) == 0);
        boolean fresh = l != null && age >= 0 && age <= 3000;
        double kmh = fresh && l.hasSpeed() ? l.getSpeed() * 3.6 : Double.NaN;
        boolean validSpeed = DriveDisplay.validSpeed(kmh);
        boolean driving = validSpeed && kmh >= DriveDisplay.START_KMH;
        if (auto || prefs.getBoolean(SHOW_SPEED, false)) network.poll();
        if (auto) offlineArea.poll(l, age, network.current());
        long fixTime = fresh ? l.getElapsedRealtimeNanos() / 1000000 : 0;
        long now = SystemClock.elapsedRealtime();
        speedReadout.observe(kmh, fixTime);
        boolean stable = validSpeed && stationaryPosition(l, driving);
        boolean active = driveDisplay.update(kmh, now, stable);
        if (!active) {
            stopAnchor = null;
            lastMovingHeading = Double.NaN;
            pointSigns.reset();
            roadTrace.reset();
            clearHeldSigns();
            String reason = l == null ? "No GPS position" : !fresh ? "GPS position is stale"
                    : !l.hasSpeed() ? "GPS speed unavailable" : !validSpeed ? "GPS speed invalid"
                    : "Waiting for movement (5 km/h)";
            noSign(reason, false, false, demo);
            return;
        }
        if (!validSpeed) {
            noSign(!fresh ? "GPS position is stale" : l.hasSpeed() ? "GPS speed invalid" : "GPS speed unavailable",
                    false, true, demo);
            return;
        }
        if (l.hasAccuracy() && l.getAccuracy() > 0 && l.getAccuracy() <= 100
                && prefs.getBoolean(SHOW_SPEED, false)) conditions.update(l.getLatitude(), l.getLongitude());
        if (!driving) {
            if ((useCache || roadMode) && l.hasAccuracy() && !Double.isNaN(lastMovingHeading)
                    && now - lastMovingHeadingTime <= 20_000) {
                updateParking(l, age, kmh, useCache);
                if (l.getAccuracy() > 0 && l.getAccuracy() <= maxAccuracy(prefs)) {
                    pointSigns.update(java.util.Collections.emptyList(), new SignMatcher.Fix(l.getLatitude(),
                            l.getLongitude(), lastMovingHeading, l.getSpeed(), l.getAccuracy(), age), fixTime, now);
                }
            }
            present(heldSigns, demo, 0, null);
            signStatus("Holding last signs at low speed", false);
            return;
        }
        double heading = heading(l);
        if (!l.hasAccuracy() || Double.isNaN(heading)) {
            noSign(!l.hasAccuracy() ? "GPS accuracy unavailable" : "GPS direction unavailable", true, true, demo);
            return;
        }
        lastMovingHeading = heading;
        lastMovingHeadingTime = now;
        RoadRules rules;
        CameraApproach camera = null;
        String matchReason = null;
        boolean nearCurb = false;
        int maxAccuracy = maxAccuracy(prefs);
        try {
            SignMatcher.Fix fix = new SignMatcher.Fix(l.getLatitude(), l.getLongitude(),
                    heading, l.getSpeed(), l.getAccuracy(), age);
            if (useCache || roadMode) {
                String problem = RoadMatcher.fixProblem(fix, maxAccuracy);
                if (problem != null) {
                    noSign(problem, true, true, demo);
                    return;
                }
                List<RoadMatcher.Segment> segments = useCache
                        ? online.cachedNearby(fix.lat, fix.lon) : roads.nearby(fix.lat, fix.lon);
                if (segments == null) {
                    noSign("Current map cell is not stored offline", true, true, demo);
                    return;
                }
                if (traceAuto != useCache) roadTrace.reset();
                traceAuto = useCache;
                RoadMatcher.Match match = roadTrace.update(fix, fixTime, segments, maxAccuracy);
                rules = match.baseRules;
                updateRoadLabels(match, fix, fixTime, useCache);
                List<PointSignDisplay.Point> upcoming = match.points;
                if (kmh >= 30 || !match.nearRightCurb) {
                    upcoming = new java.util.ArrayList<>(upcoming);
                    for (int i = upcoming.size() - 1; i >= 0; i--) {
                        if (RoadRules.isParking(upcoming.get(i).code)) upcoming.remove(i);
                    }
                }
                pointSigns.update(upcoming, fix, fixTime, now);
                camera = match.camera;
                matchReason = match.reason;
                nearCurb = match.nearRightCurb;
            } else {
                roadTrace.reset();
                List<SignMatcher.Sign> candidates = store.nearby(fix.lat, fix.lon);
                SignMatcher.Sign sign = SignMatcher.match(fix, candidates, maxAccuracy);
                if (sign == null) {
                    noSign("No matching point sign", true, true, demo);
                    return;
                }
                rules = new RoadRules(sign.limit, false, 0);
            }
        } catch (RuntimeException e) {
            roadTrace.reset();
            noSign("Could not read map data (" + e.getClass().getSimpleName() + ")", true, true, demo);
            return;
        }
        try {
            boolean holding = rules.speed <= 0 && confirmedLimit > 0 && fixTime - limitFixTime <= LIMIT_HOLD_MS;
            RoadRules shownRules = holding
                    ? new RoadRules(confirmedLimit, rules.noOvertaking, rules.weightTenths, rules.mapped) : rules;
            String cameraLabel = cameraLabel(camera, demo);
            List<String> signs = displaySigns(shownRules, kmh < 30 && nearCurb);
            if (cameraLabel != null && signs.isEmpty()) signs = java.util.Collections.singletonList("");
            if (signs.isEmpty() && pointSigns.visible(now).isEmpty() && cameraLabel == null) {
                noSign(matchReason == null ? "No matching sign illustrations for this road" : matchReason,
                        true, true, demo);
                return;
            }
            if (!holding) {
                confirmedLimit = rules.speed;
                limitFixTime = fixTime;
            }
            heldSigns = signs;
            heldToll = rules.tollRoad();
            int first = DriveDisplay.first(prefs.getInt(WARNING_FIRST, DriveDisplay.DEFAULT_FIRST));
            int second = DriveDisplay.second(first, prefs.getInt(WARNING_SECOND, DriveDisplay.DEFAULT_SECOND));
            present(signs, demo, DriveDisplay.overspeed(kmh, rules.speed, first, second), cameraLabel);
            int count = signs.size();
            signStatus("Showing " + count + (count == 1 ? " sign" : " signs")
                    + (shownRules.speed > 0 ? " · " + shownRules.speed + " km/h" : "")
                    + (holding ? " · holding last speed limit" : "")
                    + (cameraLabel == null ? "" : " · camera " + cameraLabel), driving);
        } catch (RuntimeException e) {
            noSign("Android blocked the overlay (" + e.getClass().getSimpleName() + ")", true, true, demo);
        }
    }

    private void updateParking(Location fix, long age, double kmh, boolean useCache) {
        try {
            List<RoadMatcher.Segment> segments = useCache
                    ? online.cachedNearby(fix.getLatitude(), fix.getLongitude())
                    : roads.nearby(fix.getLatitude(), fix.getLongitude());
            if (segments == null) return;
            SignMatcher.Fix position = new SignMatcher.Fix(fix.getLatitude(), fix.getLongitude(), lastMovingHeading,
                    kmh / 3.6, fix.getAccuracy(), age);
            RoadMatcher.Match atCurb = RoadMatcher.atCurb(position, segments, maxAccuracy(prefs));
            updateRoadLabels(atCurb, position, fix.getElapsedRealtimeNanos() / 1000000, useCache);
            List<String> revised = new java.util.ArrayList<>(heldSigns);
            for (int i = revised.size() - 1; i >= 0; i--) {
                if (RoadRules.isParking(revised.get(i))) revised.remove(i);
            }
            if (atCurb.nearRightCurb) for (String code : displaySigns(atCurb.rules, true)) {
                if (RoadRules.isParking(code) && revised.size() < maxSigns()) revised.add(code);
            }
            heldSigns = revised;
        } catch (RuntimeException e) {
            android.util.Log.w("RoadSigns", "Could not read curb restrictions", e);
        }
    }

    private void updateRoadLabels(RoadMatcher.Match match, SignMatcher.Fix fix, long fixTime, boolean useCache) {
        RoadMatcher.Candidate path = match.carriageway;
        if (path == null) {
            roadLabels.accept(null, "", fixTime);
            return;
        }
        RoadLabels.Road road = path.segment.road;
        List<RoadLabels.Address> addresses = java.util.Collections.emptyList();
        if (fix.accuracy <= 8 && !road.name.isEmpty() && !road.motorway()) {
            addresses = useCache ? online.cachedAddresses(fix.lat, fix.lon, road.name)
                    : roads.nearbyAddresses(fix.lat, fix.lon, road.name);
        }
        roadLabels.accept(road, RoadLabels.houseOnRight(path, fix, addresses), fixTime);
    }

    private String cameraLabel(CameraApproach ahead, boolean demo) {
        if (ahead == null) return null;
        if (!demo && cameraSound.shouldPlay(ahead, meters(CAMERA_SOUND_METERS, CameraApproach.DEFAULT_SOUND_METERS),
                prefs.getBoolean(CAMERA_CHIME, true), SystemClock.elapsedRealtime())) {
            try {
                if (chime == null) chime = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 65);
                chime.startTone(ToneGenerator.TONE_PROP_ACK, 260);
            } catch (RuntimeException ignored) {
                // Visual warnings remain available if the audio stream is unavailable.
            }
        }
        return prefs.getBoolean(CAMERA_SHOW, true) && ahead.distance <= meters(CAMERA_SHOW_METERS,
                CameraApproach.DEFAULT_SHOW_METERS) ? CameraApproach.label(ahead.distance) : null;
    }

    private int meters(String key, int fallback) {
        return Math.max(50, Math.min(CameraApproach.MAX_METERS, prefs.getInt(key, fallback)));
    }

    private boolean stationaryPosition(Location fix, boolean moving) {
        if (moving || !fix.hasAccuracy() || fix.getAccuracy() <= 0 || fix.getAccuracy() > 25) {
            stopAnchor = null;
            return false;
        }
        if (stopAnchor != null && fix.distanceTo(stopAnchor) <= Math.max(5, Math.min(12, fix.getAccuracy() * 2))) {
            return true;
        }
        stopAnchor = fix;
        return false;
    }

    private double heading(Location fix) {
        if (fix.hasBearing()) return fix.getBearing();
        if (previousFix == null || !previousFix.hasAccuracy() || !fix.hasAccuracy()) return Double.NaN;
        long gapMs = (fix.getElapsedRealtimeNanos() - previousFix.getElapsedRealtimeNanos()) / 1000000;
        float minimum = Math.max(6, Math.max(fix.getAccuracy(), previousFix.getAccuracy()));
        return gapMs > 0 && gapMs <= LIMIT_HOLD_MS && previousFix.distanceTo(fix) >= minimum
                ? (previousFix.bearingTo(fix) + 360) % 360 : Double.NaN;
    }

    private void clearHeldSigns() {
        heldSigns = java.util.Collections.emptyList();
        heldToll = false;
        confirmedLimit = 0;
        limitFixTime = -1;
    }

    private void noSign(String reason, boolean driving, boolean active, boolean demo) {
        pointSigns.lostApproach(SystemClock.elapsedRealtime());
        heldToll = false;
        if (active && confirmedLimit > 0 && SystemClock.elapsedRealtime() - limitFixTime <= LIMIT_HOLD_MS) {
            present(java.util.Collections.singletonList("speed=" + confirmedLimit), demo, 0, null);
            signStatus(reason + " · holding last speed limit", driving);
            return;
        }
        clearHeldSigns();
        present(java.util.Collections.emptyList(), demo, 0, null);
        signStatus(reason, driving);
    }

    private void present(List<String> signs, boolean demo, int warning, String camera) {
        if (demo) return;
        try {
            long now = SystemClock.elapsedRealtime();
            handler.removeCallbacks(signDeadline);
            long deadline = Math.min(pointSigns.nextChange(now), roadLabels.nextChange(now));
            if (prefs.getBoolean(SHOW_SPEED, false)) deadline = Math.min(deadline, speedReadout.nextChange(now));
            if (deadline != Long.MAX_VALUE) handler.postDelayed(signDeadline, Math.max(1, deadline - now));
            show(composeSigns(signs, pointSigns.visible(now)), false, speedReadout.current(now),
                    warning, camera, heldToll, roadLabels.current(now));
        } catch (RuntimeException e) {
            hide();
        }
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

    private int maxSigns() {
        return Math.max(1, Math.min(MAX_SIGN_SETTING, prefs.getInt(MAX_SIGNS, 3)));
    }

    private List<String> displaySigns(RoadRules rules, boolean showParking) {
        if (artwork == null) artwork = SignArtwork.load(this);
        List<String> signs = new java.util.ArrayList<>();
        java.util.Set<String> shown = new java.util.HashSet<>();
        if (rules.speed > 0) signs.add("speed=" + rules.speed);
        int maximum = maxSigns();
        for (String sign : rules.ranked()) {
            if (signs.size() >= maximum) break;
            if (sign.startsWith("speed=") || sign.startsWith("RU:3.24[")) continue;
            if (!showParking && RoadRules.isParking(sign)) continue;
            if (artwork.canDisplay(sign) && shown.add(artwork.visualId(sign))) signs.add(sign);
        }
        return signs;
    }

    private List<String> composeSigns(List<String> base, List<String> points) {
        if (points.isEmpty()) return base;
        if (artwork == null) artwork = SignArtwork.load(this);
        List<String> visible = new java.util.ArrayList<>();
        java.util.Set<String> used = new java.util.HashSet<>();
        if (!base.isEmpty() && base.get(0).startsWith("speed=")) visible.add(base.get(0));
        List<String> candidates = new java.util.ArrayList<>(points);
        candidates.addAll(base);
        candidates = RoadRules.preferCrosswalk(candidates);
        java.util.Collections.sort(candidates, (a, b) -> Integer.compare(
                PointSignDisplay.town(a) ? -1 : RoadRules.priority(a),
                PointSignDisplay.town(b) ? -1 : RoadRules.priority(b)));
        for (String code : candidates) {
            if (code.isEmpty() || code.startsWith("speed=") || code.startsWith("RU:3.24[")) continue;
            // Keep the current limit visible even when the ordinary sign count is set to one.
            int limit = PointSignDisplay.town(code) && maxSigns() == 1 && !visible.isEmpty()
                    ? 2 : maxSigns();
            if (visible.size() >= limit) continue;
            if (artwork.canDisplay(code) && used.add(artwork.visualId(code))) visible.add(code);
        }
        return visible.isEmpty() ? base : visible;
    }

    private void show(List<String> signs, boolean demo, int currentSpeed, int warning, String camera,
            boolean toll, RoadLabels.Plaque plaque) {
        boolean showSpeed = prefs.getBoolean(SHOW_SPEED, false);
        int speed = showSpeed ? currentSpeed : -1;
        boolean weatherEnabled = speed >= 0 && prefs.getBoolean(LiveConditions.SHOW_WEATHER, true);
        boolean trafficEnabled = speed >= 0 && prefs.getBoolean(LiveConditions.SHOW_TRAFFIC, true);
        LiveBadge.Weather weather = weatherEnabled ? (demo ? new LiveBadge.Weather(-3, 73, true) : conditions.weather()) : null;
        int traffic = trafficEnabled ? conditions.level() : LiveBadge.NO_TRAFFIC;
        LiveBadge.ConnectionIcon connection = LiveBadge.connectionIcon(speed >= 0, traffic);
        if (connection == LiveBadge.ConnectionIcon.WIFI) wifi.poll();
        int wifiLevel = wifi.current();
        boolean badgeSpace = showSpeed || toll || prefs.getBoolean(CAMERA_SHOW, true);
        if (signs.isEmpty() && !showSpeed && plaque == null && (view == null || !view.hasTiles())) {
            hide();
            return;
        }
        int size = SignView.clampSize(prefs.getInt("size", SignView.DEFAULT_SIZE_PX));
        android.graphics.Point screen = new android.graphics.Point();
        windows.getDefaultDisplay().getSize(screen);
        while (size > 1 && (SignView.stripWidth(size, signs, showSpeed) > screen.x
                || SignView.stripHeight(size, badgeSpace) > screen.y)) {
            size--;
        }
        int plaqueWidth = SignView.plaqueWidth(size, plaque == null ? null : plaque.road);
        int signWidth = SignView.stripWidth(size, signs, showSpeed);
        if (view != null) signWidth = Math.max(signWidth, view.transitionWidth(size));
        int height = SignView.stripHeight(size, badgeSpace);
        int horizontal = Math.max(0, Math.min(100, prefs.getInt("x", 100)));
        StreetPlaqueLayout.Window geometry = StreetPlaqueLayout.window(screen.x, signWidth, plaqueWidth, horizontal);
        int x = geometry.left, width = geometry.width;
        int y = Math.max(0, screen.y - height) * Math.max(0, Math.min(100, prefs.getInt("y", 0))) / 100;
        if (view == null) {
            SignView next = new SignView(this);
            layout = new WindowManager.LayoutParams(width, height,
                    Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            layout.gravity = Gravity.TOP | Gravity.LEFT;
            layout.x = x;
            layout.y = y;
            boolean changed = next.showSigns(signs, size, demo, showSpeed, speed, warning, badgeSpace,
                    camera, toll, weather, connection, traffic, wifiLevel, plaque, geometry);
            windows.addView(next, layout);
            view = next;
            scheduleStripSettled(changed);
            return;
        }
        if (layout.width != width || layout.height != height || layout.x != x || layout.y != y) {
            layout.width = width;
            layout.height = height;
            layout.x = x;
            layout.y = y;
            windows.updateViewLayout(view, layout);
        }
        scheduleStripSettled(view.showSigns(signs, size, demo, showSpeed, speed, warning, badgeSpace,
                camera, toll, weather, connection, traffic, wifiLevel, plaque, geometry));
    }

    private void scheduleStripSettled(boolean changed) {
        if (!changed) return;
        handler.removeCallbacks(stripSettled);
        handler.postDelayed(stripSettled, PointSignDisplay.SLIDE_MS + 12);
    }

    private void hide() {
        if(view!=null) {
            try { windows.removeView(view); } catch(RuntimeException ignored) {}
            view=null;
        }
    }
    @Override public void onLocationChanged(Location location) {
        if (lastFix != null && location.getElapsedRealtimeNanos() > lastFix.getElapsedRealtimeNanos()
                && (previousFix == null || lastFix.distanceTo(previousFix) >= 8
                || location.getElapsedRealtimeNanos() - previousFix.getElapsedRealtimeNanos() > 4500000000L)) {
            previousFix = lastFix;
        }
        lastFix = location;
        render();
    }
    @Override public void onProviderDisabled(String provider) { lastFix=null; render(); }
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onStatusChanged(String provider,int status,Bundle extras) { if(status!=LocationProvider.AVAILABLE) { lastFix=null; render(); } }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        if (conditions != null) conditions.close();
        handler.removeCallbacksAndMessages(null); hide();
        if(gps!=null) gps.removeUpdates(this);
        if(store!=null) store.close();
        if(roads!=null) roads.close();
        if (online != null) online.close();
        if (chime != null) chime.release();
        stopForeground(true); super.onDestroy();
    }
}
