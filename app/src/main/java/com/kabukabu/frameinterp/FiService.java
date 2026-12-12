package com.kabukabu.frameinterp;

import android.content.Context;
import android.os.RemoteException;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Runs in Shizuku shell process. Watches for configured games and keeps
 *  vivo GameCube frame interpolation settings written while they run. */
public class FiService extends IFiService.Stub {

    static final class Game {
        final String pkg; final int src, dst, hz;
        Game(String p, int s, int d, int h) { pkg = p; src = s; dst = d; hz = h; }
    }

    private volatile List<Game> games = new ArrayList<>();
    private volatile boolean stop;
    private Thread loop;
    private volatile String pkg = "";
    private volatile int pid, src, dst, hz, temp;
    private volatile boolean paused;
    private volatile boolean hzLock = true;
    private volatile boolean srOn = false;
    private volatile int hotLimit = 450;
    private volatile int manualHz = 0;

    public FiService() {}
    public FiService(Context ctx) {}

    @Override public synchronized void configure(String json) throws RemoteException {
        try {
            JSONObject o = new JSONObject(json);
            List<Game> g = new ArrayList<>();
            JSONArray a = o.getJSONArray("games");
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.getJSONObject(i);
                int dst = e.getInt("dst");
                if (dst == 185) dst = 180; // 185 mode is 180 internally
                g.add(new Game(e.getString("pkg"), e.getInt("src"), dst, e.optInt("hz", 0)));
            }
            games = g;
            hzLock = o.optBoolean("hzLock", true);
            srOn = o.optBoolean("sr", false);
            hotLimit = o.optInt("hot", 450);
            manualHz = o.optInt("manualHz", 0);
            pid = 0;
            if (loop == null) { loop = new Thread(this::run, "fi-loop"); loop.start(); }
        } catch (Exception ignored) {}
    }

    @Override public String shell(String cmd) throws RemoteException {
        return exec("sh", "-c", cmd);
    }

    @Override public void destroy() throws RemoteException {
        stop = true;
        if (loop != null) loop.interrupt();
        offAll();
        Rms.release();
        System.exit(0);
    }

    @Override public String status() throws RemoteException {
        try {
            JSONObject o = new JSONObject();
            o.put("game", pkg); o.put("pid", pid);
            o.put("src", src); o.put("dst", dst);
            o.put("paused", paused); o.put("battery", temp);
            o.put("fps", readFps());
            int[] temps = readTemps();
            o.put("cpuTemp", temps[0]); o.put("gpuTemp", temps[1]);
            o.put("fi", get("system", "gamecube_frame_interpolation"));
            o.put("gpu", get("global", "gpu_memc_frame_rate"));
            return o.toString();
        } catch (Exception e) { return "{}"; }
    }

    // settings via shell commands (this process runs as shell uid)
    static String exec(String... cmd) {
        try {
            Process p = Runtime.getRuntime().exec(cmd);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
                String l; while ((l = r.readLine()) != null) sb.append(l);
            }
            p.waitFor();
            return sb.toString().trim();
        } catch (Exception e) { return ""; }
    }
    static String get(String ns, String key) { return exec("settings", "get", ns, key); }
    // On OriginOS 7 `settings put` silently does nothing; content insert works.
    static void put(String ns, String key, String val) {
        exec("content", "insert", "--uri", "content://settings/" + ns,
                "--bind", "name:s:" + key, "--bind", "value:s:" + val.replace(":", "\\:"));
    }

    static void offAll() {
        put("system", "gamecube_frame_interpolation", "0:-1:0:0:0");
        put("global", "gpu_memc_frame_rate", "x_0_0_0_-1_-1_-1");
    }
    private String fiValue() { return "1:3:" + pid + ":" + src + ":" + dst; }
    // vivo's GameCube whitelist likely keys on package name; global ZZZ
    // (com.HoYoverse.Nap) may not be listed while CN (com.miHoYo.Nap) is.
    private String gpuPkg() {
        return pkg.equals("com.HoYoverse.Nap") ? "com.miHoYo.Nap" : pkg;
    }
    private String gpuValue() { return gpuPkg() + "_0_" + pid + "_1_30_" + src + "_" + dst; }
    private void fiOn() {
        if (src > 0) {
            put("system", "gamecube_frame_interpolation", fiValue());
            put("global", "gpu_memc_frame_rate", gpuValue());
        }
        if (hzLock || hz > 0) Rms.vote(hz > 0 ? hz : dst);
        if (srOn) { put("system", "vivo_sr_status", "2"); put("global", "vsr_value_from_gamecube", "1"); }
    }
    private void fiOff() {
        put("system", "gamecube_frame_interpolation", "0:-1:" + pid + ":0:0");
        put("global", "gpu_memc_frame_rate", gpuPkg() + "_0_" + pid + "_0_-1_-1_-1");
        Rms.release();
        put("system", "vivo_sr_status", "0"); put("global", "vsr_value_from_gamecube", "0");
    }

    private int readTemp() {
        try (BufferedReader r = new BufferedReader(new FileReader("/sys/class/power_supply/battery/temp"))) {
            return Integer.parseInt(r.readLine().trim());
        } catch (Exception e) {
            String out = exec("sh", "-c", "dumpsys battery | grep -m1 -i temperature | grep -o '[0-9]*'");
            try { return Integer.parseInt(out.trim()); } catch (Exception e2) { return 0; }
        }
    }

    private long fpsSince;

    // Measured foreground FPS via SurfaceFlinger timestats (as in SolCube).
    private int readFps() {
        long now = System.nanoTime();
        if (fpsSince == 0) {
            exec("dumpsys", "SurfaceFlinger", "--timestats", "-enable");
            exec("dumpsys", "SurfaceFlinger", "--timestats", "-clear");
            fpsSince = now;
            return -1;
        }
        String out = exec("dumpsys", "SurfaceFlinger", "--timestats", "-dump");
        exec("dumpsys", "SurfaceFlinger", "--timestats", "-clear");
        double sec = (now - fpsSince) / 1e9;
        fpsSince = now;
        if (sec < 0.3) return -1;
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
        return frames < 0 ? -1 : (int) Math.round(frames / sec);
    }

    // CPU/GPU temperatures from thermalservice HAL dump (as in SolCube).
    private int[] readTemps() {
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
        return new int[]{cpuMax, gpuMax};
    }

    private String foregroundPkg() {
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

    private void run() {
        int n = 0;
        while (!stop) {
            try {
                if (pid == 0 || !new File("/proc/" + pid).isDirectory()) {
                    pid = 0; pkg = "";
                    String cur = get("secure", "current_game_package");
                    String fg = foregroundPkg();
                    Game pick = null; int pickPid = 0;
                    for (Game g : games) {
                        // Only while actually in the foreground; a backgrounded
                        // game must not keep the Hz vote (e.g. stuck at 120Hz
                        // after closing instead of returning to the user's 165).
                        if (!g.pkg.equals(fg) && !g.pkg.equals(cur)) continue;
                        int p = pidof(g.pkg);
                        if (p == 0) continue;
                        pick = g; pickPid = p; break;
                    }
                    if (pick == null) { if (manualHz > 0) Rms.vote(manualHz); else Rms.release(); Thread.sleep(3000); continue; }
                    pkg = pick.pkg; src = pick.src; dst = pick.dst; hz = pick.hz; pid = pickPid; n = 0;
                    fiOn();
                }
                if (paused) {
                    temp = readTemp();
                    if (temp > 0 && temp <= hotLimit - 30) { paused = false; n = 0; fiOn(); }
                    else { Thread.sleep(5000); continue; }
                }
                n++;
                if (n % 10 == 1) {
                    temp = readTemp();
                    if (temp >= hotLimit) { paused = true; fiOff(); Thread.sleep(5000); continue; }
                    if (pidof(pkg) != pid) { fiOff(); pid = 0; continue; }
                    String fg = foregroundPkg();
                    String cur = get("secure", "current_game_package");
                    if (!pkg.equals(fg) && !pkg.equals(cur)) { fiOff(); pid = 0; continue; }
                    if (src > 0 && !gpuValue().equals(get("global", "gpu_memc_frame_rate"))) fiOn();
                }
                if (src > 0 && !fiValue().equals(get("system", "gamecube_frame_interpolation"))) fiOn();
                Thread.sleep(500);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable ignored) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            }
        }
    }
}
