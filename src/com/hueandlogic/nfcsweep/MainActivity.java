package com.hueandlogic.nfcsweep;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.Ndef;
import android.nfc.tech.NfcA;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * NFC Sweep: holds the phone's NFC reader open continuously and raises an
 * alarm the instant any NFC chip answers. Phone NFC range is ~1-4 cm, so the
 * user sweeps the back of the phone slowly over surfaces and objects.
 *
 * Reader mode also stops any other app (browser, wallet, launcher) from
 * acting on a tag while this screen is open, so a planted tag can't push a
 * URL or app intent at the phone during a sweep.
 */
public class MainActivity extends Activity implements NfcAdapter.ReaderCallback {

    private static final int BG = Color.parseColor("#0B1220");
    private static final int CLEAR = Color.parseColor("#16A34A");
    private static final int ALERT = Color.parseColor("#DC2626");
    private static final int IDLE = Color.parseColor("#475569");
    private static final int TEXT = Color.parseColor("#E2E8F0");
    private static final int MUTED = Color.parseColor("#94A3B8");

    private NfcAdapter nfc;
    private TextView status, sub, counter, logView;
    private Button sweepBtn;
    private boolean sweeping = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private ToneGenerator tone;

    private static class Hit {
        String uid, techs, detail, first, last;
        int count;
    }
    private final Map<String, Hit> hits = new LinkedHashMap<>();
    private final List<String> events = new ArrayList<>();
    private final SimpleDateFormat ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    private final Runnable backToClear = new Runnable() {
        @Override public void run() { if (sweeping) showClear(); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        nfc = NfcAdapter.getDefaultAdapter(this);
        try { tone = new ToneGenerator(AudioManager.STREAM_ALARM, 100); } catch (Exception ignored) {}
        buildUi();
    }

    private TextView tv(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button btn(String label) {
        Button x = new Button(this);
        x.setText(label);
        x.setAllCaps(true);
        return x;
    }

    private void buildUi() {
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView title = tv(14, MUTED, true);
        title.setText("NFC SWEEP  ·  HUE & LOGIC");
        root.addView(title);

        LinearLayout nav = new LinearLayout(this);
        Button bt = btn("Bluetooth");
        Button cell = btn("Cell watch");
        nav.addView(bt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        nav.addView(cell, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(nav);
        bt.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, BleActivity.class)); }
        });
        cell.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, CellActivity.class)); }
        });

        status = tv(34, Color.WHITE, true);
        status.setGravity(Gravity.CENTER);
        status.setPadding(pad, pad * 2, pad, pad * 2);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = pad;
        root.addView(status, lp);

        sub = tv(14, TEXT, false);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, pad / 2, 0, pad / 2);
        root.addView(sub);

        counter = tv(16, TEXT, true);
        counter.setGravity(Gravity.CENTER);
        root.addView(counter);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        sweepBtn = btn("Start sweep");
        Button share = btn("Export");
        Button clear = btn("Clear");
        LinearLayout.LayoutParams w = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(sweepBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f));
        row.addView(share, w);
        row.addView(clear, w);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = pad;
        root.addView(row, rlp);

        TextView logTitle = tv(13, MUTED, true);
        logTitle.setText("DETECTION LOG");
        logTitle.setPadding(0, pad, 0, pad / 4);
        root.addView(logTitle);

        ScrollView sv = new ScrollView(this);
        logView = tv(13, TEXT, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        sv.addView(logView);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        sweepBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (sweeping) stopSweep(); else startSweep();
            }
        });
        share.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { exportLog(); }
        });
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hits.clear(); events.clear(); renderLog();
                if (sweeping) showClear(); else showIdle();
            }
        });
        renderLog();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (nfc == null) {
            setStatus("NO NFC", IDLE, "This phone has no NFC hardware.");
            sweepBtn.setEnabled(false);
            return;
        }
        if (!nfc.isEnabled()) {
            sweeping = false;
            setStatus("NFC IS OFF", IDLE, "Tap START to open settings and turn NFC on.");
            sweepBtn.setText("Turn on NFC");
            return;
        }
        if (sweeping) enableReader(); else { sweepBtn.setText("Start sweep"); showIdle(); }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Android only allows reader mode while the app is in the foreground.
        if (nfc != null) try { nfc.disableReaderMode(this); } catch (Exception ignored) {}
    }

    private void startSweep() {
        if (nfc == null) return;
        if (!nfc.isEnabled()) {
            startActivity(new Intent(Settings.ACTION_NFC_SETTINGS));
            return;
        }
        sweeping = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        enableReader();
        log("SWEEP START");
        sweepBtn.setText("Stop sweep");
        showClear();
    }

    private void stopSweep() {
        sweeping = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (nfc != null) try { nfc.disableReaderMode(this); } catch (Exception ignored) {}
        log("SWEEP STOP — " + hits.size() + " unique chip(s)");
        sweepBtn.setText("Start sweep");
        showIdle();
    }

    private void enableReader() {
        int flags = NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B
                | NfcAdapter.FLAG_READER_NFC_F | NfcAdapter.FLAG_READER_NFC_V
                | NfcAdapter.FLAG_READER_NFC_BARCODE
                | NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS;
        Bundle opts = new Bundle();
        // Poll fast so a quick pass over a hidden chip still registers.
        opts.putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250);
        nfc.enableReaderMode(this, this, flags, opts);
    }

    @Override
    public void onTagDiscovered(Tag tag) {
        // Runs on a binder thread: do the I/O here, then post to UI.
        final String uid = hex(tag.getId());
        final String techs = techList(tag);
        final String detail = probe(tag);
        final String now = ts.format(new Date());
        ui.post(new Runnable() {
            @Override public void run() { onHit(uid, techs, detail, now); }
        });
    }

    private void onHit(String uid, String techs, String detail, String now) {
        String key = uid.isEmpty() ? ("noid-" + techs) : uid;
        Hit h = hits.get(key);
        boolean isNew = h == null;
        if (isNew) {
            h = new Hit();
            h.uid = uid.isEmpty() ? "(no UID / randomized)" : uid;
            h.techs = techs;
            h.first = now;
            hits.put(key, h);
        }
        h.count++;
        h.last = now;
        if (detail != null && !detail.isEmpty()) h.detail = detail;
        log((isNew ? "NEW  " : "SEEN ") + h.uid + "  [" + techs + "]");

        setStatus("CHIP DETECTED", ALERT,
                (isNew ? "New chip: " : "Seen again: ") + h.uid + "\n" + techs);
        alarm(isNew);
        ui.removeCallbacks(backToClear);
        ui.postDelayed(backToClear, 4000);
        renderLog();
    }

    private void alarm(boolean isNew) {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            long[] pattern = isNew ? new long[]{0, 400, 120, 400, 120, 400} : new long[]{0, 150};
            if (v != null) {
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, -1));
                else v.vibrate(pattern, -1);
            }
        } catch (Exception ignored) {}
        if (tone != null) {
            tone.startTone(isNew ? ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK
                    : ToneGenerator.TONE_PROP_BEEP, isNew ? 900 : 150);
        }
    }

    /** Pull whatever identifying detail the chip will give without writing to it. */
    private String probe(Tag tag) {
        StringBuilder sb = new StringBuilder();
        try {
            NfcA a = NfcA.get(tag);
            if (a != null) {
                sb.append("ATQA=").append(hex(a.getAtqa()))
                  .append(" SAK=").append(String.format("%02X", a.getSak())).append(' ');
            }
            MifareClassic mc = MifareClassic.get(tag);
            if (mc != null) sb.append("MIFARE Classic ").append(mc.getSize()).append("B ");
            MifareUltralight mu = MifareUltralight.get(tag);
            if (mu != null) sb.append(mu.getType() == MifareUltralight.TYPE_ULTRALIGHT_C
                    ? "Ultralight C " : "Ultralight/NTAG ");
            if (IsoDep.get(tag) != null) sb.append("ISO-DEP (smart card / phone emulation) ");
            Ndef n = Ndef.get(tag);
            if (n != null) {
                n.connect();
                sb.append("NDEF ").append(n.getType()).append(n.isWritable() ? " writable" : " read-only");
                NdefMessage m = n.getNdefMessage();
                if (m != null) {
                    for (NdefRecord r : m.getRecords()) sb.append("\n    payload: ").append(describe(r));
                }
                n.close();
            }
        } catch (Exception e) {
            sb.append("(read cut short: ").append(e.getClass().getSimpleName()).append(')');
        }
        return sb.toString().trim();
    }

    private String describe(NdefRecord r) {
        try {
            if (r.toUri() != null) return "URI " + r.toUri();
        } catch (Exception ignored) {}
        byte[] p = r.getPayload();
        if (r.getTnf() == NdefRecord.TNF_WELL_KNOWN && p.length > 1
                && java.util.Arrays.equals(r.getType(), NdefRecord.RTD_TEXT)) {
            int langLen = p[0] & 0x3F;
            if (p.length > 1 + langLen)
                return "TEXT \"" + new String(p, 1 + langLen, p.length - 1 - langLen,
                        Charset.forName("UTF-8")) + "\"";
        }
        if (r.getTnf() == NdefRecord.TNF_MIME_MEDIA)
            return "MIME " + new String(r.getType(), Charset.forName("US-ASCII")) + " (" + p.length + " bytes)";
        return "TNF " + r.getTnf() + " (" + p.length + " bytes)";
    }

    private static String techList(Tag tag) {
        StringBuilder sb = new StringBuilder();
        for (String t : tag.getTechList()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(t.substring(t.lastIndexOf('.') + 1));
        }
        return sb.toString();
    }

    private static String hex(byte[] b) {
        if (b == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            if (sb.length() > 0) sb.append(':');
            sb.append(String.format("%02X", x));
        }
        return sb.toString();
    }

    private void showClear() {
        setStatus("CLEAR", CLEAR, "Sweeping. Move the BACK of the phone slowly, ~1–2 cm from each surface.");
    }

    private void showIdle() {
        setStatus("READY", IDLE, "Tap START SWEEP. Phone NFC only reaches about 1–4 cm.");
    }

    private void setStatus(String s, int color, String detail) {
        status.setText(s);
        status.setBackgroundColor(color);
        sub.setText(detail);
        counter.setText(hits.isEmpty() ? "0 chips found" : hits.size() + " unique chip(s) found");
    }

    private void log(String line) {
        events.add(ts.format(new Date()) + "  " + line);
    }

    private String report() {
        StringBuilder sb = new StringBuilder();
        sb.append("NFC SWEEP REPORT  ").append(ts.format(new Date())).append('\n');
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("Unique chips: ").append(hits.size()).append("\n\n");
        int i = 1;
        for (Hit h : hits.values()) {
            sb.append('#').append(i++).append("  UID ").append(h.uid).append('\n')
              .append("    tech: ").append(h.techs).append('\n');
            if (h.detail != null) sb.append("    ").append(h.detail).append('\n');
            sb.append("    hits: ").append(h.count).append("  first ").append(h.first)
              .append("  last ").append(h.last).append("\n\n");
        }
        sb.append("EVENTS\n");
        for (String e : events) sb.append(e).append('\n');
        return sb.toString();
    }

    private void renderLog() {
        if (hits.isEmpty() && events.isEmpty()) {
            logView.setText("No chips detected yet.\n\nNote: your own cards (bank, ID, transit) and phone cases with NFC will trigger this too. Keep them away from the phone while sweeping.");
            return;
        }
        logView.setText(report());
    }

    private void exportLog() {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "NFC sweep report");
        i.putExtra(Intent.EXTRA_TEXT, report());
        startActivity(Intent.createChooser(i, "Export sweep report"));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (tone != null) tone.release();
    }
}
