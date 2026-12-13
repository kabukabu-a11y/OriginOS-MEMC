package com.kabukabu.frameinterp;

import android.content.Context;
import android.os.RemoteException;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Runs in Shizuku shell process. Watches for configured games and keeps
 *  vivo GameCube frame interpolation settings written while they run. */
public class FiService extends IFiService.Stub {

    static final class Game {
        final String pkg; final int src, dst, hz, sr, hot;
        Game(String p, int s, int d, int h, int sr, int hot) {
            pkg = p; src = s; dst = d; hz = h; this.sr = sr; this.hot = hot;
        }
        String key() { return pkg + "|" + src + "|" + dst + "|" + hz + "|" + sr + "|" + hot; }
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
    private volatile int hotLimit = 450;
    private volatile String hotSource = "battery"; // battery|cpu|gpu|max
    private volatile int manualHz = 0;
    private volatile boolean measure = false;
    private volatile String fgHint = "";
    private volatile long fgHintAt = 0;
    private volatile int lastFps = -1, cpuTemp = -1, gpuTemp = -1;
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
    private volatile boolean sessionFps = false;
    private volatile long battDumpAt = 0;
    private final java.util.List<Integer> autoSamples = new ArrayList<>();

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
                        e.optInt("sr", -1), e.optInt("hot", 0)));
            }
            boolean newHzLock = o.optBoolean("hzLock", false);
            boolean newSr = o.optBoolean("sr", false);
            String oldKey = cur == null ? null : cur.key();
            boolean globalsChanged = newHzLock != hzLock || newSr != srOn;
            games = g;
            hzLock = newHzLock;
            srOn = newSr;
            hotLimit = o.optInt("hot", 450);
            hotSource = o.optString("hotSource", "battery");
            manualHz = o.optInt("manualHz", 0);
            battStop = o.optInt("battStop", 0);
            chargingOnly = o.optBoolean("chargingOnly", false);
            sessionFps = o.optBoolean("sessionFps", false);
            // Turn off what is running when its entry was removed or changed;
            // otherwise the old values would stay written.
            if (pid != 0) {
                boolean same = false;
                for (Game x : g) if (x.key().equals(oldKey)) { same = true; break; }
                if (!same || globalsChanged) { fiOff(); pid = 0; cur = null; pkg = ""; paused = false; }
            }
            if (loop == null) { loop = new Thread(this::run, "fi-loop"); loop.start(); }
            configError = "";
        } catch (Exception e) {
            configError = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
      }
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
            if (pid != 0) { skipPid = pid; endSession(); fiOff(); pid = 0; cur = null; pkg = ""; paused = false; }
        }
    }

    private static final int[][] MODES = {{30,60},{45,90},{48,144},{55,165},{60,120},{60,180}};
    // Notification/tile cycling must not land on 60->180 (185 mode) by accident.
    private static final int[][] CYCLE_MODES = {{30,60},{45,90},{48,144},{55,165},{60,120}};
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
            throttled = false; preThrottleSrc = 0; preThrottleDst = 0;
            src = m[0]; dst = m[1];
            fiOn();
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
        if (pid != 0) fiOff();
        pid = 0; cur = null; pkg = ""; paused = false;
        offAll();
        restoreSnapshot();
        Rms.forceRelease();
        conflictCount = 0; skipPid = 0;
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
            o.put("fps", lastFps);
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

    private String fiValue() { return "1:3:" + pid + ":" + src + ":" + dst; }
    // GameCube appears to key on package name; global ZZZ (com.HoYoverse.Nap)
    // is written as the CN name (com.miHoYo.Nap). Values match SolCube's.
    private String gpuPkg() {
        return pkg.equals("com.HoYoverse.Nap") ? "com.miHoYo.Nap" : pkg;
    }
    private String gpuValue() { return gpuPkg() + "_0_" + pid + "_1_30_" + src + "_" + dst; }
    private boolean srFor() { return cur != null && cur.sr >= 0 ? cur.sr == 1 : srOn; }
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
            return o.toString();
        } catch (Exception e) { return ""; }
    }
    private void startSession() {
        if (sessionStart != 0) return;
        sessionStart = System.currentTimeMillis();
        fiMillis = 0; fpsSum = 0; fpsSamples = 0; maxTemp = 0; hotStops = 0;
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
    private boolean batteryBlocked() {
        readBatteryLevel();
        if (chargingOnly && !charging) return true;
        return battStop > 0 && battLevel >= 0 && battLevel <= battStop && !charging;
    }

    private void fiOn() {
        startSession();
        if (fiSince == 0) fiSince = System.currentTimeMillis();
        saveSnapshot();
        if (src > 0) {
            put("system", "gamecube_frame_interpolation", fiValue());
            put("global", "gpu_memc_frame_rate", gpuValue());
        }
        if (hzLock || hz > 0) Rms.vote(hz > 0 ? hz : dst);
        if (srFor()) { put("system", "vivo_sr_status", "2"); put("global", "vsr_value_from_gamecube", "1"); }
    }
    private void fiOff() {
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
            lastFps = -1;
        }
    }

    private long fpsSince;

    // Measured foreground FPS via SurfaceFlinger timestats (as in SolCube).
    private int readFps() {
        setTimestats(true);
        long now = System.nanoTime();
        double sec = (now - fpsSince) / 1e9;
        if (sec < 0.8) return lastFps;
        String out = exec("dumpsys", "SurfaceFlinger", "--timestats", "-dump");
        exec("dumpsys", "SurfaceFlinger", "--timestats", "-clear");
        fpsSince = now;
        int global = -1, best = -1;
        String layer = null;
        for (String l : out.split("\n")) {
            String t = l.trim();
            if (t.startsWith("layerName = ")) { layer = t.substring(12); continue; }
            if (!t.startsWith("totalFrames = ")) continue;
            int n;
            try { n = Integer.parseInt(t.substring(14).trim()); }
            catch (NumberFormatException e) { continue; }
            if (layer == null) { if (global < 0) global = n; continue; }
            if (!pkg.isEmpty() && layer.contains(pkg)) best = Math.max(best, n);
        }
        int frames = best >= 0 ? best : global;
        lastFps = frames < 0 ? -1 : (int) Math.round(frames / sec);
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
    private String foregroundPkg() {
        // Accessibility hint from the app is instant and cheap; dumpsys only as fallback.
        if (!fgHint.isEmpty()) return fgHint; // cleared by the app when accessibility is off
        String out = exec("sh", "-c",
                "dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("([a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)+)/").matcher(out);
        return m.find() ? m.group(1) : "";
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
                synchronized (lock) { delay = step(n); n++; }
            } catch (Throwable ignored) { delay = 1000; }
            try { Thread.sleep(delay); } catch (InterruptedException e) { return; }
        }
    }

    /** One loop iteration; returns sleep ms. Called under lock. */
    private long step(int n) {
        if (pid == 0 || !alive(pid)) {
            if (pid != 0) endSession();
            pid = 0; pkg = ""; cur = null; autoSince = 0; paused = false; pauseReason = ""; throttled = false; preThrottleSrc = 0; preThrottleDst = 0;
            if (skipPid != 0 && !new File("/proc/" + skipPid).isDirectory()) skipPid = 0;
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
                if (manualHz > 0) Rms.vote(manualHz); else Rms.release();
                if (!measure) setTimestats(false);
                return fgHint.isEmpty() ? 3000 : 1000;
            }
            if (batteryBlocked()) { pauseReason = "battery"; return 5000; }
            cur = pick; pkg = pick.pkg; hz = pick.hz; pid = pickPid;
            conflictCount = 0; throttled = false; preThrottleSrc = 0; preThrottleDst = 0;
            if (pick.auto()) {
                src = 0; dst = 0; autoSince = System.currentTimeMillis(); lastFps = -1;
                autoSamples.clear();
                setTimestats(true); fpsSince = System.nanoTime();
            } else {
                src = pick.src; dst = pick.dst;
                fiOn();
            }
            return 500;
        }
        if (autoSince != 0) {
            String fg = foregroundPkg();
            String curGame = get("secure", "current_game_package");
            if (!pkg.equals(fg) && !pkg.equals(curGame)) { endSession(); fiOff(); pid = 0; autoSince = 0; return 500; }
            readFps();
            long waited = System.currentTimeMillis() - autoSince;
            if (waited >= 15000 && lastFps > 0) autoSamples.add(lastFps);
            boolean stable = false;
            if (autoSamples.size() >= 3) {
                int a = autoSamples.get(autoSamples.size()-3), b = autoSamples.get(autoSamples.size()-2), c = autoSamples.get(autoSamples.size()-1);
                stable = Math.max(a, Math.max(b,c)) - Math.min(a, Math.min(b,c)) <= 5;
            }
            if (stable || waited >= 30000) {
                int fps = autoSamples.isEmpty() ? lastFps : autoSamples.get(autoSamples.size()-1);
                int[] m = autoMode(fps);
                src = m[0]; dst = m[1]; autoSince = 0;
                fiOn();
            }
            return 1000;
        }
        if (paused) {
            if (pauseReason.equals("battery")) {
                if (!batteryBlocked()) { paused = false; pauseReason = ""; fiOn(); }
                return 5000;
            }
            int t = readTemp();
            if (t > 0 && t <= hotFor() - 30) { paused = false; pauseReason = ""; fiOn(); }
            return 5000;
        }
        if (measure && n % 2 == 0) readFps();
        if (n % 10 == 1) {
            int t = readTemp();
            if (t > maxTemp) maxTemp = t;
            if (measure && hotSource.equals("battery")) readTemps();
            // Average-FPS recording keeps SurfaceFlinger timestats on, so it
            // is opt-in (sessionFps); the overlay path already measures.
            if (measure) { if (lastFps > 0) { fpsSum += lastFps; fpsSamples++; } }
            else if (sessionFps) { readFps(); if (lastFps > 0) { fpsSum += lastFps; fpsSamples++; } }
            else if (autoSince == 0) setTimestats(false);
            if (batteryBlocked()) { paused = true; pauseReason = "battery"; fiOff(); return 5000; }
            if (t >= hotFor()) { paused = true; pauseReason = "hot"; hotStops++; fiOff(); return 5000; }
            // Thermal throttle: step down to a real mode pair before the full
            // stop. Only changing dst would invent pairs like 48->120.
            if (t >= hotFor() - 20 && dst > 120 && !throttled) {
                preThrottleSrc = src; preThrottleDst = dst;
                int[] m = throttleMode(src);
                throttled = true; src = m[0]; dst = m[1]; fiOn();
            } else if (t <= hotFor() - 40 && throttled && preThrottleDst > 0) {
                throttled = false; src = preThrottleSrc; dst = preThrottleDst;
                preThrottleSrc = 0; preThrottleDst = 0; fiOn();
            }
            String fg = foregroundPkg();
            String curGame = get("secure", "current_game_package");
            if (!pkg.equals(fg) && !pkg.equals(curGame)) { endSession(); fiOff(); pid = 0; return 500; }
            if (src > 0 && !gpuValue().equals(get("global", "gpu_memc_frame_rate"))) { conflictCount++; fiOn(); }
        }
        // value check once a second (step runs every 500ms)
        if (src > 0 && n % 2 == 0 && !fiValue().equals(get("system", "gamecube_frame_interpolation"))) {
            conflictCount++;
            fiOn();
        }
        return 500;
    }
}
