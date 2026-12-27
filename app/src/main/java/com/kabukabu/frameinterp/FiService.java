package com.kabukabu.frameinterp;

import android.content.Context;
import android.os.RemoteException;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Runs in Shizuku shell process. Watches for configured games and keeps
 *  vivo GameCube frame interpolation settings written while they run. */
public class FiService extends IFiService.Stub {

    static final class Game {
        final String pkg; final int src, dst, hz, sr, hot, autoDelay;
        boolean hzAvoid;
        final int delay, battSrc, battDst, chargeSrc, chargeDst, autoSrc, autoDst;
        Game(String p, int s, int d, int h, int sr, int hot, int autoDelay,
             int delay, int battSrc, int battDst, int chargeSrc, int chargeDst,
             int autoSrc, int autoDst) {
            pkg = p; src = s; dst = d; hz = h; this.sr = sr; this.hot = hot;
            this.autoDelay = autoDelay; this.delay = delay;
            this.battSrc = battSrc; this.battDst = battDst;
            this.chargeSrc = chargeSrc; this.chargeDst = chargeDst;
            this.autoSrc = autoSrc; this.autoDst = autoDst;
        }
        String key() { return pkg + "|" + src + "|" + dst + "|" + hz + "|" + sr + "|" + hot + "|" + autoDelay
                + "|" + delay + "|" + battSrc + "|" + battDst + "|" + chargeSrc + "|" + chargeDst; }
        boolean auto() { return src < 0; }
    }

    // Original values are saved here before the first write, so they can be
    // restored even if the app or Shizuku is killed mid-game.
    private static final String SNAPSHOT = "/data/local/tmp/originos-memc-snapshot.json";
    private static final String[][] SNAP_KEYS = {
        {"system", "gamecube_frame_interpolation"},
        {"global", "gpu_memc_frame_rate"},
        {"system", "vivo_sr_status"},
        {"global", "vsr_value_from_gamecube"},
    };

    private volatile List<Game> games = new ArrayList<>();
    private volatile boolean stop;
    private Thread loop;
    private volatile String pkg = "";
    private volatile Game cur;
    private volatile int pid, src, dst, hz, temp;
    private volatile boolean paused;
    private volatile boolean hzLock = false;
    private volatile boolean srOn = false;
    // Experimental ray-tracing force (XPQ / light_track keys).
    private volatile boolean rtForce = false;
    private volatile boolean rtApplied = false;
    private volatile int hotLimit = 450;
    private volatile String hotSource = "battery"; // battery|cpu|gpu|max
    private volatile int manualHz = 0;
    private volatile boolean measure = false;
    private volatile String fgHint = "";
    // Foreground detection mode: "shizuku" (dumpsys polling, default
    // and recommended: enabling accessibility breaks some apps such
    // as PayPay), "accessibility" (instant hint from the app), or
    // "auto" (hint when available, dumpsys otherwise).
    private volatile String detectMode = "shizuku";
    private volatile String fgSource = ""; // last source used
    private volatile String lastFgPkg = ""; // last non-self foreground seen
    private volatile long fgHintAt = 0;
    private volatile int lastFps = -1, lastFpsOut = -1, cpuTemp = -1, gpuTemp = -1;
    // Raw SurfaceFlinger global present rate and weighted refresh-config
    // rate from the same timestats dump. Diagnostics / relative checks
    // only: MEMC inserts frames after SurfaceFlinger, so neither counts
    // interpolated frames (see estimateOutFps).
    private volatile int lastFpsGlobal = -1, lastRefreshHz = -1;
    private volatile long autoSince = 0;
    private volatile boolean timestatsOn = false;
    private boolean configured = false;
    private final Object lock = new Object();
    private volatile String configError = "";
    private volatile int conflictCount = 0;
    private volatile int skipPid = 0;
    private volatile int battStop = 0;
    private volatile boolean chargingOnly = false;
    private volatile int battLevel = -1;
    private volatile boolean charging = false;
    private volatile String pauseReason = "";
    private volatile boolean compatChecked = false, hasFiKey = false, hasRms = false;
    private volatile String brand = "";
    private Context ctx;
    // play-session stats
    private volatile long sessionStart = 0, fiMillis = 0, fiSince = 0;
    private volatile long fpsSum = 0; private volatile int fpsSamples = 0;
    private volatile int maxTemp = 0, hotStops = 0;
    private volatile String lastSession = "";
    private volatile boolean throttled = false;
    private volatile int preThrottleSrc = 0, preThrottleDst = 0;
    private volatile boolean settingsExecOnly = false;
    private volatile boolean gradualThrottle = false;
    private volatile boolean screenOff = false;
    // One-session overrides from the notification: -1 = follow settings.
    private volatile int srOnce = -1, hzOnce = -1;
    private volatile long autoDelayUntil = 0;
    private volatile String lastFgHintSeen = null;
    private long lastFgCheckAt = 0;
    private volatile long lastThrottleAt = 0;
    private volatile boolean sessionFps = false;
    private volatile long battDumpAt = 0;
    private volatile int dstCap = 0;
    private volatile int hotGuard = 0;
    // key_frame_interpolation_ecosystem rewrite: on some devices (S50 Pro
    // Mini) GameCube resets gamecube_frame_interpolation to 0:-1:0:0:0
    // unless the game's ecosystem switchState is 3.
    private volatile boolean ecoRewrite = true;
    // Panel refresh-rate auto-detection (vivo HiHz style): cap mode output
    // and Hz votes at the panel's real maximum. Default on.
    private volatile boolean hzAutoDetect = true;
    private volatile int panelHz = 0;
    // Picasso stack presence (libpicasso / jlogic service). The gamecube
    // config alone is not enough: dump analysis 2026-12-20 showed devices
    // with a small FrameInterConfigList but no libpicasso do not interpolate.
    // Without the stack fi values are written but nothing consumes them.
    private volatile boolean picassoCheck = true;
    private volatile boolean picassoChecked = false, picassoOk = false;
    private volatile int ecoState = -999; // switchState of current pkg, -999 = unknown
    private volatile String ecoCheckedFor = "";
    private volatile String ecoNs = "";
    private final Map<String, Map<String, Integer>> ecoOriginals = new HashMap<>();
    private final Set<String> ecoKeyAbsent = new HashSet<>();
    private final Set<String> ecoAppliedNs = new HashSet<>();
    private boolean ecoLoaded = false;
    private volatile boolean autoBackground = false;
    private volatile String autoMemResult = "";
    private volatile long pendingUntil = 0;
    private volatile boolean battLowered = false, chargeModeOn = false;
    private volatile int baseSrc = 0, baseDst = 0;
    // temperature/FPS series for the play record, one point per 30s
    private final java.util.List<long[]> series = new ArrayList<>();
    private volatile long lastSeriesAt = 0;
    private final java.util.List<Integer> autoSamples = new ArrayList<>();
    // v1.17.0 diagnostics: overwrite history, official list, ineffectiveness, Hz auto-avoid
    private final java.util.ArrayDeque<String> overwriteHistory = new java.util.ArrayDeque<>();
    private volatile String lastOverwriteKey = "";
    private volatile long lastOverwriteAt = 0;
    private volatile boolean observerOn = false;
    private android.os.HandlerThread observerThread;
    private final Set<String> officialPkgs = new HashSet<>();
    private volatile boolean officialLoaded = false;
    private volatile String officialRaw = "";
    private volatile int ineffectiveSamples = 0;
    private volatile boolean maybeIneffective = false;
    private volatile String hzAvoidedPkg = "";
    private volatile long hzAvoidedAt = 0;
    // Hz auto-avoid phases: 0 idle, 1 probing baseline (interpolation on,
    // Hz lock NOT yet voted), 2 checking after locking, 3 done this session.
    // The baseline must be measured with interpolation running but no Hz
    // lock; taking lastFpsOut at fiOn() time gave -1 (overlay off), the
    // pre-interpolation output, or a stale value from the previous game.
    private volatile int hzPhase = 0;
    private volatile int hzBaselineOut = -1;
    private volatile long hzProbeUntil = 0, hzProbeCollectFrom = 0;
    private volatile int hzBaseSum = 0, hzBaseCount = 0;
    private volatile long hzCheckUntil = 0;
    private volatile int hzDropSamples = 0;
    private volatile boolean ecoRestoring = false;
    private volatile int prevFpsOut = -1;

    public FiService() {}
    public FiService(Context ctx) { this.ctx = ctx; }

    @Override public void configure(String json) throws RemoteException {
      synchronized (lock) {
        try {
            if (!compatChecked) checkCompat();
            if (!configured) { configured = true; restoreSnapshot(); Rms.forceRelease(); }
            JSONObject o = new JSONObject(json);
            List<Game> g = new ArrayList<>();
            JSONArray a = o.getJSONArray("games");
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.getJSONObject(i);
                int dst = e.getInt("dst");
                if (dst == 185) dst = 180; // 185 mode is 180 internally
                int hzv = e.optInt("hz", 0);
                if (hzv == 185) hzv = 180;
                g.add(new Game(e.getString("pkg"), e.getInt("src"), dst, hzv,
                        e.optInt("sr", -1), e.optInt("hot", 0), e.optInt("autoDelay", 0),
                        e.optInt("delay", 0), e.optInt("battSrc", 0), e.optInt("battDst", 0),
                        e.optInt("chargeSrc", 0), e.optInt("chargeDst", 0),
                        e.optInt("autoSrc", 0), e.optInt("autoDst", 0)));
                g.get(g.size()-1).hzAvoid = e.optBoolean("hzAvoid", false);
            }
            boolean newHzLock = o.optBoolean("hzLock", false);
            boolean newSr = o.optBoolean("sr", false);
            boolean newEco = o.optBoolean("ecoRewrite", true);
            boolean newRt = o.optBoolean("rtForce", false);
            String oldKey = cur == null ? null : cur.key();
            int oldCap = effCap();
            boolean globalsChanged = newHzLock != hzLock || newSr != srOn || newEco != ecoRewrite || newRt != rtForce;
            ecoRewrite = newEco;
            hzAutoDetect = o.optBoolean("hzAutoDetect", true);
            panelHz = o.optInt("panelHz", 0);
            picassoCheck = o.optBoolean("picassoCheck", true);
            if (picassoCheck && !picassoChecked) checkPicasso();
            if (!officialLoaded) loadOfficialList();
            startObservers();
            games = g;
            hzLock = newHzLock;
            srOn = newSr;
            rtForce = newRt;
            detectMode = o.optString("detectMode", "shizuku");
            hotLimit = o.optInt("hot", 450);
            hotSource = o.optString("hotSource", "battery");
            manualHz = o.optInt("manualHz", 0);
            battStop = o.optInt("battStop", 0);
            chargingOnly = o.optBoolean("chargingOnly", false);
            sessionFps = o.optBoolean("sessionFps", false);
            gradualThrottle = o.optBoolean("gradualThrottle", false);
            dstCap = o.optInt("dstCap", 0);
            hotGuard = o.optInt("hotGuard", 0);
            // A changed output cap (profile / panel Hz) must re-apply to a
            // running fixed mode too, not just to auto mode.
            if (effCap() != oldCap) globalsChanged = true;
            // Turn off what is running when its entry was removed or changed;
            // otherwise the old values would stay written.
            if (pid != 0) {
                boolean same = false;
                for (Game x : g) if (x.key().equals(oldKey)) { same = true; break; }
                if (!same || globalsChanged) { fiOff(); pid = 0; cur = null; pkg = ""; paused = false;
                    pauseReason = ""; autoSince = 0; autoBackground = false; pendingUntil = 0;
                    battLowered = false; chargeModeOn = false; srOnce = -1; hzOnce = -1;
                    throttled = false; preThrottleSrc = 0; preThrottleDst = 0; }
            }
            // Hz auto-avoid cleared from the UI while this game is running:
            // forget the session override so the lock (and its probe) can
            // run again instead of staying off until the next game.
            if (cur != null && cur.hzAvoid && pid != 0) {
                for (Game x : g) if (x.pkg.equals(cur.pkg) && !x.hzAvoid) {
                    cur.hzAvoid = false; hzOnce = -1; hzPhase = 0;
                    hzAvoidedPkg = ""; hzAvoidedAt = 0;
                    if (!paused && !screenOff && src > 0) fiOn();
                    break;
                }
            }
            if (loop == null) { loop = new Thread(this::run, "fi-loop"); loop.start(); }
            configError = "";
        } catch (Exception e) {
            configError = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
      }
    }

    private int effCap() {
        int cap = dstCap;
        if (hzAutoDetect && panelHz > 0) cap = cap > 0 ? Math.min(cap, panelHz) : panelHz;
        return cap;
    }
    private void voteHz(int fps) {
        if (hzAutoDetect && panelHz > 0 && fps > panelHz) fps = panelHz;
        Rms.vote(fps);
    }
    private void checkPicasso() {
        picassoChecked = true;
        String out = exec("sh", "-c",
            "ls /vendor/lib64 /vendor/lib /system/lib64 2>/dev/null | grep -i picasso; " +
            "service list 2>/dev/null | grep -iE 'picasso|jlogic'");
        String low = out == null ? "" : out.toLowerCase();
        picassoOk = low.contains("picasso") || low.contains("jlogic");
    }

    private void checkCompat() {
        compatChecked = true;
        String v = get("system", "gamecube_frame_interpolation");
        hasFiKey = v != null && !v.isEmpty() && !v.equals("null");
        hasRms = Rms.binder() != null;
        brand = exec("getprop", "ro.product.brand");
    }

    @Override public void pauseOnce() throws RemoteException {
        synchronized (lock) {
            if (pid != 0) { skipPid = pid; endSession(); fiOff(); pid = 0; cur = null; pkg = ""; paused = false; pauseReason = "";
                autoSince = 0; autoBackground = false; pendingUntil = 0;
                battLowered = false; chargeModeOn = false; srOnce = -1; hzOnce = -1; }
        }
    }

    static final int[][] MODES = {{30,60},{45,90},{48,144},{55,165},{60,120},{60,180}};
    // Notification/tile cycling must not land on 60->180 (185 mode) by accident.
    static final int[][] CYCLE_MODES = {{30,60},{45,90},{48,144},{55,165},{60,120}};
    @Override public void cycleMode() throws RemoteException {
        synchronized (lock) {
            if (pid == 0 || src <= 0) return;
            int idx = -1;
            for (int i = 0; i < CYCLE_MODES.length; i++)
                if (CYCLE_MODES[i][0] == src && CYCLE_MODES[i][1] == dst) idx = i;
            int[] m;
            if (idx >= 0) {
                m = CYCLE_MODES[(idx + 1) % CYCLE_MODES.length];
            } else {
                // Currently outside the cycle (e.g. 60->180): go to the same-src
                // cycle entry if there is one, otherwise the first entry.
                m = CYCLE_MODES[0];
                for (int[] c : CYCLE_MODES) if (c[0] == src) { m = c; break; }
            }
            m = capMode(m, effCap());
            throttled = false; preThrottleSrc = 0; preThrottleDst = 0;
            battLowered = false; chargeModeOn = false;
            src = m[0]; dst = m[1]; baseSrc = src; baseDst = dst;
            fiOn();
        }
    }

    /** Notification toggle: SR on/off for this session only. */
    @Override public void toggleSrOnce() throws RemoteException {
        synchronized (lock) {
            srOnce = srFor() ? 0 : 1;
            if (pid != 0 && !paused && !screenOff) {
                if (srOnce == 1) fiOn();
                else {
                    // Restore the snapshot values, not a fixed 0, so this
                    // matches what fiOff() would put back.
                    put("system", "vivo_sr_status", snapshotValue("system/vivo_sr_status"));
                    put("global", "vsr_value_from_gamecube", snapshotValue("global/vsr_value_from_gamecube"));
                }
            }
        }
    }

    /** Notification toggle: Hz lock on/off for this session only. */
    @Override public void toggleHzOnce() throws RemoteException {
        synchronized (lock) {
            boolean locked = hzOnce >= 0 ? hzOnce == 1 : (hzLock || hz > 0);
            hzOnce = locked ? 0 : 1;
            // Manual toggle is the user's explicit choice: never run the
            // auto-avoid probe/check against it.
            hzPhase = 0; hzCheckUntil = 0; hzDropSamples = 0;
            if (pid != 0 && !paused && !screenOff) {
                if (hzOnce == 1) voteHz(hz > 0 ? hz : (dst > 0 ? dst : 120)); else Rms.release();
            }
        }
    }

    /** Re-measure auto mode in the current scene, without the start delay. */
    @Override public void remeasureAuto() throws RemoteException {
        synchronized (lock) {
            if (pid == 0 || cur == null || screenOff) return;
            if (!paused && src > 0) fiOff();
            paused = false; pauseReason = "";
            autoBackground = false; pendingUntil = 0;
            src = 0; dst = 0;
            autoSince = System.currentTimeMillis();
            autoDelayUntil = 0;
            autoSamples.clear();
            lastFps = -1;
            setTimestats(true); fpsSince = System.nanoTime();
        }
    }

    /** Screen off: release interpolation and the Hz vote immediately. */
    @Override public void setScreenOff(boolean off) throws RemoteException {
        synchronized (lock) {
            if (off == screenOff) return;
            screenOff = off;
            if (off) {
                if (pid != 0 && !paused && src > 0) fiOff();
                if (autoSince != 0) { autoSince = 0; if (!measure) setTimestats(false); }
            } else if (pid != 0 && cur != null && alive(pid) && foregroundMatches()) {
                if (cur.auto() && src == 0) {
                    autoSince = System.currentTimeMillis();
                    autoDelayUntil = 0;
                    autoSamples.clear();
                    setTimestats(true); fpsSince = System.nanoTime();
                } else if (!paused && src > 0 && !batteryBlocked()) {
                    fiOn();
                }
            }
        }
    }

    @Override public String shell(String cmd) throws RemoteException {
        return exec("sh", "-c", cmd);
    }

    @Override public void destroy() throws RemoteException {
        stop = true;
        // Same lock as step(): otherwise a step already running can fiOn()
        // after fiOff()/restoreSnapshot() and leave interpolation written on.
        synchronized (lock) {
            endSession();
            if (loop != null) loop.interrupt();
            if (pid != 0) fiOff();
            restoreSnapshot();
            setTimestats(false);
            Rms.forceRelease();
        }
        System.exit(0);
    }

    @Override public void reset() throws RemoteException {
      synchronized (lock) {
        games = new ArrayList<>();
        manualHz = 0;
        // Skip the game that is in front right now: the app resends the
        // list 1.5s after a reset, and without this interpolation would
        // restart on the same game immediately.
        if (pid != 0) { skipPid = pid; fiOff(); }
        pid = 0; cur = null; pkg = ""; paused = false; pauseReason = "";
        autoSince = 0; pendingUntil = 0; autoBackground = false;
        battLowered = false; chargeModeOn = false;
        offAll();
        restoreSnapshot();
        Rms.forceRelease();
        conflictCount = 0;
        hzAvoidedPkg = ""; hzAvoidedAt = 0; hzPhase = 0; hzCheckUntil = 0;
        hzBaselineOut = -1; hzDropSamples = 0;
        lastFps = -1; lastFpsOut = -1; lastFpsGlobal = -1; lastRefreshHz = -1; prevFpsOut = -1;
        ineffectiveSamples = 0; maybeIneffective = false;
      }
    }

    @Override public void setMeasure(boolean on) throws RemoteException {
        measure = on;
        if (!on && autoSince == 0 && !(sessionFps && pid != 0)) setTimestats(false);
    }

    @Override public void setForeground(String p) throws RemoteException {
        fgHint = p == null ? "" : p;
        fgHintAt = System.currentTimeMillis();
    }

    @Override public String status() throws RemoteException {
        try {
            JSONObject o = new JSONObject();
            o.put("game", pkg); o.put("pid", pid);
            o.put("src", src); o.put("dst", dst);
            o.put("auto", cur != null && cur.auto());
            o.put("autoPending", autoSince != 0);
            o.put("paused", paused); o.put("battery", temp);
            o.put("fps", lastFps); o.put("fpsOut", lastFpsOut);
            o.put("fpsGlobal", lastFpsGlobal); o.put("refreshHz", lastRefreshHz);
            o.put("cpuTemp", cpuTemp); o.put("gpuTemp", gpuTemp);
            o.put("fi", get("system", "gamecube_frame_interpolation"));
            o.put("gpu", get("global", "gpu_memc_frame_rate"));
            o.put("hz", Math.round(Rms.rate()));
            o.put("configError", configError);
            o.put("conflictCount", conflictCount);
            o.put("conflict", conflictCount >= 3);
            o.put("compatMaybe", compatChecked && !hasRms);
            o.put("settingsVia", settingsExecOnly ? "exec" : "provider");
            o.put("hasFiKey", hasFiKey); o.put("hasRms", hasRms); o.put("brand", brand);
            o.put("battLevel", battLevel); o.put("charging", charging);
            o.put("pauseReason", pauseReason);
            o.put("throttled", throttled);
            o.put("screenOff", screenOff);
            o.put("srOnce", srOnce); o.put("hzOnce", hzOnce);
            if (ecoState == -999 && !pkg.isEmpty() && !pkg.equals(ecoCheckedFor)) refreshEcoState();
            o.put("ecoState", ecoState); o.put("ecoNs", ecoNs);
            o.put("panelHz", panelHz); o.put("hzAutoDetect", hzAutoDetect);
            o.put("picassoChecked", picassoChecked); o.put("picassoOk", picassoOk);
            o.put("autoMem", autoMemResult);
            o.put("memcEffective", get("system", "gamecube_memc_effective"));
            o.put("maybeIneffective", maybeIneffective);
            o.put("hzAvoided", hzAvoidedPkg);
            o.put("hzAvoidedAt", hzAvoidedAt);
            o.put("detectMode", detectMode); o.put("fgSource", fgSource);
            o.put("lastFg", lastFgPkg);
            o.put("rtForce", rtForce); o.put("rtApplied", rtApplied);
            o.put("xpqValue", get("global", "xpq_value_from_gamecube"));
            o.put("officialLoaded", officialLoaded);
            o.put("officialCount", officialPkgs.size());
            o.put("official", officialPkgs.contains(pkg));
            o.put("officialPkgs", String.join(",", officialPkgs));
            synchronized (overwriteHistory) { o.put("overwriteHistory", String.join("\n", overwriteHistory)); }
            o.put("pending", pendingUntil > System.currentTimeMillis());
            o.put("session", sessionJson());
            o.put("lastSession", lastSession);
            return o.toString();
        } catch (Exception e) { return "{}"; }
    }

    // settings via shell commands (this process runs as shell uid)
    static String exec(String... cmd) {
        try {
            Process p = Runtime.getRuntime().exec(cmd);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
                String l; while ((l = r.readLine()) != null) sb.append(l).append('\n');
            }
            p.waitFor();
            return sb.toString().trim();
        } catch (Exception e) { return ""; }
    }
    String get(String ns, String key) {
        // The UserService runs as shell uid but ctx carries the app package,
        // so the provider query can be rejected ("package does not belong to
        // 2000"). On the first failure, stick to exec instead of paying an
        // exception + exec on every read.
        if (ctx != null && !settingsExecOnly) {
            try {
                android.database.Cursor c = ctx.getContentResolver().query(
                    android.net.Uri.parse("content://settings/" + ns), new String[]{"value"},
                    "name=?", new String[]{key}, null);
                if (c != null) {
                    String v = c.moveToFirst() ? c.getString(0) : "null";
                    c.close();
                    return v == null ? "null" : v;
                }
                settingsExecOnly = true;
            } catch (Throwable t) {
                settingsExecOnly = true;
            }
        }
        return exec("settings", "get", ns, key);
    }
    // On OriginOS 7 `settings put` silently does nothing; content insert works.
    static void put(String ns, String key, String val) {
        exec("content", "insert", "--uri", "content://settings/" + ns,
                "--bind", "name:s:" + key, "--bind", "value:s:" + val.replace(":", "\\:"));
    }

    static void offAll() {
        put("system", "gamecube_frame_interpolation", "0:-1:0:0:0");
        put("global", "gpu_memc_frame_rate", "x_0_0_0_-1_-1_-1");
    }

    // ---- snapshot / restore ----
    private void saveSnapshot() {
        if (new File(SNAPSHOT).exists()) return;
        try {
            JSONObject o = new JSONObject();
            for (String[] k : SNAP_KEYS) o.put(k[0] + "/" + k[1], get(k[0], k[1]));
            try (FileWriter w = new FileWriter(SNAPSHOT)) { w.write(o.toString()); }
        } catch (Exception ignored) {}
    }
    private void restoreSnapshot() {
        restoreEcosystem();
        restoreRayTracing();
        File f = new File(SNAPSHOT);
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            JSONObject o = new JSONObject(r.readLine());
            for (String[] k : SNAP_KEYS) {
                String v = o.optString(k[0] + "/" + k[1], "null");
                if (v.isEmpty() || v.equals("null")) {
                    if (k[1].equals("gamecube_frame_interpolation") || k[1].equals("gpu_memc_frame_rate")) continue;
                    v = "0";
                }
                put(k[0], k[1], v);
            }
        } catch (Exception ignored) {}
        f.delete();
    }

    private String snapshotValue(String key) {
        File f = new File(SNAPSHOT);
        if (f.exists()) {
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                String v = new JSONObject(r.readLine()).optString(key, "null");
                if (!v.isEmpty() && !v.equals("null")) return v;
            } catch (Exception ignored) {}
        }
        return "0";
    }


    // ---- key_frame_interpolation_ecosystem ----
    // JSON array like [{"pkg":"com.miHoYo.Yuanshen","switchState":3},...].
    // switchState 3 appears to be the per-game allow flag for frame
    // interpolation; -1 makes GameCube reset the FI value. The namespace
    // is not documented, so every namespace holding the key is updated;
    // if none holds it, it is created in system.
    private static final String ECO_KEY = "key_frame_interpolation_ecosystem";
    private static final String[] ECO_NS = {"system", "global", "secure"};
    private static final String ECO_SNAPSHOT = "/data/local/tmp/originos-memc-ecosystem.json";

    private void loadEcoSnapshot() {
        if (ecoLoaded) return;
        ecoLoaded = true;
        File f = new File(ECO_SNAPSHOT);
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            JSONObject o = new JSONObject(r.readLine());
            JSONArray absent = o.optJSONArray("absent");
            if (absent != null) for (int i = 0; i < absent.length(); i++) ecoKeyAbsent.add(absent.getString(i));
            JSONObject orig = o.optJSONObject("originals");
            if (orig != null) for (java.util.Iterator<String> it = orig.keys(); it.hasNext();) {
                String ns = it.next();
                JSONObject m = orig.getJSONObject(ns);
                Map<String, Integer> map = new HashMap<>();
                for (java.util.Iterator<String> jt = m.keys(); jt.hasNext();) {
                    String k = jt.next();
                    map.put(k, m.isNull(k) ? null : m.getInt(k));
                }
                ecoOriginals.put(ns, map);
            }
        } catch (Exception ignored) {}
    }

    private void saveEcoSnapshot() {
        try {
            if (ecoOriginals.isEmpty()) { new File(ECO_SNAPSHOT).delete(); return; }
            JSONObject o = new JSONObject();
            o.put("absent", new JSONArray(ecoKeyAbsent));
            JSONObject orig = new JSONObject();
            for (Map.Entry<String, Map<String, Integer>> e : ecoOriginals.entrySet()) {
                JSONObject m = new JSONObject();
                for (Map.Entry<String, Integer> x : e.getValue().entrySet())
                    m.put(x.getKey(), x.getValue() == null ? JSONObject.NULL : x.getValue());
                orig.put(e.getKey(), m);
            }
            o.put("originals", orig);
            try (FileWriter w = new FileWriter(ECO_SNAPSHOT)) { w.write(o.toString()); }
        } catch (Exception ignored) {}
    }

    /** Set the current game's ecosystem switchState to 3 in every
     *  namespace that holds the key (creating it in system if none do).
     *  Original values are snapshotted for restore. Never throws. */
    private void applyEcosystem() {
        if (!ecoRewrite || pkg.isEmpty() || src <= 0) return;
        try {
            loadEcoSnapshot();
            boolean any = false;
            StringBuilder applied = new StringBuilder();
            for (String ns : ECO_NS) {
                if (!ecoAppliedNs.isEmpty() && !ecoAppliedNs.contains(ns)) continue;
                String raw = get(ns, ECO_KEY);
                if (raw == null || raw.isEmpty() || raw.equals("null")) continue;
                any = true;
                if (updateEcoNs(ns, raw)) {
                    ecoAppliedNs.add(ns);
                    if (applied.length() > 0) applied.append(",");
                    applied.append(ns);
                }
            }
            if (!any) {
                // No namespace holds the key (yet, or the system deleted
                // it): create it in system, where the other GameCube
                // keys live, or back in a namespace we applied to before.
                String ns = ecoAppliedNs.isEmpty() ? "system" : ecoAppliedNs.iterator().next();
                ecoAppliedNs.clear();
                if (updateEcoNs(ns, null)) { ecoAppliedNs.add(ns); applied.append(ns); }
            }
            if (applied.length() > 0) { ecoState = 3; ecoNs = applied.toString(); }
            saveEcoSnapshot();
        } catch (Throwable ignored) {}
    }

    /** Returns true when the namespace now has switchState 3 for pkg
     *  and, when a CN alias exists, for the alias name too. The system
     *  may key the ecosystem check on the CN name (the whitelisted
     *  one), so both entries are set; originals for both are
     *  snapshotted per package name and restored by restoreEcosystem(). */
    private boolean updateEcoNs(String ns, String raw) {
        try {
            JSONArray a = raw == null ? new JSONArray() : new JSONArray(raw);
            Map<String, Integer> orig = ecoOriginals.computeIfAbsent(ns, k -> new HashMap<>());
            String alias = gpuPkg();
            String[] targets = alias.equals(pkg) ? new String[]{pkg} : new String[]{pkg, alias};
            boolean changed = false;
            for (String target : targets) {
                JSONObject entry = null;
                for (int i = 0; i < a.length(); i++) {
                    JSONObject e = a.optJSONObject(i);
                    if (e != null && target.equals(e.optString("pkg"))) { entry = e; break; }
                }
                // Only a revert after we already applied 3 counts as an
                // overwrite. The first rewrite (original just snapshotted,
                // e.g. ZZZ's -1) and the re-apply after our own restore are
                // our own writes and must not pollute the history.
                boolean hadOriginal = orig.containsKey(target);
                if (!hadOriginal) {
                    if (raw == null) ecoKeyAbsent.add(ns);
                    orig.put(target, entry == null ? null : entry.optInt("switchState", -1));
                }
                if (entry != null && entry.optInt("switchState", -1) == 3) continue;
                if (entry != null && pid != 0 && hadOriginal) recordOverwrite("ecosystem", "3", String.valueOf(entry.optInt("switchState", -1)));
                if (entry == null) { entry = new JSONObject().put("pkg", target); a.put(entry); }
                entry.put("switchState", 3);
                changed = true;
            }
            if (changed) put(ns, ECO_KEY, a.toString());
            return true;
        } catch (Throwable t) { return false; }
    }

    /** Put every snapshotted switchState back (removing entries and keys
     *  we created). Called from restoreSnapshot(), so stop/reset/destroy
     *  and every fiOff() restore it. Never throws. */
    private void restoreEcosystem() {
        ecoRestoring = true;
        try {
            loadEcoSnapshot();
            if (ecoOriginals.isEmpty()) return;
            for (Map.Entry<String, Map<String, Integer>> e : ecoOriginals.entrySet()) {
                String ns = e.getKey();
                try {
                    String raw = get(ns, ECO_KEY);
                    JSONArray a = (raw == null || raw.isEmpty() || raw.equals("null"))
                            ? new JSONArray() : new JSONArray(raw);
                    for (Map.Entry<String, Integer> x : e.getValue().entrySet()) {
                        JSONObject entry = null;
                        for (int i = 0; i < a.length(); i++) {
                            JSONObject o = a.optJSONObject(i);
                            if (o != null && x.getKey().equals(o.optString("pkg"))) { entry = o; break; }
                        }
                        if (x.getValue() == null) {
                            if (entry != null) {
                                JSONArray b = new JSONArray();
                                for (int i = 0; i < a.length(); i++)
                                    if (a.optJSONObject(i) != entry) b.put(a.get(i));
                                a = b;
                            }
                        } else {
                            if (entry == null) { entry = new JSONObject().put("pkg", x.getKey()); a.put(entry); }
                            entry.put("switchState", x.getValue());
                        }
                    }
                    if (a.length() == 0 && ecoKeyAbsent.contains(ns)) {
                        exec("content", "delete", "--uri", "content://settings/" + ns,
                                "--where", "name='" + ECO_KEY + "'");
                        exec("settings", "delete", ns, ECO_KEY);
                    } else {
                        put(ns, ECO_KEY, a.toString());
                    }
                } catch (Throwable ignored) {}
            }
            ecoOriginals.clear();
            ecoKeyAbsent.clear();
            ecoAppliedNs.clear();
            ecoState = -999; ecoNs = ""; ecoCheckedFor = "";
            saveEcoSnapshot();
        } catch (Throwable ignored) {}
        finally { ecoRestoring = false; }
    }

    /** Read the current pkg's switchState for diagnostics. */
    private void refreshEcoState() {
        ecoCheckedFor = pkg;
        try {
            for (String ns : ECO_NS) {
                String raw = get(ns, ECO_KEY);
                if (raw == null || raw.isEmpty() || raw.equals("null")) continue;
                JSONArray a = new JSONArray(raw);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject e = a.optJSONObject(i);
                    if (e != null && pkg.equals(e.optString("pkg"))) {
                        ecoState = e.optInt("switchState", -1);
                        ecoNs = ns;
                        return;
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private void recordOverwrite(String key, String expected, String actual) {
        long now = System.currentTimeMillis();
        String sig = key + "|" + actual;
        if (sig.equals(lastOverwriteKey) && now - lastOverwriteAt < 3000) return;
        lastOverwriteKey = sig; lastOverwriteAt = now;
        String time = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date(now));
        String line = time + " " + key + ": " + expected + " -> " + actual + " fg=" + foregroundPkg();
        synchronized (overwriteHistory) {
            overwriteHistory.addLast(line);
            while (overwriteHistory.size() > 20) overwriteHistory.removeFirst();
        }
    }
    private void startObservers() {
        if (observerOn || ctx == null) return;
        try {
            observerThread = new android.os.HandlerThread("fi-observer");
            observerThread.start();
            android.os.Handler h = new android.os.Handler(observerThread.getLooper());
            android.database.ContentObserver obs = new android.database.ContentObserver(h) {
                @Override public void onChange(boolean selfChange, android.net.Uri uri) {
                    try {
                        if (pid == 0 || src <= 0 || paused || screenOff) return;
                        String u = uri == null ? "" : uri.toString();
                        if (u.contains("gamecube_frame_interpolation") && !u.contains("ecosystem")) {
                            String v = get("system", "gamecube_frame_interpolation");
                            if (!fiValue().equals(v)) recordOverwrite("fi", fiValue(), v);
                        } else if (u.contains("gpu_memc_frame_rate")) {
                            String v = get("global", "gpu_memc_frame_rate");
                            if (!gpuValue().equals(v)) recordOverwrite("gpu", gpuValue(), v);
                        } else if (u.contains("ecosystem")) {
                            // Ignore our own restore writes: only record
                            // while we still hold an applied original.
                            if (ecoRestoring) return;
                            boolean applied = false;
                            for (Map<String, Integer> m : ecoOriginals.values())
                                if (m.containsKey(pkg)) { applied = true; break; }
                            if (!applied) return;
                            refreshEcoState();
                            if (ecoState != 3 && ecoState != -999) recordOverwrite("ecosystem", "3", String.valueOf(ecoState));
                        }
                    } catch (Throwable ignored) {}
                }
            };
            ctx.getContentResolver().registerContentObserver(
                android.provider.Settings.System.getUriFor("gamecube_frame_interpolation"), false, obs);
            ctx.getContentResolver().registerContentObserver(
                android.provider.Settings.Global.getUriFor("gpu_memc_frame_rate"), false, obs);
            ctx.getContentResolver().registerContentObserver(
                android.provider.Settings.System.getUriFor(ECO_KEY), false, obs);
            observerOn = true;
        } catch (Throwable ignored) {}
    }
    // ---- experimental ray-tracing force (XPQ / light_track) ----
    // On iQOO Pad Ultra (checked 2026-12-18) the ray-tracing whitelist
    // lives in settings: global gamecube_light_track_list (JSON) plus
    // xpq_*_whitelist_apps (';'-joined), with xpq_value_from_gamecube
    // as the current-value key (same shape as vsr_value_from_gamecube)
    // and secure gamecube_frame_interpolation_for_xpq holding an
    // FI-style value. This adds the current game (and its CN alias) to
    // those lists and writes the current-value keys, mirroring how SR
    // is forced. Whether the display chip then actually enables ray
    // tracing for a non-whitelisted game is unverified on real
    // hardware; the UI labels it experimental. Every original value
    // is snapshotted to a file before the first write and restored by
    // restoreRayTracing() (stop/reset/destroy/fiOff via
    // restoreSnapshot), including deleting keys we created.
    private static final String RT_SNAPSHOT = "/data/local/tmp/originos-memc-rt.json";
    private static final String[][] RT_LIST_KEYS = {
        {"global", "xpq_whitelist_apps"},
        {"global", "xpq_dynamic_whitelist_apps"},
        {"global", "xpq_vulkan_whitelist_apps"},
        {"global", "xpq_vulkan_dynamic_whitelist_apps"},
    };
    private final Map<String, String> rtOriginals = new HashMap<>(); // "ns/key" -> original, null = absent
    private boolean rtLoaded = false;

    private void loadRtSnapshot() {
        if (rtLoaded) return;
        rtLoaded = true;
        File f = new File(RT_SNAPSHOT);
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            JSONObject o = new JSONObject(r.readLine());
            for (java.util.Iterator<String> it = o.keys(); it.hasNext();) {
                String k = it.next();
                rtOriginals.put(k, o.isNull(k) ? null : o.getString(k));
            }
        } catch (Exception ignored) {}
    }

    private void saveRtSnapshot() {
        try {
            if (rtOriginals.isEmpty()) { new File(RT_SNAPSHOT).delete(); return; }
            JSONObject o = new JSONObject();
            for (Map.Entry<String, String> e : rtOriginals.entrySet())
                o.put(e.getKey(), e.getValue() == null ? JSONObject.NULL : e.getValue());
            try (FileWriter w = new FileWriter(RT_SNAPSHOT)) { w.write(o.toString()); }
        } catch (Exception ignored) {}
    }

    /** Snapshot the current value of ns/key the first time we touch it.
     *  Returns the current value ("null" when absent). An originally
     *  empty value ("") is kept distinct from an absent key (null):
     *  restore deletes only absent keys and puts "" back as-is. */
    private String rtSnapshot(String ns, String key) {
        String cur = get(ns, key);
        String id = ns + "/" + key;
        if (!rtOriginals.containsKey(id))
            rtOriginals.put(id, (cur == null || cur.equals("null")) ? null : cur);
        return cur;
    }

    private void applyRayTracing() {
        try {
            loadRtSnapshot();
            // Snapshot every key we may write and persist it BEFORE the
            // first put(), so a crash mid-write still leaves a complete
            // restore file behind.
            rtSnapshot("global", "gamecube_light_track_list");
            for (String[] k : RT_LIST_KEYS) rtSnapshot(k[0], k[1]);
            rtSnapshot("global", "xpq_value_from_gamecube");
            rtSnapshot("secure", "gamecube_frame_interpolation_for_xpq");
            saveRtSnapshot();
            String alias = gpuPkg();
            String[] targets = alias.equals(pkg) ? new String[]{pkg} : new String[]{pkg, alias};
            // 1) light_track JSON list
            String raw = rtSnapshot("global", "gamecube_light_track_list");
            JSONObject root;
            try { root = (raw == null || raw.equals("null") || raw.isEmpty())
                    ? new JSONObject().put("version", 1).put("gameList", new JSONArray())
                    : new JSONObject(raw); }
            catch (Exception e) { root = null; }
            if (root != null) {
                JSONArray list = root.optJSONArray("gameList");
                if (list == null) { list = new JSONArray(); root.put("gameList", list); }
                boolean changed = false;
                for (String target : targets) {
                    boolean present = false;
                    for (int i = 0; i < list.length(); i++) {
                        JSONObject e = list.optJSONObject(i);
                        if (e != null && target.equals(e.optString("pkgName"))) { present = true; break; }
                    }
                    if (!present) {
                        // Field shape copied from official entries on
                        // Pad Ultra; label is unknown so the package
                        // name stands in, index is a large unused-ish
                        // value (official entries use up to 10000).
                        list.put(new JSONObject()
                                .put("pkgName", target).put("label", target)
                                .put("channel", "#").put("conflict", 1)
                                .put("depressFps", 0).put("targetFps", 0)
                                .put("index", 9999)
                                .put("overHeatTemperature", 47.5)
                                .put("coolDownTemperature", 44.0));
                        changed = true;
                    }
                }
                if (changed) put("global", "gamecube_light_track_list", root.toString());
            }
            // 2) xpq whitelist lists (';'-joined package names)
            for (String[] k : RT_LIST_KEYS) {
                String cur = rtSnapshot(k[0], k[1]);
                java.util.List<String> names = new ArrayList<>();
                if (cur != null && !cur.equals("null") && !cur.isEmpty())
                    for (String n : cur.split(";")) if (!n.trim().isEmpty()) names.add(n.trim());
                boolean changed = false;
                for (String target : targets)
                    if (!names.contains(target)) { names.add(target); changed = true; }
                if (changed) put(k[0], k[1], String.join(";", names));
            }
            // 3) current-value keys, mirroring the SR force
            rtSnapshot("global", "xpq_value_from_gamecube");
            put("global", "xpq_value_from_gamecube", "1");
            rtSnapshot("secure", "gamecube_frame_interpolation_for_xpq");
            if (src > 0) put("secure", "gamecube_frame_interpolation_for_xpq", fiValue());
            rtApplied = true;
            saveRtSnapshot();
        } catch (Throwable ignored) {}
    }

    /** Put every snapshotted ray-tracing key back (deleting keys we
     *  created). Called from restoreSnapshot(). Never throws. */
    private void restoreRayTracing() {
        try {
            loadRtSnapshot();
            if (rtOriginals.isEmpty()) { rtApplied = false; return; }
            for (Map.Entry<String, String> e : rtOriginals.entrySet()) {
                String[] parts = e.getKey().split("/", 2);
                if (parts.length != 2) continue;
                try {
                    if (e.getValue() == null) {
                        exec("content", "delete", "--uri", "content://settings/" + parts[0],
                                "--where", "name='" + parts[1] + "'");
                        exec("settings", "delete", parts[0], parts[1]);
                    } else {
                        put(parts[0], parts[1], e.getValue());
                    }
                } catch (Throwable ignored) {}
            }
            rtOriginals.clear();
            rtApplied = false;
            saveRtSnapshot();
        } catch (Throwable ignored) {}
    }

    private void loadOfficialList() {
        officialLoaded = true;
        try {
            String out = exec("sh", "-c", "cat /system/etc/gamecube/FrameInterConfigList.xml 2>/dev/null; cat /vendor/etc/gamecube/FrameInterConfigList.xml 2>/dev/null; ls /system/etc/gamecube/ 2>/dev/null");
            officialRaw = out == null ? "" : out;
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+){2,}").matcher(officialRaw);
            while (m.find()) {
                String v = m.group();
                if (!v.endsWith(".xml") && !v.contains("gamecube")) officialPkgs.add(v);
                if (officialPkgs.size() > 2000) break;
            }
        } catch (Throwable ignored) {}
    }
    private String fiValue() { return "1:3:" + pid + ":" + src + ":" + dst; }
    // GameCube keys on package name; the alias table itself lives in
    // Config.pkgAliases (single source, also used by the UI badges).
    private static final Map<String, String> PKG_ALIASES = Config.INSTANCE.getPkgAliases();
    private String gpuPkg() {
        String alias = PKG_ALIASES.get(pkg);
        return alias != null ? alias : pkg;
    }
    private String gpuValue() { return gpuPkg() + "_0_" + pid + "_1_30_" + src + "_" + dst; }
    private boolean srFor() {
        if (srOnce >= 0) return srOnce == 1;
        return cur != null && cur.sr >= 0 ? cur.sr == 1 : srOn;
    }
    private int hotFor() { return cur != null && cur.hot > 0 ? cur.hot : hotLimit; }

    private String sessionJson() {
        if (sessionStart == 0) return "";
        try {
            JSONObject o = new JSONObject();
            o.put("pkg", pkg);
            o.put("avgFps", fpsSamples > 0 ? fpsSum / fpsSamples : -1);
            o.put("maxTemp", maxTemp / 10.0);
            o.put("hotStops", hotStops);
            long ms = fiMillis + (fiSince > 0 ? System.currentTimeMillis() - fiSince : 0);
            o.put("fiSec", ms / 1000);
            o.put("src", src); o.put("dst", dst);
            JSONArray ser = new JSONArray();
            synchronized (series) {
                for (long[] pt : series) ser.put(new JSONArray().put(pt[0]).put(pt[1]).put(pt[2]));
            }
            o.put("series", ser);
            return o.toString();
        } catch (Exception e) { return ""; }
    }
    private void startSession() {
        if (sessionStart != 0) return;
        sessionStart = System.currentTimeMillis();
        fiMillis = 0; fpsSum = 0; fpsSamples = 0; maxTemp = 0; hotStops = 0;
        synchronized (series) { series.clear(); }
        lastSeriesAt = 0;
    }
    private void endSession() {
        if (sessionStart == 0) return;
        if (fiSince > 0) { fiMillis += System.currentTimeMillis() - fiSince; fiSince = 0; }
        String j = sessionJson();
        if (!j.isEmpty()) lastSession = j;
        sessionStart = 0;
    }
    private void readBatteryLevel() {
        boolean levelOk = true, statusOk = true;
        try (BufferedReader r = new BufferedReader(new FileReader("/sys/class/power_supply/battery/capacity"))) {
            battLevel = Integer.parseInt(r.readLine().trim());
        } catch (Exception e) { levelOk = false; } // keep previous battLevel: resetting to -1 made the battery block flap on/off between dumpsys reads
        try (BufferedReader r = new BufferedReader(new FileReader("/sys/class/power_supply/battery/status"))) {
            String st = r.readLine().trim();
            charging = st.equals("Charging") || st.equals("Full");
        } catch (Exception e) { statusOk = false; }
        if (levelOk && statusOk) return;
        // sysfs unreadable on some devices: fall back to dumpsys battery
        // (throttled, it is not cheap). Without this, "charging only" would
        // read as never charging and interpolation would never start.
        long now = System.currentTimeMillis();
        if (now - battDumpAt < 10000) return;
        battDumpAt = now;
        for (String line : exec("dumpsys", "battery").split("\n")) {
            String t = line.trim();
            try {
                if (!levelOk && t.startsWith("level:")) battLevel = Integer.parseInt(t.substring(6).trim());
                // BatteryManager status: 2=charging, 5=full
                if (!statusOk && t.startsWith("status:")) {
                    int st = Integer.parseInt(t.substring(7).trim());
                    charging = st == 2 || st == 5;
                }
            } catch (Exception ignored) {}
        }
    }
    private boolean batteryLow() {
        return battStop > 0 && battLevel >= 0 && battLevel <= battStop && !charging;
    }
    private boolean batteryBlocked() {
        readBatteryLevel();
        if (chargingOnly && !charging) return true;
        // With a per-app downgrade mode, low battery lowers the mode
        // instead of stopping interpolation.
        if (cur != null && cur.battDst > 0) return false;
        return batteryLow();
    }

    private void fiOn() {
        startSession();
        if (fiSince == 0) fiSince = System.currentTimeMillis();
        saveSnapshot();
        if (src > 0) {
            applyEcosystem();
            put("system", "gamecube_frame_interpolation", fiValue());
            put("global", "gpu_memc_frame_rate", gpuValue());
        }
        boolean lockHz = hzOnce >= 0 ? hzOnce == 1 : ((hzLock || hz > 0) && !(cur != null && cur.hzAvoid));
        if (hzOnce >= 0) {
            // Manual override: vote/release directly, no auto-avoid.
            hzPhase = 0; hzCheckUntil = 0;
            if (lockHz) voteHz(hz > 0 ? hz : dst); else Rms.release();
        } else if (lockHz) {
            if (hzPhase == 0) {
                // Probe first: interpolation on, Hz lock withheld for a
                // few seconds while readFps() measures the baseline
                // output; the lock is voted only after that.
                hzPhase = 1;
                long now = System.currentTimeMillis();
                hzProbeCollectFrom = now + 1500;
                hzProbeUntil = now + 5000;
                hzBaseSum = 0; hzBaseCount = 0; hzBaselineOut = -1;
                hzDropSamples = 0;
                Rms.release();
                setTimestats(true); fpsSince = System.nanoTime();
            } else if (hzPhase == 2 || hzPhase == 3) {
                voteHz(hz > 0 ? hz : dst);
            }
            // phase 1: still probing, keep the lock withheld
        } else {
            hzPhase = 0; hzCheckUntil = 0;
        }
        if (srFor()) { put("system", "vivo_sr_status", "2"); put("global", "vsr_value_from_gamecube", "1"); }
        if (rtForce && !pkg.isEmpty()) applyRayTracing();
    }
    private void fiOff() { ineffectiveSamples = 0; maybeIneffective = false; hzCheckUntil = 0;
        hzPhase = 0; hzBaselineOut = -1; hzDropSamples = 0;
        lastFpsOut = -1; lastFpsGlobal = -1; lastRefreshHz = -1; prevFpsOut = -1;
        if (fiSince > 0) { fiMillis += System.currentTimeMillis() - fiSince; fiSince = 0; }
        put("system", "gamecube_frame_interpolation", "0:-1:" + pid + ":0:0");
        put("global", "gpu_memc_frame_rate", gpuPkg() + "_0_" + pid + "_0_-1_-1_-1");
        Rms.release();
        restoreSnapshot(); // puts SR (and the rest) back to what the user had
    }

    // ---- sensors ----
    private int readBattery() {
        try (BufferedReader r = new BufferedReader(new FileReader("/sys/class/power_supply/battery/temp"))) {
            return Integer.parseInt(r.readLine().trim());
        } catch (Exception e) {
            String out = exec("sh", "-c", "dumpsys battery | grep -m1 -i temperature | grep -o '[0-9]*'");
            try { return Integer.parseInt(out.trim()); } catch (Exception e2) { return 0; }
        }
    }
    /** Temperature used for the thermal stop, in tenths of a degree. */
    private int readTemp() {
        temp = readBattery();
        if (hotSource.equals("battery")) return temp;
        readTemps();
        int c = cpuTemp * 10, g = gpuTemp * 10;
        switch (hotSource) {
            case "cpu": return cpuTemp > 0 ? c : temp;
            case "gpu": return gpuTemp > 0 ? g : temp;
            default: return Math.max(temp, Math.max(c, g));
        }
    }

    private void setTimestats(boolean on) {
        if (on == timestatsOn) return;
        timestatsOn = on;
        if (on) {
            exec("dumpsys", "SurfaceFlinger", "--timestats", "-enable");
            exec("dumpsys", "SurfaceFlinger", "--timestats", "-clear");
            fpsSince = System.nanoTime();
        } else {
            exec("dumpsys", "SurfaceFlinger", "--timestats", "-disable");
            fpsSince = 0;
            lastFps = -1; lastFpsOut = -1; lastFpsGlobal = -1; lastRefreshHz = -1;
        }
    }

    private long fpsSince;

    /**
     * Interpolated output FPS estimate.
     *
     * MEMC (Picasso / display coprocessor) inserts frames downstream of
     * SurfaceFlinger, so no SurfaceFlinger counter -- neither the game
     * layer nor the global present count -- ever sees the inserted
     * frames. Frame-rate tools therefore record only the native rate,
     * and the displayed rate is native x interpolation ratio (this is
     * also how vivo's game sidebar derives its post-interpolation
     * number). The old code showed the SF global present rate as the
     * output, which is really the pre-MEMC composition rate plus
     * unrelated layers (overlay, status bar), so it disagreed with
     * other frame-interpolation apps.
     *
     * Returns -1 when not interpolating or input is unknown.
     */
    static int estimateOutFps(int inFps, int src, int dst, int panelHz) {
        if (inFps <= 0 || src <= 0 || dst <= src) return -1;
        int est = (int) Math.round(inFps * (double) dst / src);
        int cap = panelHz > 0 ? Math.min(dst, panelHz) : dst;
        return Math.min(est, cap);
    }

    /**
     * Parse one timestats dump. Returns {gameLayerFrames, globalFrames,
     * weightedRefreshHz}; -1 for anything missing.
     *
     * Game layer: prefer the SurfaceView layer (the rendered scene);
     * other layers of the same package (UI, cursor) can run at the
     * panel rate and would inflate the input rate if the max were
     * taken blindly. Fall back to the busiest package layer.
     *
     * weightedRefreshHz comes from the global displayConfigStats
     * ("120fps=900ms 60fps=100ms"): time-weighted panel refresh
     * config during the interval. Diagnostics only -- it is the panel
     * mode, not a unique-frame rate.
     */
    static int[] parseTimestats(String out, String pkg) {
        int global = -1, best = -1, surfaceView = -1, refresh = -1;
        String layer = null;
        boolean configNext = false;
        for (String l : out.split("\n")) {
            String t = l.trim();
            if (configNext) {
                configNext = false;
                long weighted = 0, totalMs = 0;
                for (String tok : t.split("\\s+")) {
                    int eq = tok.indexOf("fps=");
                    if (eq <= 0 || !tok.endsWith("ms")) continue;
                    try {
                        int fps = Integer.parseInt(tok.substring(0, eq));
                        long ms = Long.parseLong(tok.substring(eq + 4, tok.length() - 2));
                        weighted += (long) fps * ms; totalMs += ms;
                    } catch (NumberFormatException ignored) {}
                }
                if (totalMs > 0) refresh = (int) Math.round(weighted / (double) totalMs);
                continue;
            }
            if (t.startsWith("displayConfigStats")) { configNext = true; continue; }
            if (t.startsWith("layerName = ")) { layer = t.substring(12); continue; }
            if (!t.startsWith("totalFrames = ")) continue;
            int n;
            try { n = Integer.parseInt(t.substring(14).trim()); }
            catch (NumberFormatException e) { continue; }
            if (layer == null) { if (global < 0) global = n; continue; }
            if (!pkg.isEmpty() && layer.contains(pkg)) {
                best = Math.max(best, n);
                if (layer.startsWith("SurfaceView")) surfaceView = Math.max(surfaceView, n);
            }
        }
        int game = surfaceView >= 0 ? surfaceView : best;
        return new int[]{game, global, refresh};
    }

    // Measured foreground FPS via SurfaceFlinger timestats (as in SolCube).
    private int readFps() {
        setTimestats(true);
        long now = System.nanoTime();
        double sec = (now - fpsSince) / 1e9;
        if (sec < 0.8) return lastFps;
        String out = exec("dumpsys", "SurfaceFlinger", "--timestats", "-dump");
        exec("dumpsys", "SurfaceFlinger", "--timestats", "-clear");
        fpsSince = now;
        int[] parsed = parseTimestats(out, pkg);
        int best = parsed[0], global = parsed[1];
        lastRefreshHz = parsed[2];
        int frames = best >= 0 ? best : global;
        int inFps = frames < 0 ? -1 : (int) Math.round(frames / sec);
        // Raw SF global present rate: kept for the relative checks
        // below (ineffectiveness / Hz-lock drop) and diagnostics, but
        // no longer shown as the interpolated output. Spike rejection:
        // a screenshot / overlay burst can inflate the global count
        // for one interval; discard implausible jumps.
        int cap = Math.max(dst, panelHz);
        int outFps = global < 0 ? -1 : (int) Math.round(global / sec);
        if (cap > 0 && outFps > cap + 25) outFps = prevFpsOut;
        lastFps = inFps;
        lastFpsGlobal = outFps;
        // Displayed output: input x ratio estimate (see estimateOutFps).
        // Only while actually interpolating this game; otherwise -1 so
        // the UI falls back to the plain input rate.
        lastFpsOut = (pid != 0 && best >= 0)
                ? estimateOutFps(inFps, src, dst, panelHz) : -1;
        if (outFps > 0) prevFpsOut = outFps;
        // B7: output staying at input level while interpolating. Only
        // judge when the game's own layer was found: with the global
        // fallback in==out by construction and the warning would stick.
        if (best >= 0 && pid != 0 && src > 0 && inFps > 0 && outFps > 0 && outFps <= inFps + 5) {
            if (++ineffectiveSamples >= 5) maybeIneffective = true;
        } else { ineffectiveSamples = 0; maybeIneffective = false; }
        // C11: Hz lock auto-avoid. Phase 1 measures the baseline output
        // with interpolation on but no Hz lock; only then is the lock
        // voted and phase 2 watches for a drop against that baseline.
        long nowMs = System.currentTimeMillis();
        if (hzPhase == 1) {
            if (best >= 0 && outFps > 30 && nowMs >= hzProbeCollectFrom) {
                hzBaseSum += outFps; hzBaseCount++;
            }
            if (nowMs >= hzProbeUntil) {
                hzBaselineOut = hzBaseCount > 0 ? hzBaseSum / hzBaseCount : -1;
                if (hzBaselineOut > 30 && hzBaseCount >= 2) {
                    hzPhase = 2; hzCheckUntil = nowMs + 20000; hzDropSamples = 0;
                } else {
                    // No usable baseline (overlay/layer missing, low fps):
                    // lock without checking rather than never locking.
                    hzPhase = 3;
                }
                voteHz(hz > 0 ? hz : dst);
            }
        } else if (hzPhase == 2) {
            if (nowMs >= hzCheckUntil) {
                hzPhase = 3; hzCheckUntil = 0; hzDropSamples = 0;
            } else if (best >= 0 && hzBaselineOut > 30 && outFps > 0) {
                if (outFps < hzBaselineOut * 0.85 && hzBaselineOut - outFps >= 12) {
                    if (++hzDropSamples >= 3) {
                        hzPhase = 3; hzCheckUntil = 0; hzDropSamples = 0;
                        if (cur != null) cur.hzAvoid = true;
                        hzAvoidedPkg = pkg;
                        hzAvoidedAt = nowMs;
                        hzOnce = 0;
                        Rms.release();
                    }
                } else hzDropSamples = 0;
            }
        }
        return lastFps;
    }

    // CPU/GPU temperatures from thermalservice HAL dump (as in SolCube).
    private void readTemps() {
        int cpuMax = -1, gpuMax = -1;
        boolean inHal = false;
        String dump = exec("dumpsys", "thermalservice");
        java.util.regex.Pattern pat = java.util.regex.Pattern.compile(
                "Temperature\\{mValue=([0-9.]+), mType=(\\d+)");
        for (String line : dump.split("\n")) {
            if (line.contains("Current temperatures from HAL:")) { inHal = true; continue; }
            if (!inHal) continue;
            if (!line.startsWith("\t") && !line.startsWith(" ")) break;
            java.util.regex.Matcher m = pat.matcher(line);
            if (!m.find()) continue;
            try {
                int deg = Math.round(Float.parseFloat(m.group(1)));
                int type = Integer.parseInt(m.group(2));
                if (deg < 1 || deg > 150) continue;
                if (type == 0) cpuMax = Math.max(cpuMax, deg);
                else if (type == 1) gpuMax = Math.max(gpuMax, deg);
            } catch (NumberFormatException ignored) {}
        }
        cpuTemp = cpuMax; gpuTemp = gpuMax;
    }

    // ---- foreground ----
    // Home/launcher packages, resolved once. Without this, returning to
    // the home screen under Shizuku detection would record the launcher
    // as the last foreground app and a test-apply could target it.
    private volatile Set<String> homePkgs;

    private Set<String> homePkgs() {
        Set<String> s = homePkgs;
        if (s != null) return s;
        s = new HashSet<>();
        try {
            if (ctx != null) {
                android.content.Intent home = new android.content.Intent(
                        android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_HOME);
                for (android.content.pm.ResolveInfo ri : ctx.getPackageManager()
                        .queryIntentActivities(home, 0))
                    if (ri.activityInfo != null) s.add(ri.activityInfo.packageName);
            }
        } catch (Throwable ignored) {}
        homePkgs = s;
        return s;
    }

    private String foregroundPkg() {
        String fg;
        if (!"shizuku".equals(detectMode) && !fgHint.isEmpty()) {
            // Accessibility hint from the app is instant and cheap.
            fgSource = "accessibility";
            fg = fgHint;
        } else if ("accessibility".equals(detectMode)) {
            // Accessibility-only: no hint means unknown, never dumpsys.
            fgSource = "accessibility";
            fg = "";
        } else {
            // Shizuku (default) / auto fallback: dumpsys via shell.
            fgSource = "dumpsys";
            String out = exec("sh", "-c",
                    "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'");
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("([a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)+)/").matcher(out);
            fg = m.find() ? m.group(1) : "";
        }
        if (!fg.isEmpty() && !fg.equals("com.kabukabu.frameinterp")
                && !fg.equals("com.android.systemui")
                && !homePkgs().contains(fg)) lastFgPkg = fg;
        return fg;
    }

    private boolean hintActive() {
        return !"shizuku".equals(detectMode) && !fgHint.isEmpty();
    }

    private int pidof(String name) {
        File[] dirs = new File("/proc").listFiles();
        if (dirs == null) return 0;
        for (File d : dirs) {
            String n = d.getName();
            if (!n.chars().allMatch(Character::isDigit)) continue;
            try (BufferedReader r = new BufferedReader(new FileReader(new File(d, "cmdline")))) {
                String c = r.readLine();
                if (c != null && c.split("\0")[0].equals(name)) return Integer.parseInt(n);
            } catch (Exception ignored) {}
        }
        return 0;
    }

    /** Auto mode: pick an interpolation mode from the measured game FPS. */
    static int[] autoMode(int fps) {
        if (fps <= 0) return new int[]{60, 120};
        if (fps < 38) return new int[]{30, 60};
        if (fps < 52) return new int[]{45, 90};
        return new int[]{60, 120};
    }

    /** Highest real pair with dst<=120 whose src does not exceed the current
     *  src (60->120, 55/48->45->90). */
    /** Highest mode whose output is within cap and whose input does not
     *  rise. throttleMode() always caps at 120, so it cannot honour the
     *  "out" profile's 90fps cap. */
    static int[] capMode(int[] m, int cap) {
        if (cap <= 0 || m[1] <= cap) return m;
        int[] best = {30, 60};
        for (int[] x : MODES) if (x[1] <= cap && x[0] <= m[0] && x[1] > best[1]) best = x;
        return best;
    }

    static int[] throttleMode(int src) {
        int[] best = {30, 60};
        for (int[] m : MODES) if (m[1] <= 120 && m[0] <= src && m[1] > best[1]) best = m;
        return best;
    }

    private boolean alive(int p) {
        if (p == 0) return false;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/" + p + "/cmdline"))) {
            String c = r.readLine();
            return c != null && c.split("\0")[0].equals(pkg);
        } catch (Exception e) { return false; }
    }

    private void run() {
        int n = 0;
        while (!stop) {
            long delay = 500;
            try {
                synchronized (lock) {
                    // destroy() may have run while this thread waited for the
                    // lock; without this check step() could fiOn() right after
                    // destroy() released everything.
                    if (stop) break;
                    delay = step(n); n++;
                    // FPS overlay up: never sleep past the 1s foreground
                    // cadence, even in paused branches that return 3-5s,
                    // or the bar lingers after the game closes.
                    if (measure && pid != 0 && delay > 1000) delay = 1000;
                }
            } catch (Throwable ignored) { delay = 1000; }
            try { Thread.sleep(delay); } catch (InterruptedException e) { return; }
        }
    }

    private boolean foregroundMatches() {
        String fg = foregroundPkg();
        if (pkg.equals(fg)) return true;
        return pkg.equals(get("secure", "current_game_package"));
    }

    /** The game left the foreground: release everything and forget it. */
    private long leaveGame() {
        endSession();
        if (!paused && src > 0 && !screenOff) fiOff();
        else if (!screenOff) { Rms.release(); restoreSnapshot(); }
        pid = 0; pkg = ""; cur = null; autoSince = 0; autoBackground = false;
        pendingUntil = 0; battLowered = false; chargeModeOn = false;
        paused = false; pauseReason = "";
        throttled = false; preThrottleSrc = 0; preThrottleDst = 0;
        srOnce = -1; hzOnce = -1;
        hzPhase = 0; hzCheckUntil = 0; hzBaselineOut = -1; hzDropSamples = 0;
        hzAvoidedPkg = ""; hzAvoidedAt = 0;
        lastFps = -1; lastFpsOut = -1; lastFpsGlobal = -1; lastRefreshHz = -1; prevFpsOut = -1;
        ineffectiveSamples = 0; maybeIneffective = false;
        return 500;
    }

    /** Next lower real mode pair, or null at the bottom. The input fps must
     *  not rise: lowering 48->144 must not land on 60->120. */
    static int[] lowerMode(int src, int dst) {
        int[] best = null;
        for (int[] m : MODES) if (m[0] <= src && m[1] < dst && (best == null || m[1] > best[1])) best = m;
        return best;
    }

    /** One loop iteration; returns sleep ms. Called under lock. */
    private long step(int n) {
        if (pid == 0 || !alive(pid)) {
            if (pid != 0) endSession();
            pid = 0; pkg = ""; cur = null; autoSince = 0; autoBackground = false;
            pendingUntil = 0; battLowered = false; chargeModeOn = false;
            paused = false; pauseReason = ""; throttled = false; preThrottleSrc = 0; preThrottleDst = 0;
            srOnce = -1; hzOnce = -1;
            hzPhase = 0; hzCheckUntil = 0; hzBaselineOut = -1; hzDropSamples = 0;
            hzAvoidedPkg = ""; hzAvoidedAt = 0;
            lastFps = -1; lastFpsOut = -1; lastFpsGlobal = -1; lastRefreshHz = -1; prevFpsOut = -1;
            ineffectiveSamples = 0; maybeIneffective = false;
            if (skipPid != 0 && !new File("/proc/" + skipPid).isDirectory()) skipPid = 0;
            if (screenOff) return 3000;
            String curGame = get("secure", "current_game_package");
            String fg = foregroundPkg();
            Game pick = null; int pickPid = 0;
            for (Game g : games) {
                if (!g.pkg.equals(fg) && !g.pkg.equals(curGame)) continue;
                int pp = pidof(g.pkg);
                if (pp == 0 || pp == skipPid) continue;
                pick = g; pickPid = pp; break;
            }
            if (pick == null) {
                if (manualHz > 0) voteHz(manualHz); else Rms.release();
                if (!measure) setTimestats(false);
                return hintActive() ? 1000 : 3000;
            }
            cur = pick; pkg = pick.pkg; hz = pick.hz; pid = pickPid;
            if (batteryBlocked()) {
                // Keep the slot so the pause shows and leaving is detected,
                // instead of re-picking every few seconds.
                if (pick.auto()) { src = 0; dst = 0; }
                else { int[] mm = capMode(new int[]{pick.src, pick.dst}, effCap()); src = mm[0]; dst = mm[1]; }
                baseSrc = src; baseDst = dst;
                paused = true; pauseReason = "battery";
                return 3000;
            }
            conflictCount = 0; throttled = false; preThrottleSrc = 0; preThrottleDst = 0;
            battLowered = false; chargeModeOn = false;
            if (pick.auto() && pick.autoDst > 0) {
                // Remembered auto result: start right away with last time's
                // mode and re-measure in the background; only switch if the
                // new measurement is clearly different.
                int[] mm = capMode(new int[]{pick.autoSrc, pick.autoDst}, effCap());
                src = mm[0]; dst = mm[1];
                baseSrc = src; baseDst = dst;
                autoSince = System.currentTimeMillis(); lastFps = -1;
                autoDelayUntil = autoSince + pick.autoDelay * 1000L;
                autoSamples.clear();
                autoBackground = true;
                setTimestats(true); fpsSince = System.nanoTime();
                applyPowerMode();
                fiOn();
            } else if (pick.auto()) {
                src = 0; dst = 0; baseSrc = 0; baseDst = 0;
                autoSince = System.currentTimeMillis(); lastFps = -1;
                autoDelayUntil = autoSince + pick.autoDelay * 1000L;
                autoSamples.clear();
                autoBackground = false;
                setTimestats(true); fpsSince = System.nanoTime();
            } else {
                int[] mm = capMode(new int[]{pick.src, pick.dst}, effCap());
                src = mm[0]; dst = mm[1];
                baseSrc = src; baseDst = dst;
                if (pick.delay > 0) {
                    // Fixed mode with a start delay: let the game finish
                    // its splash/logo before voting Hz / writing FI.
                    pendingUntil = System.currentTimeMillis() + pick.delay * 1000L;
                } else {
                    applyPowerMode();
                    fiOn();
                }
            }
            return 500;
        }
        if (screenOff) return 3000;
        // Foreground check: immediately when the accessibility hint changes
        // and otherwise every second while a hint is available (cheap).
        // Without the hint each check execs dumpsys + settings get, so fall
        // back to every 5s instead of paying that every second -- except
        // while measuring (FPS overlay up), where the bar must disappear
        // as soon as the game closes, so pay the 1s cadence then.
        boolean hasHint = hintActive();
        long fgNow = System.currentTimeMillis();
        boolean fgDue = (hasHint && !fgHint.equals(lastFgHintSeen))
                || fgNow - lastFgCheckAt >= (hasHint || measure ? 1000 : 5000);
        if (fgDue) {
            lastFgHintSeen = fgHint;
            lastFgCheckAt = fgNow;
            if (!foregroundMatches()) return leaveGame();
        }
        if (pendingUntil > 0) {
            if (batteryBlocked()) { paused = true; pauseReason = "battery"; pendingUntil = 0; return 3000; }
            if (System.currentTimeMillis() < pendingUntil) return 500;
            pendingUntil = 0;
            applyPowerMode();
            fiOn();
            return 500;
        }
        if (autoSince != 0) {
            // Thermal/battery protection also runs while measuring; it used
            // to be skipped for up to 30s.
            if (batteryBlocked()) {
                paused = true; pauseReason = "battery"; autoSince = 0; autoBackground = false;
                if (!measure) setTimestats(false);
                if (src > 0) fiOff();
                return 3000;
            }
            int t = readTemp();
            if (t > maxTemp) maxTemp = t;
            if (t >= hotFor()) {
                paused = true; hotStops++; autoSince = 0; autoBackground = false;
                pauseReason = hotGuard > 0 && hotStops >= hotGuard ? "hotGuard" : "hot";
                if (!measure) setTimestats(false);
                if (src > 0) fiOff();
                return 3000;
            }
            readFps();
            long now = System.currentTimeMillis();
            long waited = now - autoSince;
            // Sampling starts after the per-app delay (and at least the
            // usual 15s loading-screen guard).
            long sampleFrom = Math.max(autoSince + 15000, autoDelayUntil);
            if (now >= sampleFrom && lastFps > 0) autoSamples.add(lastFps);
            boolean stable = false;
            if (autoSamples.size() >= 3) {
                int a = autoSamples.get(autoSamples.size()-3), b = autoSamples.get(autoSamples.size()-2), c = autoSamples.get(autoSamples.size()-1);
                stable = Math.max(a, Math.max(b,c)) - Math.min(a, Math.min(b,c)) <= 5;
            }
            long deadline = Math.max(30000, sampleFrom - autoSince + 15000);
            if (stable || waited >= deadline) {
                // The 5s no-hint foreground cadence may not have run yet.
                if (!foregroundMatches()) return leaveGame();
                int fps = autoSamples.isEmpty() ? lastFps : autoSamples.get(autoSamples.size()-1);
                int[] m = autoMode(fps);
                // Remember the uncapped result so a profile cap does not
                // carry over into other profiles; apply the cap afterwards.
                String memResult = pkg + "|" + m[0] + "|" + m[1];
                m = capMode(m, effCap());
                autoSince = 0;
                if (!measure && !sessionFps) setTimestats(false);
                autoMemResult = memResult;
                if (autoBackground) {
                    autoBackground = false;
                    // Already running on the remembered mode: only switch
                    // when the new result is clearly different.
                    if (Math.abs(m[1] - dst) >= 30) {
                        src = m[0]; dst = m[1]; baseSrc = src; baseDst = dst;
                        battLowered = false; chargeModeOn = false;
                        applyPowerMode();
                        fiOn();
                    }
                } else {
                    src = m[0]; dst = m[1]; baseSrc = src; baseDst = dst;
                    applyPowerMode();
                    fiOn();
                }
            }
            return 1000;
        }
        if (paused) {
            // Foreground was already checked above, so resuming here never
            // turns interpolation on over another app, and leaving while
            // paused frees the slot for the next game. Poll slowly: every
            // readTemp() can exec dumpsys thermalservice.
            if (pauseReason.equals("hotGuard")) return 5000; // no auto-resume
            if (pauseReason.equals("battery")) {
                if (!batteryBlocked()) {
                    if (!foregroundMatches()) return leaveGame();
                    paused = false; pauseReason = ""; resumeAfterPause();
                }
                return 3000;
            }
            int t = readTemp();
            if (t > 0 && t <= hotFor() - 30) {
                if (!foregroundMatches()) return leaveGame();
                paused = false; pauseReason = ""; resumeAfterPause();
            }
            return 3000;
        }
        if ((measure || hzPhase == 1 || hzPhase == 2) && n % 2 == 0) readFps();
        if (n % 10 == 1) {
            int t = readTemp();
            if (t > maxTemp) maxTemp = t;
            if (measure && hotSource.equals("battery")) readTemps();
            // Average-FPS recording keeps SurfaceFlinger timestats on, so it
            // is opt-in (sessionFps); the overlay path already measures.
            if (measure) { if (lastFps > 0) { fpsSum += lastFps; fpsSamples++; } }
            else if (sessionFps) { readFps(); if (lastFps > 0) { fpsSum += lastFps; fpsSamples++; } }
            else if (autoSince == 0 && hzPhase != 1 && hzPhase != 2) setTimestats(false);
            // 30s temperature/FPS series for the play record.
            long nowMs = System.currentTimeMillis();
            if (sessionStart > 0 && nowMs - lastSeriesAt >= 30000) {
                lastSeriesAt = nowMs;
                synchronized (series) {
                    series.add(new long[]{(nowMs - sessionStart) / 1000, t, lastFps});
                    while (series.size() > 720) series.remove(0);
                }
            }
            if (batteryBlocked()) { paused = true; pauseReason = "battery"; fiOff(); return 3000; }
            applyPowerMode();
            // Thermal handling. With gradual throttling, step the mode down
            // (60->120 -> 45->90 -> 30->60) instead of stopping outright;
            // the full stop only happens at the lowest mode.
            int[] lower = lowerMode(src, dst);
            boolean throttleCool = System.currentTimeMillis() - lastThrottleAt >= 30000;
            if (t >= hotFor()) {
                if (gradualThrottle && lower != null && throttleCool) {
                    if (!throttled) { preThrottleSrc = src; preThrottleDst = dst; throttled = true; }
                    lastThrottleAt = System.currentTimeMillis();
                    src = lower[0]; dst = lower[1]; fiOn();
                } else {
                    // Over the limit during the 30s step-down cooldown (or at
                    // the lowest mode): stop now instead of running hot
                    // until the next step is allowed.
                    paused = true; hotStops++;
                    pauseReason = hotGuard > 0 && hotStops >= hotGuard ? "hotGuard" : "hot";
                    fiOff(); return 3000;
                }
            } else if (t >= hotFor() - 20 && dst > 120 && !throttled) {
                preThrottleSrc = src; preThrottleDst = dst;
                int[] m = throttleMode(src);
                throttled = true; lastThrottleAt = System.currentTimeMillis();
                src = m[0]; dst = m[1]; fiOn();
            } else if (gradualThrottle && throttled && throttleCool && t >= hotFor() - 10 && lower != null && dst <= 120) {
                lastThrottleAt = System.currentTimeMillis();
                src = lower[0]; dst = lower[1]; fiOn();
            } else if (t <= hotFor() - 40 && throttled && preThrottleDst > 0) {
                throttled = false; src = preThrottleSrc; dst = preThrottleDst;
                preThrottleSrc = 0; preThrottleDst = 0; fiOn();
            }
            // The system may revert the ecosystem switchState while the
            // game runs; re-assert it (no write when already 3).
            if (src > 0 && ecoRewrite) applyEcosystem();
            if (src > 0) { String gv = get("global", "gpu_memc_frame_rate"); if (!gpuValue().equals(gv)) { conflictCount++; recordOverwrite("gpu", gpuValue(), gv); fiOn(); } }
        }
        // value check once a second (step runs every 500ms)
        if (src > 0 && n % 2 == 0) {
            String fv = get("system", "gamecube_frame_interpolation");
            if (!fiValue().equals(fv)) { conflictCount++; recordOverwrite("fi", fiValue(), fv); fiOn(); }
        }
        return 500;
    }

    /** Per-app power modes: while charging use the charging mode, on low
     *  battery drop to the battery mode instead of stopping. Restores the
     *  base mode when the condition clears. Called under lock; writes FI
     *  itself when it changes the mode. */
    private void applyPowerMode() {
        // While thermally throttled the step-down owns the mode; switching
        // to the charging/base mode here would undo it while still hot.
        // The throttle restore puts the pre-throttle mode back, and the next
        // call adjusts from there.
        if (cur == null || src <= 0 || paused || screenOff || throttled) return;
        readBatteryLevel();
        boolean wantBatt = batteryLow() && cur.battDst > 0;
        boolean wantCharge = charging && cur.chargeDst > 0 && !wantBatt;
        // Power modes go through capMode too: the profile / panel cap must
        // not be bypassed by a charging or low-battery mode.
        if (wantBatt && !battLowered) {
            battLowered = true; chargeModeOn = false;
            int[] mm = capMode(new int[]{cur.battSrc, cur.battDst}, effCap());
            src = mm[0]; dst = mm[1]; fiOn();
        } else if (!wantBatt && battLowered) {
            battLowered = false;
            int[] mm = capMode(new int[]{baseSrc, baseDst}, effCap());
            src = mm[0]; dst = mm[1];
            if (wantCharge) { chargeModeOn = true;
                mm = capMode(new int[]{cur.chargeSrc, cur.chargeDst}, effCap());
                src = mm[0]; dst = mm[1]; }
            fiOn();
        } else if (wantCharge && !chargeModeOn) {
            chargeModeOn = true;
            int[] mm = capMode(new int[]{cur.chargeSrc, cur.chargeDst}, effCap());
            src = mm[0]; dst = mm[1]; fiOn();
        } else if (!wantCharge && chargeModeOn) {
            chargeModeOn = false;
            int[] mm = capMode(new int[]{baseSrc, baseDst}, effCap());
            src = mm[0]; dst = mm[1]; fiOn();
        }
    }

    /** Resume after a hot/battery pause; auto games re-measure if needed. */
    private void resumeAfterPause() {
        if (cur != null && cur.auto() && src == 0 && cur.autoDst > 0) {
            int[] mm = capMode(new int[]{cur.autoSrc, cur.autoDst}, effCap());
            src = mm[0]; dst = mm[1]; baseSrc = src; baseDst = dst;
            battLowered = false; chargeModeOn = false;
            applyPowerMode();
            fiOn();
        } else if (cur != null && src == 0 && cur.src != 0) {
            autoSince = System.currentTimeMillis();
            autoDelayUntil = 0;
            autoSamples.clear();
            setTimestats(true); fpsSince = System.nanoTime();
        } else {
            fiOn();
        }
    }
}
