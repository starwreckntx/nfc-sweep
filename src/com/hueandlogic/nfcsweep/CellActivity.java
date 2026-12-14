package com.hueandlogic.nfcsweep;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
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
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoWcdma;
import android.telephony.TelephonyManager;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Cell watch: monitors THIS phone's own cellular link for the signs of a
 * cell-site simulator (IMSI catcher / "stingray"): forced 2G/3G downgrade,
 * serving cell that reports no neighbours, area-code jumps, sudden signal
 * spikes. A phone cannot hear other devices' transmissions; this watches
 * what the network does to the phone itself.
 */
public class CellActivity extends Activity {

    private static final int BG = BleActivity.BG, CLEAR = BleActivity.CLEAR, ALERT = BleActivity.ALERT,
            WARN = BleActivity.WARN, IDLE = BleActivity.IDLE, TEXT = BleActivity.TEXT, MUTED = BleActivity.MUTED;

    private TelephonyManager tm;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
    private final List<String> events = new ArrayList<>();
    private TextView status, sub, now, log;
    private Button btn;
    private boolean watching;
    private ToneGenerator tone;

    private String lastServing = null, lastArea = null, lastGen = null;
    private int lastDbm = Integer.MIN_VALUE;
    private int downgrades, areaChanges, cellChanges;
    private String current = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        tm = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
        try { tone = new ToneGenerator(AudioManager.STREAM_ALARM, 90); } catch (Exception ignored) {}
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView title = new TextView(this);
        title.setText("CELL WATCH  ·  2G / FAKE-TOWER INDICATORS");
        title.setTextColor(MUTED); title.setTextSize(14); title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(28); status.setTextColor(Color.WHITE); status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setGravity(Gravity.CENTER); status.setPadding(pad, pad, pad, pad);
        root.addView(status);
        sub = new TextView(this);
        sub.setTextColor(TEXT); sub.setTextSize(13); sub.setGravity(Gravity.CENTER);
        root.addView(sub);

        LinearLayout row = new LinearLayout(this);
        btn = new Button(this); btn.setText("Start watch");
        Button share = new Button(this); share.setText("Export");
        row.addView(btn, new LinearLayout.LayoutParams(0, -2, 1.4f));
        row.addView(share, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(row);

        now = new TextView(this);
        now.setTextColor(TEXT); now.setTextSize(13); now.setTypeface(Typeface.MONOSPACE);
        now.setPadding(0, pad / 2, 0, pad / 2);
        root.addView(now);

        TextView lt = new TextView(this);
        lt.setText("EVENTS"); lt.setTextColor(MUTED); lt.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(lt);
        ScrollView sv = new ScrollView(this);
        log = new TextView(this);
        log.setTextColor(TEXT); log.setTextSize(12); log.setTypeface(Typeface.MONOSPACE);
        sv.addView(log);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (watching) stop(); else start(); }
        });
        share.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, "Cell watch report");
                i.putExtra(Intent.EXTRA_TEXT, report());
                startActivity(Intent.createChooser(i, "Export report"));
            }
        });
        setStatus("READY", IDLE, "Watches this phone's own link for 2G downgrades and fake-tower signs.");
    }

    private final String[] perms = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.READ_PHONE_STATE};

    private boolean havePerms() {
        if (Build.VERSION.SDK_INT < 23) return true;
        for (String p : perms) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    private void start() {
        if (tm == null) { setStatus("NO TELEPHONY", IDLE, ""); return; }
        if (!havePerms()) { requestPermissions(perms, 2); return; }
        watching = true;
        btn.setText("Stop watch");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ev("WATCH START");
        ui.post(poll);
    }

    private void stop() {
        watching = false;
        ui.removeCallbacks(poll);
        btn.setText("Start watch");
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ev("WATCH STOP");
        setStatus("STOPPED", IDLE, downgrades + " downgrade(s), " + areaChanges + " area change(s)");
    }

    @Override
    public void onRequestPermissionsResult(int rc, String[] p, int[] g) {
        if (havePerms()) start();
        else setStatus("PERMISSION NEEDED", IDLE, "Location + Phone are required to read cell info.");
    }

    @Override protected void onPause() { super.onPause(); if (watching) stop(); }
    @Override protected void onDestroy() { super.onDestroy(); if (tone != null) tone.release(); }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!watching) return;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    tm.requestCellInfoUpdate(getMainExecutor(), new TelephonyManager.CellInfoCallback() {
                        @Override public void onCellInfo(List<CellInfo> cells) { analyse(cells); }
                    });
                } else {
                    analyse(tm.getAllCellInfo());
                }
            } catch (SecurityException e) {
                setStatus("PERMISSION DENIED", IDLE, "Allow Location and Phone for this app.");
            } catch (Exception e) {
                analyse(safeAll());
            }
            ui.postDelayed(this, 3000);
        }
    };

    private List<CellInfo> safeAll() {
        try { return tm.getAllCellInfo(); } catch (Exception e) { return null; }
    }

    private static String gen(CellInfo c) {
        if (c instanceof CellInfoGsm) return "2G";
        if (c instanceof CellInfoWcdma) return "3G";
        if (c instanceof CellInfoLte) return "4G";
        String n = c.getClass().getSimpleName();
        if (n.contains("Nr")) return "5G";
        if (n.contains("Cdma")) return "2G/CDMA";
        if (n.contains("Tdscdma")) return "3G";
        return "?";
    }

    private static int dbm(CellInfo c) {
        try {
            if (c instanceof CellInfoGsm) return ((CellInfoGsm) c).getCellSignalStrength().getDbm();
            if (c instanceof CellInfoWcdma) return ((CellInfoWcdma) c).getCellSignalStrength().getDbm();
            if (c instanceof CellInfoLte) return ((CellInfoLte) c).getCellSignalStrength().getDbm();
        } catch (Exception ignored) {}
        return Integer.MIN_VALUE;
    }

    /** Returns {cellKey, areaKey, label}. */
    private static String[] ids(CellInfo c) {
        if (c instanceof CellInfoGsm) {
            CellIdentityGsm i = ((CellInfoGsm) c).getCellIdentity();
            return new String[]{"G" + i.getCid(), "LAC" + i.getLac(),
                    "GSM  CID " + i.getCid() + "  LAC " + i.getLac() + "  MCC/MNC " + i.getMcc() + "/" + i.getMnc()};
        }
        if (c instanceof CellInfoWcdma) {
            CellIdentityWcdma i = ((CellInfoWcdma) c).getCellIdentity();
            return new String[]{"W" + i.getCid(), "LAC" + i.getLac(),
                    "WCDMA CID " + i.getCid() + "  LAC " + i.getLac() + "  PSC " + i.getPsc()};
        }
        if (c instanceof CellInfoLte) {
            CellIdentityLte i = ((CellInfoLte) c).getCellIdentity();
            return new String[]{"L" + i.getCi(), "TAC" + i.getTac(),
                    "LTE  CI " + i.getCi() + "  TAC " + i.getTac() + "  PCI " + i.getPci()
                            + (Build.VERSION.SDK_INT >= 24 ? "  EARFCN " + i.getEarfcn() : "")};
        }
        String s = c.toString();
        return new String[]{s.hashCode() + "", "?", s.length() > 90 ? s.substring(0, 90) : s};
    }

    private void analyse(List<CellInfo> cells) {
        if (!watching) return;
        if (cells == null || cells.isEmpty()) {
            setStatus("NO CELL INFO", WARN, "No cell data. Is there a SIM, and is airplane mode off?");
            return;
        }
        CellInfo serving = null;
        int neighbours = 0;
        StringBuilder sb = new StringBuilder();
        for (CellInfo c : cells) {
            if (c.isRegistered()) { if (serving == null) serving = c; }
            else neighbours++;
        }
        String netType = netTypeName();
        sb.append("Network type: ").append(netType).append('\n');
        if (serving != null) {
            String[] id = ids(serving);
            sb.append("Serving: ").append(gen(serving)).append("  ").append(dbm(serving)).append(" dBm\n  ")
              .append(id[2]).append('\n');
        }
        sb.append("Neighbour cells reported: ").append(neighbours).append('\n');
        int shown = 0;
        for (CellInfo c : cells) {
            if (c.isRegistered() || shown >= 6) continue;
            sb.append("  · ").append(gen(c)).append(' ').append(dbm(c)).append(" dBm  ").append(ids(c)[2]).append('\n');
            shown++;
        }
        current = sb.toString();
        now.setText(current);

        if (serving == null) { setStatus("NOT REGISTERED", WARN, "Phone isn't attached to any cell right now."); return; }

        String g = gen(serving);
        String[] id = ids(serving);
        int d = dbm(serving);
        List<String> flags = new ArrayList<>();
        int level = 0; // 0 clear, 1 warn, 2 alert

        boolean is2g = g.startsWith("2G");
        if (is2g) { flags.add("Connected over 2G: no mutual authentication, the classic IMSI-catcher downgrade"); level = 2; }
        else if (g.equals("3G") && lastGen != null && (lastGen.equals("4G") || lastGen.equals("5G"))) {
            flags.add("Dropped from " + lastGen + " to 3G"); level = Math.max(level, 1);
        }
        if (lastGen != null && !g.equals(lastGen)) {
            ev("GEN " + lastGen + " -> " + g);
            if (is2g || (g.equals("3G") && !lastGen.startsWith("2G"))) { downgrades++; alarm(is2g); }
        }
        if (neighbours == 0) { flags.add("Serving cell reports no neighbour cells (fake towers often do this)"); level = Math.max(level, 1); }
        if (lastArea != null && !id[1].equals(lastArea)) {
            areaChanges++; ev("AREA " + lastArea + " -> " + id[1]);
            flags.add("Location/tracking area code changed (" + lastArea + " → " + id[1] + ")");
            level = Math.max(level, 1);
        }
        if (lastServing != null && !id[0].equals(lastServing)) { cellChanges++; ev("CELL " + lastServing + " -> " + id[0] + "  " + d + " dBm"); }
        if (lastDbm != Integer.MIN_VALUE && d != Integer.MIN_VALUE && d - lastDbm >= 25) {
            flags.add("Signal jumped +" + (d - lastDbm) + " dB in seconds"); level = Math.max(level, 1);
            ev("SPIKE " + lastDbm + " -> " + d + " dBm");
        }
        lastGen = g; lastArea = id[1]; lastServing = id[0]; lastDbm = d;

        String detail = flags.isEmpty() ? "Serving " + g + ", " + neighbours + " neighbours. Nothing unusual."
                : join(flags);
        if (level == 2) setStatus("2G DOWNGRADE", ALERT, detail);
        else if (level == 1) setStatus("CHECK", WARN, detail + "\n(One sign alone is often normal: dead zones, moving, rural towers.)");
        else setStatus("NORMAL", CLEAR, detail);
        renderLog();
    }

    private String netTypeName() {
        int t;
        try {
            t = Build.VERSION.SDK_INT >= 24 ? tm.getDataNetworkType() : tm.getNetworkType();
        } catch (SecurityException e) { return "(no permission)"; }
        switch (t) {
            case TelephonyManager.NETWORK_TYPE_GPRS: return "GPRS (2G)";
            case TelephonyManager.NETWORK_TYPE_EDGE: return "EDGE (2G)";
            case TelephonyManager.NETWORK_TYPE_CDMA: return "CDMA (2G)";
            case TelephonyManager.NETWORK_TYPE_1xRTT: return "1xRTT (2G)";
            case TelephonyManager.NETWORK_TYPE_GSM: return "GSM (2G)";
            case TelephonyManager.NETWORK_TYPE_UMTS: return "UMTS (3G)";
            case TelephonyManager.NETWORK_TYPE_HSDPA: case TelephonyManager.NETWORK_TYPE_HSUPA:
            case TelephonyManager.NETWORK_TYPE_HSPA: case TelephonyManager.NETWORK_TYPE_HSPAP: return "HSPA (3G)";
            case TelephonyManager.NETWORK_TYPE_LTE: return "LTE (4G)";
            case 20: return "NR (5G)";
            case TelephonyManager.NETWORK_TYPE_UNKNOWN: return "unknown / no data";
            default: return "type " + t;
        }
    }

    private static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (String s : l) { if (sb.length() > 0) sb.append('\n'); sb.append("• ").append(s); }
        return sb.toString();
    }

    private void alarm(boolean big) {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            long[] p = big ? new long[]{0, 500, 150, 500, 150, 500} : new long[]{0, 200};
            if (v != null) {
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(p, -1));
                else v.vibrate(p, -1);
            }
        } catch (Exception ignored) {}
        if (tone != null) tone.startTone(big ? ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK : ToneGenerator.TONE_PROP_BEEP2, big ? 900 : 200);
    }

    private void ev(String s) { events.add(ts.format(new Date()) + "  " + s); renderLog(); }

    private void renderLog() {
        StringBuilder sb = new StringBuilder();
        for (int i = events.size() - 1; i >= 0; i--) sb.append(events.get(i)).append('\n');
        log.setText(sb.length() == 0 ? "No events yet." : sb.toString());
    }

    private String report() {
        StringBuilder sb = new StringBuilder();
        sb.append("CELL WATCH REPORT  ").append(ts.format(new Date())).append('\n')
          .append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
          .append("Downgrades: ").append(downgrades).append("  Area changes: ").append(areaChanges)
          .append("  Cell changes: ").append(cellChanges).append("\n\nCURRENT\n").append(current).append("\nEVENTS\n");
        for (String e : events) sb.append(e).append('\n');
        return sb.toString();
    }

    private void setStatus(String s, int c, String d) { status.setText(s); status.setBackgroundColor(c); sub.setText(d); }
}
