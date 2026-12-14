package com.hueandlogic.nfcsweep;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Bluetooth LE sweep: lists every advertising device, classifies known
 * item-tracker signatures, alarms on new trackers, flags trackers that stay
 * with you, and offers a hot/cold finder on any device.
 */
public class BleActivity extends Activity {

    static final int BG = Color.parseColor("#0B1220");
    static final int CLEAR = Color.parseColor("#16A34A");
    static final int ALERT = Color.parseColor("#DC2626");
    static final int WARN = Color.parseColor("#D97706");
    static final int IDLE = Color.parseColor("#475569");
    static final int TEXT = Color.parseColor("#E2E8F0");
    static final int MUTED = Color.parseColor("#94A3B8");

    private static final long FOLLOW_MS = 10 * 60 * 1000L; // tracker seen 10+ min
    private static final long STALE_MS = 60 * 1000L;       // gone after 60 s silent

    private static final ParcelUuid SMARTTAG = uuid16(0xFD5A);
    private static final ParcelUuid TILE_A = uuid16(0xFEED);
    private static final ParcelUuid TILE_B = uuid16(0xFEEC);
    private static final ParcelUuid EDDYSTONE = uuid16(0xFEAA);
    private static final ParcelUuid DULT = uuid16(0xFCB2);

    static ParcelUuid uuid16(int v) {
        return ParcelUuid.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", v));
    }

    static class Dev {
        String addr, name = "", kind = "", detail = "";
        boolean tracker;
        int rssi, best = -127, count;
        long firstMs, lastMs;
        String firstTs;
    }

    private final Map<String, Dev> devs = new HashMap<>();
    private final List<String> events = new ArrayList<>();
    private final SimpleDateFormat ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
    private final Handler ui = new Handler(Looper.getMainLooper());

    private BluetoothLeScanner scanner;
    private boolean scanning;
    private String target; // hot/cold finder target
    private TextView status, sub, finder, list;
    private Button scanBtn;
    private ToneGenerator tone;
    private long lastBeep;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { tone = new ToneGenerator(AudioManager.STREAM_ALARM, 90); } catch (Exception ignored) {}
        buildUi();
    }

    private TextView tv(float sp, int c, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(sp); t.setTextColor(c);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void buildUi() {
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView title = tv(14, MUTED, true);
        title.setText("BLUETOOTH SWEEP  ·  TRACKER FINDER");
        root.addView(title);

        status = tv(28, Color.WHITE, true);
        status.setGravity(Gravity.CENTER);
        status.setPadding(pad, pad, pad, pad);
        root.addView(status);
        sub = tv(13, TEXT, false);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);

        finder = tv(15, Color.WHITE, true);
        finder.setGravity(Gravity.CENTER);
        finder.setPadding(0, pad / 2, 0, pad / 2);
        finder.setVisibility(View.GONE);
        root.addView(finder);

        LinearLayout row = new LinearLayout(this);
        scanBtn = new Button(this); scanBtn.setText("Start scan");
        Button stopFind = new Button(this); stopFind.setText("Stop finder");
        Button share = new Button(this); share.setText("Export");
        row.addView(scanBtn, new LinearLayout.LayoutParams(0, -2, 1.3f));
        row.addView(stopFind, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(share, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(row);

        TextView hint = tv(12, MUTED, false);
        hint.setText("Tap the list to aim the hot/cold finder. Each tap moves to the next live device, trackers first.");
        hint.setPadding(0, pad / 3, 0, pad / 3);
        root.addView(hint);

        ScrollView sv = new ScrollView(this);
        list = tv(13, TEXT, false);
        list.setTypeface(Typeface.MONOSPACE);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        scanBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (scanning) stop(); else start(); }
        });
        stopFind.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { target = null; finder.setVisibility(View.GONE); }
        });
        share.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, "Bluetooth sweep report");
                i.putExtra(Intent.EXTRA_TEXT, report(true));
                startActivity(Intent.createChooser(i, "Export report"));
            }
        });
        setStatus("READY", IDLE, "Scans Bluetooth LE. Flags AirTag / Find My, SmartTag, Tile, Google Find Hub trackers.");
        render();
    }

    private String[] neededPerms() {
        if (Build.VERSION.SDK_INT >= 31)
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_FINE_LOCATION};
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private boolean havePerms() {
        if (Build.VERSION.SDK_INT < 23) return true;
        for (String p : neededPerms())
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    private void start() {
        if (!havePerms()) { requestPermissions(neededPerms(), 1); return; }
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
        if (ad == null) { setStatus("NO BLUETOOTH", IDLE, ""); return; }
        if (!ad.isEnabled()) {
            setStatus("BLUETOOTH OFF", IDLE, "Turn Bluetooth on, then tap Start scan.");
            try { startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); } catch (Exception ignored) {}
            return;
        }
        scanner = ad.getBluetoothLeScanner();
        if (scanner == null) { setStatus("SCANNER UNAVAILABLE", IDLE, ""); return; }
        ScanSettings s = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        try {
            scanner.startScan(null, s, cb);
        } catch (SecurityException e) {
            setStatus("PERMISSION DENIED", IDLE, "Allow Nearby devices and Location for this app in Settings.");
            return;
        }
        scanning = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        scanBtn.setText("Stop scan");
        log("SCAN START");
        ui.post(tick);
    }

    private void stop() {
        scanning = false;
        try { if (scanner != null) scanner.stopScan(cb); } catch (Exception ignored) {}
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        scanBtn.setText("Start scan");
        ui.removeCallbacks(tick);
        log("SCAN STOP");
        setStatus("STOPPED", IDLE, devs.size() + " devices seen this session");
        render();
    }

    @Override
    public void onRequestPermissionsResult(int rc, String[] p, int[] g) {
        if (havePerms()) start();
        else setStatus("PERMISSION NEEDED", IDLE, "Nearby devices + Location are required to scan Bluetooth.");
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (scanning) stop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (tone != null) tone.release();
    }

    private final ScanCallback cb = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) { handle(r); }
        @Override public void onBatchScanResults(List<ScanResult> rs) { for (ScanResult r : rs) handle(r); }
        @Override public void onScanFailed(int code) {
            ui.post(new Runnable() { @Override public void run() {
                setStatus("SCAN FAILED", IDLE, "Error " + code + ". Toggle Bluetooth and try again.");
            }});
        }
    };

    private void handle(final ScanResult r) {
        ui.post(new Runnable() { @Override public void run() { onResult(r); } });
    }

    private void onResult(ScanResult r) {
        String addr = r.getDevice().getAddress();
        long now = SystemClock.elapsedRealtime();
        Dev d = devs.get(addr);
        boolean isNew = d == null;
        if (isNew) {
            d = new Dev();
            d.addr = addr; d.firstMs = now; d.firstTs = ts.format(new Date());
            devs.put(addr, d);
        }
        d.count++;
        d.lastMs = now;
        d.rssi = r.getRssi();
        if (d.rssi > d.best) d.best = d.rssi;
        ScanRecord rec = r.getScanRecord();
        if (rec != null) {
            if (rec.getDeviceName() != null) d.name = rec.getDeviceName();
            classify(d, rec);
        }
        if (isNew && d.tracker) {
            log("TRACKER  " + d.kind + "  " + addr + "  " + d.rssi + " dBm");
            alarm(true);
        }
        if (addr.equals(target)) finderUpdate(d);
    }

    /** Signature rules for item trackers. Unknown devices are still listed. */
    private void classify(Dev d, ScanRecord rec) {
        SparseArray<byte[]> m = rec.getManufacturerSpecificData();
        List<ParcelUuid> svc = rec.getServiceUuids();
        Map<ParcelUuid, byte[]> sd = rec.getServiceData();

        byte[] apple = m == null ? null : m.get(0x004C);
        if (apple != null && apple.length > 0) {
            int t = apple[0] & 0xFF;
            if (t == 0x12) {
                d.tracker = true;
                d.kind = "APPLE FIND MY";
                d.detail = "AirTag or Find My accessory away from its owner";
            } else if (t == 0x07) {
                d.kind = "Apple AirPods/Beats"; d.detail = "proximity pairing";
            } else if (t == 0x10) {
                d.kind = "Apple device"; d.detail = "iPhone/iPad/Mac nearby";
            } else if (d.kind.isEmpty()) {
                d.kind = "Apple"; d.detail = String.format("type 0x%02X", t);
            }
            return;
        }
        if ((sd != null && sd.containsKey(SMARTTAG)) || (svc != null && svc.contains(SMARTTAG))) {
            d.tracker = true; d.kind = "SAMSUNG SMARTTAG"; d.detail = "Galaxy SmartTag / SmartThings Find";
            return;
        }
        if (svc != null && (svc.contains(TILE_A) || svc.contains(TILE_B))
                || sd != null && (sd.containsKey(TILE_A) || sd.containsKey(TILE_B))) {
            d.tracker = true; d.kind = "TILE"; d.detail = "Tile tracker";
            return;
        }
        if (sd != null && sd.containsKey(DULT) || svc != null && svc.contains(DULT)) {
            d.tracker = true; d.kind = "TRACKER (DULT)"; d.detail = "Unwanted-tracking alert beacon";
            return;
        }
        byte[] edd = sd == null ? null : sd.get(EDDYSTONE);
        if (edd != null && edd.length > 0) {
            int f = edd[0] & 0xFF;
            if (f == 0x40 || f == 0x41) {
                d.tracker = true; d.kind = "GOOGLE FIND HUB";
                d.detail = f == 0x41 ? "Find Hub tracker in unwanted-tracking mode" : "Find Hub network tracker";
                return;
            }
            if (d.kind.isEmpty()) { d.kind = "Eddystone beacon"; d.detail = String.format("frame 0x%02X", f); }
            return;
        }
        if (m != null && m.size() > 0 && d.kind.isEmpty()) {
            int id = m.keyAt(0);
            d.kind = vendor(id);
            d.detail = String.format("mfr 0x%04X", id);
        }
    }

    private static String vendor(int id) {
        switch (id) {
            case 0x0075: return "Samsung";
            case 0x0006: return "Microsoft";
            case 0x00E0: return "Google";
            case 0x0157: return "Huami/Amazfit";
            case 0x038F: return "Xiaomi";
            case 0x0087: return "Garmin";
            case 0x0059: return "Nordic chip";
            case 0x02E5: return "Espressif (ESP32)";
            case 0x000D: return "Texas Instruments chip";
            default: return "Unknown";
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!scanning) return;
            long now = SystemClock.elapsedRealtime();
            int live = 0, trackers = 0, following = 0;
            for (Dev d : devs.values()) {
                if (now - d.lastMs > STALE_MS) continue;
                live++;
                if (d.tracker) {
                    trackers++;
                    if (now - d.firstMs > FOLLOW_MS) following++;
                }
            }
            if (following > 0) {
                setStatus("TRACKER STAYING WITH YOU", ALERT,
                        following + " tracker(s) in range 10+ min. Move locations; if it stays, use the finder.");
            } else if (trackers > 0) {
                setStatus(trackers + " TRACKER(S) NEARBY", WARN,
                        live + " devices live. Trackers near other people are common; watch for one that stays.");
            } else {
                setStatus("NO TRACKERS", CLEAR, live + " Bluetooth devices in range");
            }
            render();
            ui.postDelayed(this, 1500);
        }
    };

    private void finderUpdate(Dev d) {
        finder.setVisibility(View.VISIBLE);
        int rssi = d.rssi;
        String heat = rssi > -50 ? "VERY HOT (<~1 m)" : rssi > -65 ? "HOT" : rssi > -80 ? "WARM" : "COLD";
        StringBuilder bar = new StringBuilder();
        int n = Math.max(0, Math.min(20, (rssi + 100) / 3));
        for (int i = 0; i < 20; i++) bar.append(i < n ? '█' : '·');
        finder.setText("FINDER  " + (d.kind.isEmpty() ? d.addr : d.kind) + "\n" + bar + "  " + rssi + " dBm  " + heat);
        finder.setBackgroundColor(rssi > -65 ? ALERT : rssi > -80 ? WARN : IDLE);
        long now = SystemClock.elapsedRealtime();
        long gap = rssi > -50 ? 150 : rssi > -65 ? 400 : rssi > -80 ? 900 : 1800;
        if (tone != null && now - lastBeep > gap) {
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 60);
            lastBeep = now;
        }
    }

    private void alarm(boolean big) {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            long[] p = big ? new long[]{0, 400, 120, 400, 120, 400} : new long[]{0, 120};
            if (v != null) {
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(p, -1));
                else v.vibrate(p, -1);
            }
        } catch (Exception ignored) {}
        if (tone != null) tone.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 700);
    }

    private List<Dev> sorted() {
        List<Dev> l = new ArrayList<>(devs.values());
        Collections.sort(l, new Comparator<Dev>() {
            @Override public int compare(Dev a, Dev b) {
                if (a.tracker != b.tracker) return a.tracker ? -1 : 1;
                return b.rssi - a.rssi;
            }
        });
        return l;
    }

    private String report(boolean all) {
        long now = SystemClock.elapsedRealtime();
        StringBuilder sb = new StringBuilder();
        if (all) {
            sb.append("BLUETOOTH SWEEP REPORT  ").append(ts.format(new Date())).append('\n')
              .append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
              .append("Seen: ").append(devs.size()).append("\n\n");
        }
        for (Dev d : sorted()) {
            boolean live = now - d.lastMs <= STALE_MS;
            if (!all && !live && !d.tracker) continue;
            long mins = (d.lastMs - d.firstMs) / 60000;
            sb.append(d.tracker ? "!! " : "   ")
              .append(d.kind.isEmpty() ? "Unknown" : d.kind)
              .append(d.name.isEmpty() ? "" : "  \"" + d.name + "\"").append('\n')
              .append("   ").append(d.addr).append("  ").append(live ? d.rssi + " dBm" : "gone")
              .append("  best ").append(d.best).append("  ").append(mins).append(" min").append('\n');
            if (!d.detail.isEmpty()) sb.append("   ").append(d.detail).append('\n');
        }
        if (all) {
            sb.append("\nEVENTS\n");
            for (String e : events) sb.append(e).append('\n');
        }
        return sb.toString();
    }

    private void render() {
        if (devs.isEmpty()) {
            list.setText("No devices yet.\n\nNote: trackers change their Bluetooth address from time to time, so one tracker can show up as a new entry after a while.");
            list.setOnClickListener(null);
            return;
        }
        list.setText(report(false));
        list.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickTarget(); }
        });
    }

    /** Simple picker: cycles finder through live devices, strongest trackers first. */
    private void pickTarget() {
        List<Dev> l = sorted();
        long now = SystemClock.elapsedRealtime();
        List<Dev> live = new ArrayList<>();
        for (Dev d : l) if (now - d.lastMs <= STALE_MS) live.add(d);
        if (live.isEmpty()) return;
        int idx = 0;
        for (int i = 0; i < live.size(); i++) if (live.get(i).addr.equals(target)) idx = i + 1;
        Dev t = live.get(idx % live.size());
        target = t.addr;
        finderUpdate(t);
    }

    private void setStatus(String s, int c, String d) {
        status.setText(s); status.setBackgroundColor(c); sub.setText(d);
    }

    private void log(String s) { events.add(ts.format(new Date()) + "  " + s); }
}
