package dev.offport.vitals;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.os.StatFs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns the stored readings and a few root look-ups into JSON for the page. */
final class Queries {
    private static final String[] KEYS = {"cpu", "mem", "bat", "pwr", "btemp", "ctemp", "rx", "tx", "gpu"};
    private final Context ctx;
    private final PackageManager pm;
    private final Root root = new Root();

    Queries(Context c) { ctx = c; pm = c.getPackageManager(); }

    void close() { root.close(); }

    private static JSONArray arr(float[] v) throws Exception {
        JSONArray a = new JSONArray();
        for (float x : v) a.put(Math.round(x * 100) / 100.0);
        return a;
    }

    String snapshot() {
        try {
            JSONObject o = new JSONObject();
            o.put("ready", Store.hasData).put("root", Store.rootOk).put("hist", Store.histCount());
            o.put("cpu", Store.cpu).put("gpu", Store.gpu).put("load", Store.load);
            o.put("cpuTemp", Store.cpuTemp).put("gpuTemp", Store.gpuTemp).put("skinTemp", Store.skinTemp);
            JSONArray cores = new JSONArray();
            float[] p = Store.corePct, g = Store.coreGhz;
            for (int i = 0; i < Math.max(p.length, g.length); i++)
                cores.put(new JSONObject().put("p", i < p.length ? Math.round(p[i]) : 0).put("g", i < g.length ? Math.round(g[i] * 10) / 10.0 : 0));
            o.put("cores", cores);
            o.put("mem", new JSONObject().put("total", Store.memTotal).put("avail", Store.memAvail)
                    .put("swapTotal", Store.swapTotal).put("swapFree", Store.swapFree));
            try {
                StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
                o.put("storage", new JSONObject().put("free", fs.getAvailableBytes()).put("total", fs.getTotalBytes()));
            } catch (Exception ignored) { }
            o.put("bat", new JSONObject().put("pct", Store.battPct).put("volt", Store.battVolt).put("ma", Store.battMa)
                    .put("w", Store.powerW).put("temp", Store.battTemp).put("charging", Store.charging).put("full", Store.full)
                    .put("chargeFull", Store.chargeFull).put("chargeDesign", Store.chargeDesign));
            o.put("net", new JSONObject().put("rx", Store.rxRate).put("tx", Store.txRate).put("rxTotal", Store.rxTotal)
                    .put("txTotal", Store.txTotal).put("mobile", Math.max(0, Store.mobRx) + Math.max(0, Store.mobTx)));
            JSONObject live = new JSONObject();
            for (int k = 0; k < Store.N; k++) live.put(KEYS[k], arr(Store.live(k)));
            o.put("live", live);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    String history(long window) {
        try {
            long since = System.currentTimeMillis() - window;
            JSONObject o = new JSONObject();
            for (int k = 0; k < Store.N; k++) {
                Object[] h = Store.hist(k, since);
                if (k == 0) {
                    JSONArray t = new JSONArray();
                    for (long x : (long[]) h[0]) t.put(x);
                    o.put("t", t);
                }
                o.put(KEYS[k], arr((float[]) h[1]));
            }
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private String appName(String pkgOrProc) {
        String pkg = pkgOrProc;
        int c = pkg.indexOf(':');
        if (c > 0) pkg = pkg.substring(0, c);
        try { return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); } catch (Exception e) { return pkgOrProc; }
    }

    private String owner(int uid) {
        if (uid == 0) return "root";
        if (uid == 1000) return "Android system";
        if (uid == 1001) return "Phone and mobile network system";
        if (uid == 2000) return "shell";
        if (uid < 10000) { String n0 = pm.getNameForUid(uid); return n0 != null && n0.contains("networkstack") ? "Android network system" : "Android system part"; }
        String[] pk = pm.getPackagesForUid(uid);
        if (pk != null && pk.length > 0) return appName(pk[0]) + (pk.length > 1 ? " and " + (pk.length - 1) + " more" : "");
        String n = pm.getNameForUid(uid);
        return n != null ? n : "user " + uid;
    }

    String topCpu() {
        try {
            String out = root.run("top -b -n 2 -d 1 -m 9 -o PID,%CPU,RES,NAME");
            int at = out.lastIndexOf("PID");
            JSONArray rows = new JSONArray();
            if (at >= 0) for (String ln : out.substring(at).split("\n")) {
                String[] a = ln.trim().split("\\s+", 4);
                if (a.length == 4 && !a[0].equals("PID") && !a[3].equals("top") && rows.length() < 8)
                    rows.put(new JSONObject().put("name", appName(a[3])).put("value", a[1] + "%"));
            }
            return rows.toString();
        } catch (Exception e) { return "[]"; }
    }

    String topMem() {
        try {
            String out = root.run("ps -A -o RSS,NAME -k -RSS | head -11");
            JSONArray rows = new JSONArray();
            for (String ln : out.split("\n")) {
                String[] a = ln.trim().split("\\s+", 2);
                if (a.length == 2 && a[0].matches("\\d+"))
                    rows.put(new JSONObject().put("name", appName(a[1])).put("value", String.format(Locale.US, "%.0f MB", Long.parseLong(a[0]) / 1024f)));
            }
            return rows.toString();
        } catch (Exception e) { return "[]"; }
    }

    String apps() {
        try {
            String out = root.run("dumpsys batterystats --charged | grep -E '^  UID |Computed drain|^  Time on battery:' | head -150");
            JSONObject o = new JSONObject();
            JSONArray list = new JSONArray();
            Pattern pu = Pattern.compile("^\\s+UID (\\S+): ([0-9.]+)");
            String time = "";
            for (String ln : out.split("\n")) {
                Matcher m = pu.matcher(ln);
                if (m.find()) {
                    String u = m.group(1);
                    int uid = -1;
                    if (u.matches("\\d+")) uid = Integer.parseInt(u);
                    else if (u.matches("u0a\\d+")) uid = 10000 + Integer.parseInt(u.substring(3));
                    list.put(new JSONObject().put("name", uid >= 0 ? owner(uid).replace("root", "Core system (root)") : u)
                            .put("mah", Double.parseDouble(m.group(2))));
                } else if (ln.contains("Computed drain")) {
                    Matcher a = Pattern.compile("Capacity: ([0-9.]+), Computed drain: ([0-9.]+)").matcher(ln);
                    if (a.find()) o.put("cap", Double.parseDouble(a.group(1))).put("drain", Double.parseDouble(a.group(2)));
                } else if (ln.contains("Time on battery:")) {
                    String x = ln.substring(ln.indexOf(':') + 1).trim();
                    int par = x.indexOf('(');
                    if (par > 0) x = x.substring(0, par).trim();
                    time = x.replaceAll("\\s*\\d+ms", "");
                }
            }
            return o.put("time", time).put("apps", list).toString();
        } catch (Exception e) { return "{\"apps\":[]}"; }
    }

    private static String portName(int port) {
        switch (port) {
            case 21: return "FTP";
            case 22: case 8022: case 2222: return "SSH";
            case 23: return "Telnet";
            case 53: return "DNS";
            case 5353: return "Local name discovery";
            case 67: case 68: case 546: case 547: return "Address assignment (DHCP)";
            case 80: case 8080: case 8000: return "Web server";
            case 443: case 8443: return "Web server (secure)";
            case 445: case 139: return "File sharing (SMB)";
            case 1900: return "Device discovery (UPnP)";
            case 3306: return "MySQL database";
            case 4444: return "Metasploit handler";
            case 5037: return "adb (this phone only)";
            case 5432: return "PostgreSQL database";
            case 5555: return "adb over the network";
            case 5900: case 5901: case 5902: return "Remote desktop (VNC)";
            case 9050: return "Tor";
            default: return "";
        }
    }

    String services() {
        final String cmd = "ss -H -tulnp 2>/dev/null | while read p st rq sq local peer rest; do"
                + " pid=; case \"$rest\" in *pid=*) pid=${rest#*pid=}; pid=${pid%%[!0-9]*};; esac; c=; u=;"
                + " case \" $seen \" in *\" $pid \"*) pid2=;; *) pid2=$pid; seen=\"$seen $pid\";; esac;"   // look each program up once
                + " if [ -n \"$pid2\" ]; then c=$(tr '\\0' ' ' < /proc/$pid/cmdline 2>/dev/null | cut -c1-120); u=$(stat -c %u /proc/$pid 2>/dev/null); fi;"
                + " echo \"S|$p|$local|$pid|$u|$c\"; done;"
                + " echo \"I|$(ip -4 -o addr show wlan0 2>/dev/null | sed -n 's/.*inet \\([0-9.]*\\).*/\\1/p' | head -1)\";"
                + " echo \"E|$(getenforce 2>/dev/null)\"; echo \"A|$(settings get global adb_enabled 2>/dev/null)\";"
                + " echo \"K|$(grep -c nhsystem /proc/mounts)\"";
        try {
            String out = root.run(cmd);
            JSONObject o = new JSONObject();
            LinkedHashMap<String, JSONObject> open = new LinkedHashMap<>(), local = new LinkedHashMap<>();
            java.util.HashMap<String, String[]> seen = new java.util.HashMap<>();
            for (String ln : out.split("\n")) {
                String[] a = ln.split("\\|", 6);
                if (a.length < 2) continue;
                if (a[0].equals("S") && a.length == 6) {
                    if (a[4].trim().isEmpty() && seen.containsKey(a[3])) { a[4] = seen.get(a[3])[0]; a[5] = seen.get(a[3])[1]; }
                    else seen.put(a[3], new String[]{a[4], a[5]});
                }
                String v = a[1].trim();
                if (a[0].equals("I")) o.put("ip", v);
                else if (a[0].equals("E")) o.put("selinux", v);
                else if (a[0].equals("A")) o.put("adb", v.equals("1") ? "On" : v.equals("0") ? "Off" : "");
                else if (a[0].equals("K")) o.put("kali", v.equals("0") ? "Not started" : v.matches("\\d+") ? "Started" : "");
                else if (a[0].equals("S") && a.length == 6) {
                    int cut = a[2].lastIndexOf(':');
                    if (cut < 0) continue;
                    String addr = a[2].substring(0, cut);
                    int pc = addr.indexOf('%');
                    if (pc > 0) addr = addr.substring(0, pc);
                    int port;
                    try { port = Integer.parseInt(a[2].substring(cut + 1)); } catch (Exception e) { continue; }
                    boolean lo = addr.startsWith("127.") || addr.equals("[::1]") || addr.equals("::1");
                    boolean any = addr.equals("0.0.0.0") || addr.equals("*") || addr.equals("[::]") || addr.equals("::");
                    String first = a[5].trim().isEmpty() ? "" : a[5].trim().split(" ")[0];
                    String shortName = first.contains("/") ? first.substring(first.lastIndexOf('/') + 1) : first;
                    String program = shortName.isEmpty() ? "unknown program" : appName(shortName);
                    String who = "";
                    try { who = owner(Integer.parseInt(a[4].trim())); } catch (Exception ignored) { }
                    if (who.equals(program)) who = "";
                    LinkedHashMap<String, JSONObject> map = lo ? local : open;
                    boolean udp = a[1].equals("udp");
                    String key = udp ? "udp|" + a[3] : "tcp" + port + "|" + a[3];
                    JSONObject row = map.get(key);
                    String where = lo ? "" : any ? "all addresses" : addr;
                    if (row == null) {
                        row = new JSONObject().put("proto", udp ? "UDP" : "TCP").put("ports", new JSONArray().put(port))
                                .put("kind", portName(port)).put("program", program).put("owner", who).put("where", where);
                        map.put(key, row);
                    } else if (udp) {
                        row.getJSONArray("ports").put(port);
                        row.put("kind", "");
                    } else if (!where.isEmpty() && !row.getString("where").contains(where)) {
                        row.put("where", row.getString("where").isEmpty() ? where : row.getString("where") + ", " + where);
                    }
                }
            }
            JSONArray oa = new JSONArray(), la = new JSONArray();
            for (int pass = 0; pass < 2; pass++) {          // TCP services first, then the UDP groups
                for (JSONObject r : open.values()) if (r.getString("proto").equals("UDP") == (pass == 1)) oa.put(r);
                for (JSONObject r : local.values()) if (r.getString("proto").equals("UDP") == (pass == 1)) la.put(r);
            }
            return o.put("open", oa).put("local", la).toString();
        } catch (Exception e) { return "{\"open\":[],\"local\":[]}"; }
    }
}
