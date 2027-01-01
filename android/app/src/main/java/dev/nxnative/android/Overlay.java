package dev.nxnative.android;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The overlay's top-right text over the game (GameActivity polls it twice a second while the overlay is on; nothing is read while it is off): the frame rate and frame
 * time (nxhost_fps), the throttle dot, the GPU's time a frame (nxhost_fps), the CPU clock caps, the battery and the memory (MemText: the game process's VmRSS and
 * the phone's RAM in use, read every 2 s on a thread of its own). The text is drawn into a bitmap when it changes and handed to the host, whose present draws it into
 * the game's own images (Block, nxhost_overlay_set): Android views over the SurfaceView made the app's window draw a new buffer on the GPU at every change and the
 * compositor take a second changing layer, which cost a GPU-bound game frames (issue #34). The views show it only where the present does not. Each item has its own
 * switch (Prefs.overlayItem), all on by default, under the master switch (Prefs.overlay). The build tag top left is one of them too (GameActivity), on by default
 * like the rest, so screenshots and recordings name their build; the log's first line names it either way.
 *
 * <p>The throttle dot, worst of three readings:
 * <ul>
 * <li>red: thermal status MODERATE or worse (PowerManager.getCurrentThermalStatus() >= 2), or thermal headroom >= 1.0 (getThermalHeadroom(10): 1.0 is SEVERE, where the system
 *     throttles hard), or the main CPU cluster capped below 65 % of its top clock;</li>
 * <li>yellow: thermal status LIGHT (1), or headroom >= 0.85 (the PNM-N49 sits at 0.69-0.75 with full clocks), or the main cluster capped below 85 %;</li>
 * <li>green otherwise; grey when nothing could be read.</li>
 * </ul>
 * The main cluster is the cpufreq policy with the most cores (the one the game's threads run on), its cap scaling_max_freq / cpuinfo_max_freq. On the Honor PNM-N49
 * (cpu0-5 up to 3.63 GHz, cpu6-7 up to 4.61 GHz) the game runs 30 fps with the main cluster at 2.5 GHz or more and drops to 20 fps at the 2.0-2.23 GHz caps (55-61 %)
 * the phone sets once warm, while the thermal status still reads 1: that reads red. The 2.50 GHz cap (69 %) the phone keeps even when cool reads yellow.
 */
final class Overlay {
    /** The items: the Prefs key and the switch's label */
    static final String[][] ITEMS = {
            {"fps", "Frame rate and frame time"},
            {"throttle", "Throttle dot (green / yellow / red)"},
            {"gpu", "GPU time a frame"},
            {"cpu", "CPU clock caps"},
            {"battery", "Battery temperature and level"},
            {"soc", "SoC temperature (hottest CPU / GPU zone)"},   // PEANUTS: SoC temperature (dev.peanuts.overlay.SocTemp)
            {"graph", "Frame time graph and 1% low"},   // PEANUTS: frame time table (dev.peanuts.overlay.Hud)
            {"driver", "GPU driver"},   // PEANUTS: frame time table (Hud)
            {"tag", "Build tag"},
            {"memory", "Memory: the game's and the phone's"},
    };

    /** The master switch and, below it, one switch per item (main screen dialog, in-game settings) */
    static void rows(Context c, LinearLayout box, String masterNote) {
        CheckBox master = new CheckBox(c);
        master.setText("Show the overlay over the game" + (masterNote != null ? masterNote : ""));
        master.setChecked(Prefs.overlay(c));
        box.addView(master);
        List<CheckBox> items = new ArrayList<>();
        int indent = Math.round(24 * c.getResources().getDisplayMetrics().density);
        for (String[] it : ITEMS) {
            CheckBox b = new CheckBox(c);
            b.setText(it[1]);
            b.setChecked(Prefs.overlayItem(c, it[0]));
            b.setEnabled(master.isChecked());
            b.setOnCheckedChangeListener((v, on) -> Prefs.overlayItem(c, it[0], on));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = indent;
            box.addView(b, lp);
            items.add(b);
        }
        master.setOnCheckedChangeListener((v, on) -> { Prefs.overlay(c, on); for (CheckBox b : items) b.setEnabled(on); });
    }

    // ---- Readings ----
    private static final class Cluster { String dir; int cores; long maxKHz, capKHz; }
    private final Context ctx;
    private final PowerManager power;
    private List<Cluster> clusters;   // read once: /sys/devices/system/cpu/cpufreq/policy*, main cluster first
    private int ticks, thermal = -1, level = -1, noted = -2, batLevel = -1;
    private float headroom = Float.NaN, batTemp = Float.NaN;
    private boolean charging;
    private long notedAt, tempLoggedAt;   // tempLoggedAt: last [fc-temp] log line (v27, once a minute while the game runs)
    private long heatSampleAt, batteryAt, headroomAt;
    // The host lives through Activity recreation. Keep cap ownership with that host.
    private static final FcPerformance performance = new FcPerformance();
    private final long[] work = new long[11];
    private final FcLoad load = new FcLoad();
    private int hints;
    private final FcWorkers placement = new FcWorkers();
    private boolean menu, active, forceSample;
    private int workers, lastSaved;
    private float cpuLimit = Float.NaN;

    String fcLabel() {
        if (!active || performance.limit() <= 0) return "";
        return (performance.scene.automatic() ? "AUTO " : menu ? "MENU " : "PLAY ") + performance.limit();
    }

    boolean fcInput() {
        if (!active || !menu || !performance.input()) return false;
        forceSample = true;
        return performance.limit() == 20;
    }

    void fcSwitch(boolean automatic) {
        performance.input();
        if (automatic) performance.scene.auto();
        else performance.scene.toggle();
        forceSample = true;
    }

    void fcSuspend() {
        if (active || workers > 0) Native.fcWork(work, 0, 0);
        load.reset();
        performance.input();
        hints = 0;
        active = false;
        workers = 0;
        placement.reset();
        forceSample = true;
    }

    private float fastestCap() {
        readCpu();
        Cluster fastest = null;
        for (Cluster k : clusters) if (k.capKHz > 0 && (fastest == null || k.maxKHz > fastest.maxKHz)) fastest = k;
        return fastest == null ? Float.NaN : (float) fastest.capKHz / fastest.maxKHz;
    }

    int selectedCap(int live) { return performance.selection(live); }
    private final float[] rate = new float[6];

    // The memory, read every 2 s on a thread of its own (ActivityManager.getMemoryInfo is a call into the system server; the UI thread only formats what it last read)
    private static ExecutorService memThread;
    private final ActivityManager am;
    private final ActivityManager.MemoryInfo memInfo = new ActivityManager.MemoryInfo();
    private final Runnable readMem = this::readMemory;
    private volatile long rss = -1, memTotal, memAvail;
    private volatile boolean memLow;

    Overlay(Context c) { ctx = c; power = c.getSystemService(PowerManager.class); am = c.getSystemService(ActivityManager.class); }

    /** On the memory thread: this process's resident set (the host and the game run in it) and the phone's memory */
    private void readMemory() {
        try { rss = MemText.vmRss(new String(Files.readAllBytes(new File("/proc/self/status").toPath()), StandardCharsets.US_ASCII)); }
        catch (IOException | RuntimeException e) { rss = -1; }
        if (am == null) return;
        am.getMemoryInfo(memInfo);
        memAvail = memInfo.availMem; memLow = memInfo.lowMemory; memTotal = memInfo.totalMem;
    }

    private void askMemory() {
        if (ticks % 4 != 1 && memTotal > 0) return;   // every 2 s
        synchronized (Overlay.class) {
            if (memThread == null) memThread = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "overlay-mem"); t.setDaemon(true); return t; });
        }
        memThread.execute(readMem);
    }

    private static long readLong(File f) {
        try { return Long.parseLong(new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII).trim()); }
        catch (IOException | RuntimeException e) { return -1; }
    }

    private void findClusters() {
        clusters = new ArrayList<>();
        File[] ps = new File("/sys/devices/system/cpu/cpufreq").listFiles((d, n) -> n.startsWith("policy"));
        if (ps == null) return;
        for (File p : ps) {
            Cluster k = new Cluster();
            k.dir = p.getPath();
            k.maxKHz = readLong(new File(p, "cpuinfo_max_freq"));
            try { k.cores = new String(Files.readAllBytes(new File(p, "related_cpus").toPath()), StandardCharsets.US_ASCII).trim().split("\\s+").length; }
            catch (IOException | RuntimeException e) { k.cores = 1; }
            if (k.maxKHz > 0) clusters.add(k);
        }
        clusters.sort((a, b) -> a.cores != b.cores ? b.cores - a.cores : Long.compare(a.maxKHz, b.maxKHz));
    }

    private void readCpu() {
        if (clusters == null) findClusters();
        for (Cluster k : clusters) k.capKHz = readLong(new File(k.dir, "scaling_max_freq"));
    }

    private void readThermal() {
        thermal = power != null ? power.getCurrentThermalStatus() : -1;
        long now = SystemClock.elapsedRealtime();
        if (power != null && (headroomAt == 0 || now - headroomAt >= 10000)) {
            headroomAt = now;
            headroom = power.getThermalHeadroom(10);
        }
    }

    private void readBattery() {
        long now = SystemClock.elapsedRealtime();
        if (batteryAt != 0 && now - batteryAt < 2000) return;
        batteryAt = now;
        Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));   // the sticky broadcast: no receiver is registered
        if (b == null) { batTemp = Float.NaN; batLevel = -1; return; }
        int l = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), s = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100), t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        batLevel = l >= 0 && s > 0 ? l * 100 / s : -1;
        batTemp = t != Integer.MIN_VALUE ? t / 10f : Float.NaN;
        // plugged in counts: the PNM-N49 reports "discharging" on a 5 V charger that only holds the level
        charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL || b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    private float mainCap() {
        if (clusters == null || clusters.isEmpty()) return Float.NaN;
        Cluster k = clusters.get(0);
        return k.capKHz > 0 ? (float) k.capKHz / k.maxKHz : Float.NaN;
    }

    /** 0 green, 1 yellow, 2 red, -1 nothing read (class comment) */
    private int level() {
        float cap = mainCap();
        if (thermal < 0 && Float.isNaN(headroom) && Float.isNaN(cap)) return -1;
        int lv = 0;
        if (thermal >= PowerManager.THERMAL_STATUS_MODERATE || headroom >= 1.0f || cap < 0.65f) lv = 2;
        else if (thermal >= PowerManager.THERMAL_STATUS_LIGHT || headroom >= 0.85f || cap < 0.85f) lv = 1;
        return lv;
    }

    private static void line(SpannableStringBuilder s, String t) { s.append(s.length() > 0 ? "\n" : "").append(t); }

    /** "CPU 2.7/3.6" and a line per further cluster ("3.1/4.6 GHz"): cap / top clock in GHz, main cluster first */
    private void caps(SpannableStringBuilder s) {
        int n = 0;
        for (Cluster k : clusters) {
            if (k.capKHz <= 0) continue;
            line(s, (n++ == 0 ? "CPU " : "") + String.format(Locale.ROOT, "%.1f/%.1f", k.capKHz / 1e6, k.maxKHz / 1e6));
        }
        if (n == 0) line(s, "CPU cap ?");
        else s.append(" GHz");
    }

    private static final int[] DOT = {0xFF4CAF50, 0xFFFFC107, 0xFFF44336};

    /** Render counts at 2 Hz. Read sensors at 0.2 Hz and on a change of scene. */
    void tempLog(String titleId, String status, boolean foreground) {
        long now = SystemClock.elapsedRealtime();
        boolean log = tempLoggedAt == 0 || now - tempLoggedAt >= 60000;
        boolean fc = TouchControls.isFcMobileGame(titleId) && !Prefs.limited(titleId) && !Prefs.ownRate(ctx, titleId);
        boolean sustained = fc && Prefs.fcSustained(ctx, titleId);
        int saved = fc ? Prefs.fpsCap(ctx, titleId) : 0;
        boolean enabled = sustained && (saved == 60 || saved == 45 || saved == 40);
        boolean fresh = enabled && Native.fps(rate);
        if (enabled) {
            int previousMask = placement.mask();
            int count = Native.fcWork(work, hints, previousMask);
            performance.scene.observe(now, work);
            boolean detected = performance.scene.menu();
            if (!active || detected != menu) forceSample = true;
            active = true;
            menu = detected;
            int bindings = performance.scene.bindingsPerFrame();
            if (performance.menuSample(now, foreground && fresh && count >= 0 && menu
                    && bindings >= 0 && bindings <= 30 && Prefs.fcIdle(ctx, titleId)))
                forceSample = true;
            boolean assist = foreground && !menu && !forceSample && !Prefs.pinThreads(ctx, titleId)
                    && thermal < 2 && batTemp < 43 && cpuLimit > 0 && cpuLimit < .55f;
            placement.sample(now, performance.limit(), assist,
                    fresh ? rate[0] : Float.NaN, fresh ? rate[5] : -1, work, count);
            int mask = placement.mask();
            int next = load.sample(now, work[0], performance.limit(), menu,
                    foreground && fresh && mask == 0 && count >= 0 && saved == lastSaved,
                    rate[0], rate[5], placement.recordMs, Prefs.fcAdaptive(ctx, titleId)
                            && GameUpscaler.mode(ctx, titleId) == 4,
                    placement.queuedMs, placement.encoderWaitMs, placement.drawsPerFrame);
            if (next != hints || mask != previousMask) count = Native.fcWork(work, next, mask);
            if (next != hints) {
                hints = next;
                Native.note("[fc-load] hints=" + hints + " cap=" + performance.limit());
            }
            if (workers != count || mask != previousMask) {
                workers = count;
                Native.note(String.format(Locale.ROOT, "[fc-workers] placed=%d reason=%s cpuLimit=%.2f fps=%.1f record_ms=%.1f cpu_ms=%.1f gpu_ms=%.1f draws=%d enc_wait_ms=%.1f mask=%d runqueue_ms=%.1f long_waits=%d",
                        workers, placement.reason, cpuLimit, fresh ? rate[0] : Float.NaN,
                        placement.recordMs, placement.cpuMs, fresh ? rate[5] : -1,
                        placement.drawsPerFrame, placement.encoderWaitMs, mask, placement.queuedMs, placement.longWaits));
            }
        } else if (active) {
            fcSuspend();
            menu = false;
        }
        if (fc && saved != lastSaved) { lastSaved = saved; forceSample = true; }
        boolean sample = fc && (forceSample || heatSampleAt == 0 || now - heatSampleAt >= 5000);
        if (!sample && !log) return;
        readBattery();
        readThermal();
        if (!enabled) fresh = Native.fps(rate);
        if (sample) {
            heatSampleAt = now;
            if (enabled) cpuLimit = fastestCap();
            int target = performance.sample(now, sustained, saved, status, batTemp, thermal, headroom,
                    fresh ? rate[0] : Float.NaN, cpuLimit, fresh ? rate[5] : Float.NaN, menu);
            if (target > 0) Native.fpsCapSet(target);
            if (target > 0 || forceSample || log) {
                Native.note(String.format(Locale.ROOT, "[fc-mode] mode=%s scene=%s saved=%d before=%s target=%d heat=%d battery=%.1fC thermal=%d headroom=%.2f fps=%.1f cpuLimit=%.2f bindings=%d",
                        enabled ? (performance.scene.automatic() ? "auto" : "manual") : "off", menu ? "menu" : "play",
                        saved, status, performance.limit(), performance.heatLimit(), batTemp, thermal, headroom, fresh ? rate[0] : Float.NaN, cpuLimit, performance.scene.bindingsPerFrame()));
            }
            forceSample = false;
        }
        if (!log) return;
        tempLoggedAt = now;
        int soc = dev.peanuts.overlay.SocTemp.celsius();
        Native.note(String.format(Locale.ROOT, "[fc-temp] battery=%sC soc=%sC fps=%s thermal=%d headroom=%s charging=%s gpu_ms=%s",
                Float.isNaN(batTemp) ? "?" : String.format(Locale.ROOT, "%.1f", batTemp),
                soc == dev.peanuts.overlay.SocTemp.NONE ? "?" : String.valueOf(soc),
                fresh ? String.format(Locale.ROOT, "%.0f", rate[0]) : "?",
                thermal,
                Float.isNaN(headroom) ? "?" : String.format(Locale.ROOT, "%.2f", headroom),
                charging ? "yes" : "no",
                fresh && rate[5] >= 0 ? String.format(Locale.ROOT, "%.1f", rate[5]) : "?"));
    }

    /** The text for the top-right view, or null when no item there is on */
    CharSequence tick() {
        ticks++;
        boolean fps = Prefs.overlayItem(ctx, "fps"), dot = Prefs.overlayItem(ctx, "throttle"), gpu = Prefs.overlayItem(ctx, "gpu"),
                cpu = Prefs.overlayItem(ctx, "cpu"), bat = Prefs.overlayItem(ctx, "battery"), mem = Prefs.overlayItem(ctx, "memory");
        boolean soc = Prefs.overlayItem(ctx, "soc");   // PEANUTS: SoC temperature (SocTemp)
        if (!fps && !dot && !gpu && !cpu && !bat && !mem && !soc && !dev.peanuts.overlay.Hud.extra(ctx)) return null;   // PEANUTS: && !soc (SocTemp), graph / driver items (Hud)
        if (mem) askMemory();
        if (dot || cpu) readCpu();
        if (dot) { readThermal(); level = level(); note(); }
        if (bat) readBattery();
        boolean fresh = (fps || gpu) && Native.fps(rate);

        // One short item a line, so that the block fits in the black bar right of the game's 16:9 picture on a wide phone and stays off the game's own HUD
        SpannableStringBuilder s = new SpannableStringBuilder();
        if (dot) {
            s.append("●");
            s.setSpan(new ForegroundColorSpan(level >= 0 ? DOT[level] : Color.GRAY), s.length() - 1, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            s.setSpan(new RelativeSizeSpan(1.3f), s.length() - 1, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (fps) s.append(" ");
        }
        if (fps) {
            if (!fresh) s.append("-- fps");
            else if (rate[3] == 1 || rate[3] == 2) s.append(String.format(Locale.ROOT, "%.0f→%.0f fps", rate[0], rate[1]));
            else s.append(String.format(Locale.ROOT, "%.0f fps", rate[0]));
        }
        if (fps && fresh) line(s, String.format(Locale.ROOT, "%.1f ms", rate[2]));
        if (fps && (rate[3] == 1 || rate[3] == 2)) line(s, "LSFG");
        if (fps && rate[3] < 0) line(s, "no LSFG");
        if (gpu && fresh && rate[5] >= 0) line(s, String.format(Locale.ROOT, "GPU %.1f ms", rate[5]));
        if (cpu) caps(s);
        if (soc) dev.peanuts.overlay.SocTemp.append(s);   // PEANUTS: SoC temperature line (SocTemp)
        if (bat && batLevel >= 0)
            line(s, (Float.isNaN(batTemp) ? "" : String.format(Locale.ROOT, "%.0f°C ", batTemp)) + batLevel + (charging ? "% ⚡\uFE0E" : "%"));
        if (mem && memTotal > 0) {   // two short lines, as the others: the game process's resident set, then the phone's RAM in use / total, "low" in red when Android says so
            line(s, MemText.app(rss));
            line(s, MemText.system(memTotal, memAvail));
            if (memLow) {
                s.append(" low");
                s.setSpan(new ForegroundColorSpan(DOT[2]), s.length() - 3, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return dev.peanuts.overlay.Hud.table(ctx, s, rate, fresh, level, mainCap(), batTemp, batLevel, charging, rss, memTotal, memAvail, memLow);   // every line at the overlay's one size (GameActivity.OVERLAY_SP): at 8 sp a smaller second size would no longer read   // PEANUTS: the table style (Hud)
    }

    /** The text with its colours (the dot's, "low"), so that a change of colour alone counts as a change of the text */
    static String key(CharSequence t) {
        if (!(t instanceof Spanned)) return t.toString();
        StringBuilder k = new StringBuilder(t);
        Spanned sp = (Spanned) t;
        for (ForegroundColorSpan c : sp.getSpans(0, t.length(), ForegroundColorSpan.class)) k.append('\u0000').append(sp.getSpanStart(c)).append(':').append(c.getForegroundColor());
        return k.toString();
    }

    /**
     * One block of the overlay (slot 0 the build tag top left, 1 the items top right) for the host's present, which draws it into each game image in its corner
     * (nxhost_overlay_set): drawn with a TextView styled as the on-screen one but never attached, into a bitmap kept for the next time, and handed over only when the text
     * changed. Nothing is drawn while the present does not take it (Native.overlayState() -1: DM_VK_OVERLAY=0, a failure, a host without it); the views show it then.
     */
    static final class Block {
        private final int slot;
        private final TextView view;
        private Bitmap bm;
        private Canvas canvas;
        private ByteBuffer px;
        private String key;
        private boolean sent;
        private int inL, inT, inR;   // transparent margin round the text (OverlayInset): the host draws the bitmap flush in its corner, so this keeps the text clear of a rounded one

        /** The margin (px) from the window's rounded corners and cutout (GameActivity.insetOverlay); the block is drawn again at the next host() when it changed */
        void inset(int left, int top, int right) {
            if (left == inL && top == inT && right == inR) return;
            inL = left; inT = top; inR = right;
            sent = false;
        }

        Block(int slot, TextView view) {
            this.slot = slot; this.view = view;
            // A view that is never attached has no layout params, and TextView.setText reads them (checkForRelayout): without these the first block crashed the game
            // process with a NullPointerException two seconds into play
            if (view.getLayoutParams() == null) view.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        /** Hands text (null: nothing in this corner) to the present. True = the present draws the overlay, so the on-screen views hide */
        boolean host(CharSequence text) {
            int st = Native.overlayState();
            if (st < 0) { sent = false; return false; }
            String k = text == null ? null : key(text);
            if (!sent || !Objects.equals(k, key)) {
                key = k;
                sent = text == null ? Native.overlaySet(slot, null, 0, 0, 0) : draw(text);
                st = Native.overlayState();
            }
            return sent && st == 1;
        }

        private boolean draw(CharSequence text) {
            view.setText(text);
            int any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            view.measure(any, any);
            int w = view.getMeasuredWidth(), h = view.getMeasuredHeight();
            if (w <= 0 || h <= 0) return Native.overlaySet(slot, null, 0, 0, 0);
            view.layout(0, 0, w, h);
            // PEANUTS begin: the stats block's margins and background from its place and style (dev.peanuts.overlay.Hud.margins): the pill floats off the edges, a centred block is centred
            int[] pm = slot == 1 ? dev.peanuts.overlay.Hud.margins(view, h, this.inL, this.inT, this.inR) : null;   // PEANUTS: Hud.margins
            int inL = pm != null ? pm[0] : this.inL, inT = pm != null ? pm[1] : this.inT, inR = pm != null ? pm[2] : this.inR;
            // PEANUTS end
            int bw = w + inL + inR, bh = h + inT;   // the margin is empty pixels at the block's top and its side(s)
            if (bm == null || bm.getWidth() < bw || bm.getHeight() < bh) {   // a little larger than asked, so a block a few pixels wider does not need a new one
                bm = Bitmap.createBitmap(Math.max(bw + 32, bm != null ? bm.getWidth() : 0), Math.max(bh + 16, bm != null ? bm.getHeight() : 0), Bitmap.Config.ARGB_8888);
                canvas = new Canvas(bm);
                px = ByteBuffer.allocateDirect(bm.getByteCount());
            }
            bm.eraseColor(Color.TRANSPARENT);
            canvas.save();
            canvas.translate(inL, inT);
            int save = canvas.saveLayerAlpha(0, 0, w, h, Math.round(view.getAlpha() * 255));   // the view's own alpha, which its parent applies on screen
            view.draw(canvas);
            canvas.restoreToCount(save);
            canvas.restore();
            px.rewind();
            bm.copyPixelsToBuffer(px);   // premultiplied RGBA bytes, as the present blends them
            return Native.overlaySet(slot, px, bw, bh, bm.getRowBytes());
        }
    }

    /** The log gets the dot's colour and why when it changes (at most every 10 s), so a slow stretch in a log can be matched with throttling */
    private void note() {
        long now = SystemClock.elapsedRealtime();
        if (level == noted || now - notedAt < 10000) return;
        noted = level; notedAt = now;
        StringBuilder c = new StringBuilder();
        if (clusters != null) for (Cluster k : clusters) c.append(' ').append(k.capKHz / 1000).append('/').append(k.maxKHz / 1000);
        Native.note(String.format(Locale.ROOT, "[overlay] throttle %s: thermal status %d, headroom %.2f, CPU caps (MHz)%s",
                level < 0 ? "unknown" : new String[] {"green", "yellow", "red"}[level], thermal, headroom, c.length() > 0 ? c : " unreadable"));
    }
}
