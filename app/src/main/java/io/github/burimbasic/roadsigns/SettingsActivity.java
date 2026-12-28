package io.github.burimbasic.roadsigns;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

public final class SettingsActivity extends Activity {
    private static final int NAVY = 0xff172c38;
    private static final int INK = 0xff21313a;
    private static final int MUTED = 0xff465d65;
    private static final int TEAL = 0xff00685c;
    private static final int PAPER = 0xffedf2f2;
    private static final String[] TABS = {"Status", "Overlay", "Maps"};

    private SharedPreferences prefs;
    private LinearLayout content;
    private LinearLayout root;
    private ScrollView scroll;
    private final LinearLayout[] pages = new LinearLayout[TABS.length];
    private final Button[] tabs = new Button[TABS.length];
    private int selectedTab;
    private TextView status, coverageStatus, signStatus, gpsStatus, tuningGps, mapStatus;
    private Button toggle, importButton, roadImportButton;
    private boolean importing;
    private OnlineRoads mapCache;
    private TextView cacheStatus, downloadStatus;
    private Button cacheLimit, unpinArea;
    private CheckBox autoArea;

    private LocationManager locationManager;
    private Location settingsFix;
    private boolean settingsGpsSubscribed;
    private final Handler uiHandler = new Handler();
    private final Runnable gpsTick = new Runnable() {
        public void run() {
            showGps();
            uiHandler.postDelayed(this, 1000);
        }
    };
    private final LocationListener settingsGps = new LocationListener() {
        @Override public void onLocationChanged(Location location) { settingsFix = location; showGps(); }
        @Override public void onProviderDisabled(String provider) { settingsFix = null; showGps(); }
        @Override public void onProviderEnabled(String provider) { }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener statusListener = (settings, key) -> {
        if ("auto_status".equals(key) || "auto_area".equals(key) || OfflineArea.STATUS.equals(key)
                || OverlayService.SIGN_STATUS.equals(key) || OverlayService.DRIVE_STATUS.equals(key)
                || OverlayService.GPS_STATUS.equals(key) || RoadCache.STATUS.equals(key) || RoadCache.LIMIT.equals(key)
                || OnlineRoads.DOWNLOAD_PROGRESS.equals(key) || OnlineRoads.LAST_DOWNLOAD.equals(key)
                || OfflineArea.READY.equals(key)) refresh();
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences(OverlayService.PREFS, 0);
        mapCache = new OnlineRoads(this);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        LinearLayout shell = column();
        shell.setBackgroundColor(PAPER);
        setContentView(shell);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(10), dp(20), dp(8));
        header.setBackgroundColor(NAVY);
        TextView title = label(getString(R.string.app_name), 25, Color.WHITE, true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        try {
            String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            header.addView(label("v" + version, 14, 0xffc7dcdf, false));
        } catch (PackageManager.NameNotFoundException ignored) { }
        shell.addView(header);

        LinearLayout navigation = new LinearLayout(this);
        navigation.setBackgroundColor(NAVY);
        navigation.setPadding(dp(12), 0, dp(12), dp(6));
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            Button tab = new Button(this);
            tab.setText(TABS[i]);
            tab.setAllCaps(false);
            tab.setTextSize(16);
            tab.setOnClickListener(v -> selectTab(index));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
            params.setMargins(dp(4), 0, dp(4), 0);
            navigation.addView(tab, params);
            tabs[i] = tab;
        }
        shell.addView(navigation);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        for (int i = 0; i < pages.length; i++) {
            pages[i] = column();
            pages[i].setPadding(dp(16), dp(12), dp(16), dp(12));
        }

        content = pages[0];
        card("Overlay");
        status = body("");
        toggle = button("Enable overlay", true, v -> toggle());
        card("GPS and signs");
        gpsStatus = body("");
        signStatus = body("");
        mapStatus = body("");
        checkBox("Start after boot", "boot", false);

        content = pages[1];
        card("Sign appearance");
        button("Preview on screen · 5 sec", true, v -> preview());
        button("Road sign catalog", false, v -> chooseSignGroup());
        slider("Sign size", "size", SignView.MIN_SIZE_PX, SignView.MAX_SIZE_PX,
                SignView.DEFAULT_SIZE_PX, 1, " px");
        slider("Maximum signs on screen", OverlayService.MAX_SIGNS, 1, OverlayService.MAX_SIGN_SETTING, 3, 1, "");
        slider("Horizontal position", "x", 0, 100, 100, 1, "%");
        slider("Vertical position", "y", 0, 100, 0, 1, "%");
        card("Speed display and warnings");
        checkBox("Show current speed on the right", OverlayService.SHOW_SPEED, false);
        checkBox("Show weather above current speed", LiveConditions.SHOW_WEATHER, true);
        checkBox("Show traffic above current speed", LiveConditions.SHOW_TRAFFIC, true);
        button("Traffic data source", false, v -> chooseTrafficSource());
        TextView weatherCredit = body("Weather data · https://open-meteo.com/");
        weatherCredit.setAutoLinkMask(android.text.util.Linkify.WEB_URLS);
        android.text.util.Linkify.addLinks(weatherCredit, android.text.util.Linkify.WEB_URLS);
        TextView trafficCredit = body("City traffic · Yandex Maps · https://yandex.ru/maps/probki/");
        android.text.util.Linkify.addLinks(trafficCredit, android.text.util.Linkify.WEB_URLS);
        button(speedWarningLabel(), false, v -> chooseSpeedWarnings((Button)v));
        card("Camera warnings");
        checkBox("Show camera and distance above the limit", OverlayService.CAMERA_SHOW, true);
        slider("Show camera from", OverlayService.CAMERA_SHOW_METERS, 50, CameraApproach.MAX_METERS,
                CameraApproach.DEFAULT_SHOW_METERS, 50, " m");
        checkBox("Play camera chime", OverlayService.CAMERA_CHIME, true);
        slider("Sound from", OverlayService.CAMERA_SOUND_METERS, 50, CameraApproach.MAX_METERS,
                CameraApproach.DEFAULT_SOUND_METERS, 50, " m");
        card("GPS accuracy");
        tuningGps = body("");
        slider("Maximum GPS error", OverlayService.GPS_THRESHOLD, 5, 50, 10, 5, " m");

        content = pages[2];
        card("Offline maps");
        autoArea = checkBox("Download road areas automatically", "auto_area", true);
        coverageStatus = body("");
        downloadStatus = body("");
        button("Prepare offline square", true, v -> chooseOfflineArea());
        card("Map cache");
        cacheStatus = body("");
        cacheLimit = button("Cache limit", false, v -> chooseCacheLimit());
        unpinArea = button("Release saved square", false, v -> releaseSavedSquare());
        card("Import data");
        importButton = button("Import point signs CSV", false, v -> pickCsv(2));
        roadImportButton = button("Import road segments CSV", false, v -> pickCsv(3));
        body("Automatic downloads send area bounds to VK Maps or Private.coffee. © OpenStreetMap contributors (ODbL).");

        selectTab(state == null ? 0 : state.getInt("settings_tab"));
        refresh();
    }

    private void selectTab(int index) {
        if (scroll.getChildCount() > 0) scroll.removeAllViews();
        LinearLayout page = pages[index];
        scroll.addView(page);
        scroll.scrollTo(0, 0);
        selectedTab = index;
        if (index == 2) mapCache.maintainCache();
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setSelected(i == index);
            tabs[i].setTextColor(i == index ? NAVY : 0xffe6f0f3);
            tabs[i].setBackground(surface(i == index ? 0xffd0ece6 : 0xff294651));
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("settings_tab", selectedTab);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private GradientDrawable surface(int color) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(8));
        return background;
    }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    private void card(String name) {
        root = column();
        root.setPadding(dp(14), dp(10), dp(14), dp(10));
        root.setBackground(surface(Color.WHITE));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        content.addView(root, params);
        root.addView(label(name, 19, INK, true));
    }

    private TextView body(String value) {
        TextView text = label(value, 16, MUTED, false);
        text.setPadding(0, dp(4), 0, dp(4));
        root.addView(text);
        return text;
    }

    private CheckBox checkBox(String title, String key, boolean def) {
        CheckBox box = new CheckBox(this);
        box.setText(title);
        box.setTextSize(16);
        box.setTextColor(INK);
        box.setMinHeight(dp(48));
        box.setChecked(prefs.getBoolean(key, def));
        box.setOnCheckedChangeListener((view, checked) -> prefs.edit().putBoolean(key, checked).apply());
        root.addView(box);
        return box;
    }
    private String speedWarningLabel() {
        int first = DriveDisplay.first(prefs.getInt(OverlayService.WARNING_FIRST, DriveDisplay.DEFAULT_FIRST));
        int second = DriveDisplay.second(first, prefs.getInt(OverlayService.WARNING_SECOND, DriveDisplay.DEFAULT_SECOND));
        return "Speed warnings · +" + first + " / +" + second + " km/h";
    }

    private void chooseSpeedWarnings(Button button) {
        LinearLayout form = column();
        form.setPadding(dp(18), 0, dp(18), 0);
        NumberPicker first = new NumberPicker(this);
        NumberPicker second = new NumberPicker(this);
        int firstValue = DriveDisplay.first(prefs.getInt(OverlayService.WARNING_FIRST, DriveDisplay.DEFAULT_FIRST));
        first.setMinValue(0);
        first.setMaxValue(DriveDisplay.MAX_THRESHOLD - 1);
        first.setValue(firstValue);
        second.setMaxValue(DriveDisplay.MAX_THRESHOLD);
        second.setMinValue(firstValue + 1);
        second.setValue(DriveDisplay.second(firstValue,
                prefs.getInt(OverlayService.WARNING_SECOND, DriveDisplay.DEFAULT_SECOND)));
        first.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        second.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        first.setOnValueChangedListener((picker, old, next) -> {
            int value = DriveDisplay.second(next, second.getValue());
            second.setMinValue(next + 1);
            second.setValue(value);
        });
        LinearLayout row = new LinearLayout(this);
        for (String label : new String[]{"Slow blink", "Fast blink"}) {
            LinearLayout col = column();
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.addView(label(label, 16, INK, true));
            col.addView(label.equals("Slow blink") ? first : second);
            row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        }
        form.addView(row);
        new AlertDialog.Builder(this).setTitle("Above the limit (km/h)").setView(form)
                .setPositiveButton("Save", (dialog, which) -> {
                    prefs.edit().putInt(OverlayService.WARNING_FIRST, first.getValue())
                            .putInt(OverlayService.WARNING_SECOND,
                                    DriveDisplay.second(first.getValue(), second.getValue())).apply();
                    button.setText(speedWarningLabel());
                }).setNegativeButton("Cancel", null).show();
    }

    private void chooseSignGroup() {
        String[] groups = {"Warning", "Priority", "Prohibitory", "Mandatory",
                "Special regulations", "Information", "Service", "Supplementary plates"};
        new AlertDialog.Builder(this).setTitle("Road sign catalog")
                .setItems(groups, (dialog, group) -> showSignGroup(groups[group], group + 1))
                .setNegativeButton("Close", null).show();
    }

    private void showSignGroup(String title, int group) {
        SignArtwork artwork = SignArtwork.load(this);
        java.util.List<String> ids = artwork.group(group);
        GridView grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(88));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return ids.size(); }
            @Override public Object getItem(int position) { return ids.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View recycled, ViewGroup parent) {
                ImageView image = recycled == null ? new ImageView(SettingsActivity.this) : (ImageView) recycled;
                image.setLayoutParams(new AbsListView.LayoutParams(-1, dp(88)));
                image.setPadding(dp(7), dp(7), dp(7), dp(7));
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setImageBitmap(artwork.bitmap(ids.get(position)));
                return image;
            }
        });
        new AlertDialog.Builder(this).setTitle(title).setView(grid).setNegativeButton("Close", null).show();
    }

    private void chooseCacheLimit() {
        int[] values = {64, 128, 256};
        int current = RoadCache.limitMiB(prefs);
        int selected = current == 64 ? 0 : current == 256 ? 2 : 1;
        new AlertDialog.Builder(this).setTitle("Map cache limit")
                .setSingleChoiceItems(new String[]{"64 MiB", "128 MiB", "256 MiB"}, selected, (dialog, position) -> {
                    prefs.edit().putInt(RoadCache.LIMIT, values[position]).apply();
                    mapCache.maintainCache();
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void releaseSavedSquare() {
        new AlertDialog.Builder(this).setTitle("Release saved square?")
                .setMessage("Its cells will stay in the cache until space is needed. After that, some roads may require a new download.")
                .setPositiveButton("Release", (dialog, which) -> {
                    prefs.edit().remove(OfflineArea.READY).putString(OfflineArea.STATUS, "").apply();
                    mapCache.maintainCache();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void chooseOfflineArea() {
        final int[] sizes = {5, 25, 50, 100};
        final String[] labels = {"5 × 5 km", "25 × 25 km", "50 × 50 km", "100 × 100 km"};
        new AlertDialog.Builder(this).setTitle("Prepare offline square")
                .setItems(labels, (dialog, position) -> {
                    if (importing) return;
                    prefs.edit().putBoolean("auto_area", true).apply();
                    OfflineArea.request(prefs, sizes[position]);
                    if (!prefs.getBoolean("enabled", false)) toggle();
                    refresh();
                })
                .setNeutralButton("Cancel download", (dialog, which) -> OfflineArea.cancel(prefs))
                .setNegativeButton("Close", null).show();
    }

    private void pickCsv(int requestCode) {
        if (importing) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No file picker installed", Toast.LENGTH_LONG).show();
        }
    }
    private Button button(String text, boolean primary, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(16);
        button.setAllCaps(false);
        button.setTextColor(primary ? Color.WHITE : INK);
        button.setBackground(surface(primary ? TEAL : PAPER));
        button.setMinHeight(dp(48));
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(6);
        root.addView(button, params);
        return button;
    }

    private void slider(String label, String key, int min, int max, int def, int step, String unit) {
        TextView value = body("");
        SeekBar slider = new SeekBar(this);
        slider.setContentDescription(label);
        slider.setMax((max - min) / step);
        slider.setMinimumHeight(dp(48));
        if (Build.VERSION.SDK_INT >= 21) {
            slider.setProgressTintList(ColorStateList.valueOf(TEAL));
            slider.setThumbTintList(ColorStateList.valueOf(TEAL));
        }
        int current = Math.max(min, Math.min(max, prefs.getInt(key, def)));
        slider.setProgress(Math.round((current - min) / (float) step));
        value.setText(label + "  ·  " + current + unit);
        root.addView(slider);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
            public void onProgressChanged(SeekBar s, int progress, boolean user) {
                int next = min + progress * step;
                value.setText(label + "  ·  " + next + unit);
                if (user) prefs.edit().putInt(key, next).apply();
            }
        });
    }

    private void chooseTrafficSource() {
        EditText address = new EditText(this);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setSingleLine(true);
        address.setHint("https://");
        address.setText(prefs.getString(LiveConditions.TRAFFIC_URL, ""));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Traffic data source")
                .setMessage("Leave blank to use Yandex Maps in supported cities. Enter a compatible HTTPS address to use another feed.")
                .setView(address)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String url = address.getText().toString().trim();
            if (!LiveConditions.validTrafficUrl(url)) {
                address.setError("Use a valid HTTPS URL");
                return;
            }
            prefs.edit().putString(LiveConditions.TRAFFIC_URL, url).apply();
            dialog.dismiss();
        });
    }

    private void preview() {
        if (importing || !ensurePermissions()) return;
        try {
            OverlayService.startPreview(this);
        } catch (RuntimeException e) {
            Toast.makeText(this, "Unable to start preview", Toast.LENGTH_LONG).show();
        }
    }

    private boolean ensurePermissions() {
        if (Build.VERSION.SDK_INT < 23) return true;
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, 1);
            return false;
        }
        if (!Settings.canDrawOverlays(this)) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, "Overlay permission not available", Toast.LENGTH_LONG).show();
            }
            return false;
        }
        return true;
    }

    private void toggle() {
        if(importing)return;
        if(prefs.getBoolean("enabled",false)){
            prefs.edit().putBoolean("enabled",false).apply();stopService(new Intent(this,OverlayService.class));refresh();return;
        }
        if (!ensurePermissions()) return;
        if(!prefs.getBoolean("auto_area",true) && prefs.getInt(prefs.getBoolean("road_mode",false) ? "road_count" : "count",0)==0){Toast.makeText(this,"Import an offline dataset first",Toast.LENGTH_LONG).show();return;}
        prefs.edit().putBoolean("enabled",true).apply();
        try { OverlayService.startIfEnabled(this); }
        catch(RuntimeException e){prefs.edit().putBoolean("enabled",false).apply();Toast.makeText(this,"Unable to start overlay",Toast.LENGTH_LONG).show();}
        refresh();
    }
    private void refresh() {
        boolean enabled = prefs.getBoolean("enabled", false);
        toggle.setText(enabled ? "Disable overlay" : "Enable overlay");
        toggle.setEnabled(!importing);
        importButton.setEnabled(!importing);
        roadImportButton.setEnabled(!importing);
        boolean auto = prefs.getBoolean("auto_area", true);
        if (autoArea.isChecked() != auto) autoArea.setChecked(auto);
        autoArea.setEnabled(!importing);

        String lastDrive = prefs.getString(OverlayService.DRIVE_STATUS, "");
        String live = prefs.getString(OverlayService.SIGN_STATUS, "Waiting for overlay service");
        signStatus.setText((enabled ? live : "Overlay is off")
                + (lastDrive.isEmpty() || (enabled && lastDrive.equals(live)) ? "" : "\nLast drive · " + lastDrive));
        boolean roadMode = prefs.getBoolean("road_mode", false);
        int count = prefs.getInt(roadMode ? "road_count" : "count", 0);
        String map = auto ? prefs.getString("auto_status", "Waiting for GPS and connection")
                : (roadMode ? "Road segments · " : "Point signs · ") + count;
        mapStatus.setText("Maps · " + map);
        String coverage = prefs.getString(OfflineArea.STATUS, "");
        coverageStatus.setText(coverage.isEmpty() ? map : map + "\n" + coverage);
        String transfer = prefs.getString(OnlineRoads.DOWNLOAD_PROGRESS, "");
        long lastBytes = prefs.getLong(OnlineRoads.LAST_DOWNLOAD, -1);
        downloadStatus.setText(transfer.isEmpty() && lastBytes >= 0
                ? "Last cell downloaded · " + RoadCache.formatBytes(lastBytes) : transfer);
        downloadStatus.setVisibility(transfer.isEmpty() && lastBytes < 0 ? View.GONE : View.VISIBLE);
        cacheStatus.setText(prefs.getString(RoadCache.STATUS, "Checking cache…"));
        cacheLimit.setText("Cache limit · " + RoadCache.limitMiB(prefs) + " MiB");
        unpinArea.setVisibility(prefs.contains(OfflineArea.READY) ? View.VISIBLE : View.GONE);
        status.setText(importing ? "Importing data…" : enabled ? "Enabled" : "Disabled");
        showGps();
    }

    private void showGps() {
        String value = "Waiting for GPS";
        Location location = settingsFix;
        if (location != null) {
            long age = (SystemClock.elapsedRealtimeNanos() - location.getElapsedRealtimeNanos()) / 1000000;
            value = location.hasAccuracy() ? "±" + Math.round(location.getAccuracy()) + " m"
                    + (age < 0 || age > 3000 ? " · stale" : "") : "Accuracy unavailable";
        } else if (locationManager != null && !locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            value = "GPS is off";
        }
        gpsStatus.setText("GPS · " + value);
        tuningGps.setText("Current GPS · " + value);
    }

    private void watchGps() {
        if (settingsGpsSubscribed || locationManager == null) return;
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, settingsGps);
            settingsGpsSubscribed = true;
        } catch (SecurityException ignored) {
            // The overlay action can request permission on Android 6 and later.
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == 1) watchGps();
    }

    @Override protected void onResume() {
        super.onResume();
        prefs.registerOnSharedPreferenceChangeListener(statusListener);
        watchGps();
        uiHandler.post(gpsTick);
        try {
            OverlayService.startIfEnabled(this);
        } catch (RuntimeException e) {
            prefs.edit().putString(OverlayService.SIGN_STATUS,
                    "Could not start overlay (" + e.getClass().getSimpleName() + ")").apply();
        }
        refresh();
    }

    @Override protected void onPause() {
        uiHandler.removeCallbacks(gpsTick);
        if (settingsGpsSubscribed) locationManager.removeUpdates(settingsGps);
        settingsGpsSubscribed = false;
        settingsFix = null;
        prefs.unregisterOnSharedPreferenceChangeListener(statusListener);
        super.onPause();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if((request!=2 && request!=3)||result!=RESULT_OK||data==null||data.getData()==null||importing)return;
        final Uri uri=data.getData();
        final Context app=getApplicationContext();
        prefs.edit().putBoolean("enabled",false).apply();stopService(new Intent(this,OverlayService.class));
        importing=true;refresh();
        new Thread(()->{
            String message;
            boolean roadMode = request == 3;
            try {
                int count;
                if (roadMode) {
                    try (RoadStore store = new RoadStore(app)) {
                        count = store.replace(app.getContentResolver().openInputStream(uri));
                    }
                } else {
                    try (SignStore store = new SignStore(app)) {
                        count = store.replace(app.getContentResolver().openInputStream(uri));
                    }
                }
                prefs.edit().putInt(roadMode ? "road_count" : "count", count)
                        .putBoolean("road_mode", roadMode).putBoolean("auto_area", false).apply();
                message = "Imported " + count + (roadMode ? " road segments" : " signs");
            } catch (Exception e) {
                message = "Import failed; previous database retained";
            }
            final String resultMessage=message;
            runOnUiThread(()->{importing=false;refresh();if(!isFinishing())Toast.makeText(this,resultMessage,Toast.LENGTH_LONG).show();});
        }).start();
    }
}
