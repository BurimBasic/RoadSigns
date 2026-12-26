package io.github.burimbasic.roadsigns;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

public final class SettingsActivity extends Activity {
    private SharedPreferences prefs;
    private LinearLayout root;
    private TextView status;
    private SignView preview;
    private Button toggle, importButton, roadImportButton;
    private boolean importing;
    private CheckBox autoArea;
    private TextView coverageStatus;
    private TextView signStatus;
    private final SharedPreferences.OnSharedPreferenceChangeListener statusListener =
            (settings, key) -> { if ("auto_status".equals(key) || "auto_area".equals(key) || OfflineArea.STATUS.equals(key) || OverlayService.SIGN_STATUS.equals(key)
                    || OverlayService.DRIVE_STATUS.equals(key)) refresh(); };
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        prefs=getSharedPreferences(OverlayService.PREFS,0);
        ScrollView scroll=new ScrollView(this);
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        int pad=16; root.setPadding(pad,pad,pad,pad); scroll.addView(root); setContentView(scroll);
        TextView title=new TextView(this); title.setText(R.string.app_name); title.setTextSize(26); root.addView(title);
        status=new TextView(this); root.addView(status);
        toggle=button("Enable overlay",new View.OnClickListener(){ public void onClick(View v){toggle();}});
        signStatus = new TextView(this);
        root.addView(signStatus);
        autoArea = new CheckBox(this);
        autoArea.setText("Download road area automatically");
        autoArea.setChecked(prefs.getBoolean("auto_area", true));
        autoArea.setOnCheckedChangeListener((box, checked) -> {
            prefs.edit().putBoolean("auto_area", checked).apply();
            refresh();
        });
        root.addView(autoArea);
        button("Prepare offline square", v -> chooseOfflineArea());
        coverageStatus = new TextView(this);
        root.addView(coverageStatus);
        CheckBox boot=new CheckBox(this); boot.setText("Start after boot"); boot.setChecked(prefs.getBoolean("boot",false));
        boot.setOnCheckedChangeListener((b1,checked)->prefs.edit().putBoolean("boot",checked).apply()); root.addView(boot);
        TextView demo=new TextView(this); demo.setText("Preview (sample only)"); root.addView(demo);
        preview=new SignView(this); preview.showLimit(50);
        int previewSize = SignView.clampSize(prefs.getInt("size", SignView.DEFAULT_SIZE_PX));
        root.addView(preview, new LinearLayout.LayoutParams(previewSize, previewSize));
        slider("Size (px)", "size", SignView.MIN_SIZE_PX, SignView.MAX_SIZE_PX, SignView.DEFAULT_SIZE_PX);
        slider("Horizontal position (%)","x",0,100,100);
        slider("Vertical position (%)","y",0,100,0);
        importButton = button("Import point signs CSV", v -> pickCsv(2));
        roadImportButton = button("Import road segments CSV", v -> pickCsv(3));
        TextView note=new TextView(this);
        note.setText("Automatic downloads send the map area bounds to VK Maps or Private.coffee. OpenStreetMap road data: © OpenStreetMap contributors (ODbL). Always follow actual road signs.");
        root.addView(note); refresh();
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
    private Button button(String text,View.OnClickListener listener) {
        Button b=new Button(this);b.setText(text);b.setOnClickListener(listener);root.addView(b);return b;
    }
    private void slider(String label,String key,int min,int max,int def) {
        TextView value=new TextView(this); root.addView(value);
        SeekBar s=new SeekBar(this); s.setMax(max-min);
        int current=Math.max(min, Math.min(max, prefs.getInt(key, def)));
        s.setProgress(current-min);value.setText(label+": "+current);root.addView(s);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int progress,boolean user) {
                int n=min+progress; value.setText(label+": "+n);prefs.edit().putInt(key,n).apply();
                if("size".equals(key)){preview.setLayoutParams(new LinearLayout.LayoutParams(n,n));}
            }
        });
    }
    private void toggle() {
        if(importing)return;
        if(prefs.getBoolean("enabled",false)){
            prefs.edit().putBoolean("enabled",false).apply();stopService(new Intent(this,OverlayService.class));refresh();return;
        }
        if(Build.VERSION.SDK_INT>=23){
            if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
                requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION},1);return;
            }
            if(!Settings.canDrawOverlays(this)){
                try{startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));}
                catch(ActivityNotFoundException e){Toast.makeText(this,"Overlay permission not available",Toast.LENGTH_LONG).show();}
                return;
            }
        }
        if(!prefs.getBoolean("auto_area",true) && prefs.getInt(prefs.getBoolean("road_mode",false) ? "road_count" : "count",0)==0){Toast.makeText(this,"Import an offline dataset first",Toast.LENGTH_LONG).show();return;}
        prefs.edit().putBoolean("enabled",true).apply();
        try { OverlayService.startIfEnabled(this); }
        catch(RuntimeException e){prefs.edit().putBoolean("enabled",false).apply();Toast.makeText(this,"Unable to start overlay",Toast.LENGTH_LONG).show();}
        refresh();
    }
    private void refresh(){
        boolean enabled=prefs.getBoolean("enabled",false);
        if(toggle!=null){toggle.setText(enabled?"Disable overlay":"Enable overlay");toggle.setEnabled(!importing);}
        if(importButton!=null)importButton.setEnabled(!importing);
        if (roadImportButton != null) roadImportButton.setEnabled(!importing);
        boolean auto = prefs.getBoolean("auto_area", true);
        if (autoArea.isChecked() != auto) autoArea.setChecked(auto);
        autoArea.setEnabled(!importing);
        coverageStatus.setText(prefs.getString(OfflineArea.STATUS, ""));
        String lastDrive = prefs.getString(OverlayService.DRIVE_STATUS, "");
        String live = prefs.getString(OverlayService.SIGN_STATUS, "Waiting for overlay service");
        signStatus.setText((enabled ? "Sign: " + live : "Sign: overlay disabled") +
                (lastDrive.isEmpty() || (enabled && lastDrive.equals(live))
                        ? "" : "\nLast drive: " + lastDrive));
        boolean roadMode = prefs.getBoolean("road_mode", false);
        int count = prefs.getInt(roadMode ? "road_count" : "count", 0);
        if (status != null) status.setText(importing ? "Importing…" :
                "Overlay requested: " + (enabled ? "ON" : "OFF") + "  |  " +
                (auto ? prefs.getString("auto_status", "Waiting for GPS and connection") :
                        (roadMode ? "Road segments: " : "Point signs: ") + count));
    }
    @Override protected void onResume(){
        super.onResume();
        prefs.registerOnSharedPreferenceChangeListener(statusListener);
        refresh();
    }
    @Override protected void onPause(){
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
