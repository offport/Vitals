package dev.offport.vitals;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.TrafficStats;
import android.os.BatteryManager;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;

/** Background service: reads the figures every 2 s while the app is open, once a minute otherwise. */
public class Sampler extends Service {
    static volatile boolean uiVisible;
    private static volatile boolean running;
    private final Root root = new Root();
    private String cmd;
    private int nCpuZones;
    private boolean hasGpuZone, hasSkinZone;
    private long[][] prev;
    private long prevRx = -1, prevTx = -1, prevT;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_MIN));
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "rec")
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("Vitals is recording")
                .setContentText("One reading a minute for the history charts")
                .setContentIntent(pi).setOngoing(true).build();
        startForeground(1, n, 0x40000000 /* special use */);
        if (running) return;
        running = true;
        Store.load(new File(getFilesDir(), "history.csv"));
        Thread t = new Thread(this::loop, "vitals-sampler");
        t.setDaemon(true);
        t.start();
    }

    @Override public int onStartCommand(Intent i, int f, int id) { return START_STICKY; }

    private void loop() {
        long lastSlow = 0;
        while (true) {
            try {
                long now = System.currentTimeMillis();
                if (uiVisible || now - lastSlow >= Store.HIST_STEP - 500) {
                    if (!uiVisible) lastSlow = now;
                    sample(now);
                }
                Thread.sleep(uiVisible ? 2000 : 5000);
            } catch (Throwable e) {
                try { Thread.sleep(5000); } catch (InterruptedException ignored) { }
            }
        }
    }

    private void prepare() {
        Store.rootOk = root.ok();
        ArrayList<String> zones = new ArrayList<>();
        String gpu = null, skin = null;
        for (String l : root.run("for z in /sys/class/thermal/thermal_zone*; do echo \"${z##*zone} $(cat $z/type 2>/dev/null)\"; done").split("\n")) {
            String[] a = l.trim().split(" ");
            if (a.length != 2) continue;
            if (a[1].startsWith("cpu-") && a[1].endsWith("-usr")) zones.add(a[0]);
            else if (a[1].equals("gpuss-0-usr")) gpu = a[0];
            else if (skin == null && (a[1].contains("quiet") || a[1].contains("skin") || a[1].startsWith("xo-therm"))) skin = a[0];
        }
        nCpuZones = zones.size();
        hasGpuZone = gpu != null;
        hasSkinZone = skin != null;
        if (gpu != null) zones.add(gpu);
        if (skin != null) zones.add(skin);
        StringBuilder z = new StringBuilder();
        for (String id : zones) z.append(" /sys/class/thermal/thermal_zone").append(id).append("/temp");
        cmd = "grep '^cpu' /proc/stat; echo ---; cat /sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_cur_freq 2>/dev/null; echo ---;"
                + " cat /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage 2>/dev/null; echo ---; cat /proc/loadavg; echo ---;"
                + (zones.isEmpty() ? "" : " cat" + z + " 2>/dev/null;") + " echo ---";
        String[] c = root.run("cat /sys/class/power_supply/battery/charge_full /sys/class/power_supply/battery/charge_full_design 2>/dev/null").trim().split("\n");
        if (c.length == 2) {
            try { Store.chargeFull = Long.parseLong(c[0].trim()); Store.chargeDesign = Long.parseLong(c[1].trim()); } catch (Exception ignored) { }
        }
    }

    private static float temp(String s) {
        float v = Float.parseFloat(s.trim());
        return v > 1000 ? v / 1000f : v;
    }

    private void sample(long now) throws Exception {
        if (cmd == null || !Store.rootOk) prepare();
        float[] s = new float[Store.N];

        String[] sec = root.run(cmd).split("---\n", -1);
        if (sec.length >= 5) {
            // CPU use from the change in /proc/stat counters
            String[] lines = sec[0].trim().split("\n");
            long[][] cur = new long[lines.length][2];
            float[] pct = new float[Math.max(0, lines.length - 1)];
            for (int i = 0; i < lines.length; i++) {
                String[] a = lines[i].trim().split("\\s+");
                long total = 0;
                for (int j = 1; j <= 8 && j < a.length; j++) total += Long.parseLong(a[j]);
                cur[i][0] = total;
                cur[i][1] = a.length > 5 ? Long.parseLong(a[4]) + Long.parseLong(a[5]) : 0;
                if (prev != null && prev.length == cur.length) {
                    long dt = cur[i][0] - prev[i][0], di = cur[i][1] - prev[i][1];
                    float p = dt > 0 ? 100f * (dt - di) / dt : 0;
                    p = Math.max(0, Math.min(100, p));
                    if (i == 0) Store.cpu = p; else pct[i - 1] = p;
                }
            }
            prev = cur;
            Store.corePct = pct;
            String[] fr = sec[1].trim().split("\n");
            float[] ghz = new float[fr.length];
            for (int i = 0; i < fr.length; i++) { try { ghz[i] = Long.parseLong(fr[i].trim()) / 1e6f; } catch (Exception e) { ghz[i] = 0; } }
            Store.coreGhz = ghz;
            try { Store.gpu = Float.parseFloat(sec[2].trim().split(" ")[0]); } catch (Exception e) { Store.gpu = 0; }
            String[] la = sec[3].trim().split(" ");
            Store.load = la.length >= 3 ? la[0] + "  " + la[1] + "  " + la[2] : "";
            String[] tz = sec[4].trim().split("\n");
            float mx = 0;
            for (int i = 0; i < nCpuZones && i < tz.length; i++) { try { mx = Math.max(mx, temp(tz[i])); } catch (Exception ignored) { } }
            Store.cpuTemp = mx;
            int i = nCpuZones;
            if (hasGpuZone && i < tz.length) { try { Store.gpuTemp = temp(tz[i]); } catch (Exception ignored) { } i++; }
            if (hasSkinZone && i < tz.length) { try { Store.skinTemp = temp(tz[i]); } catch (Exception ignored) { } }
        } else {
            Store.rootOk = false;
        }

        // memory
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String l;
            while ((l = r.readLine()) != null) {
                String[] a = l.split("\\s+");
                if (a.length < 2) continue;
                long kb = Long.parseLong(a[1]);
                switch (a[0]) {
                    case "MemTotal:": Store.memTotal = kb; break;
                    case "MemAvailable:": Store.memAvail = kb; break;
                    case "SwapTotal:": Store.swapTotal = kb; break;
                    case "SwapFree:": Store.swapFree = kb; break;
                }
            }
        } catch (Exception ignored) { }

        // battery
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
            Store.battPct = 100f * level / Math.max(1, scale);
            Store.battTemp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            Store.battVolt = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1000f;
            Store.charging = st == BatteryManager.BATTERY_STATUS_CHARGING;
            Store.full = st == BatteryManager.BATTERY_STATUS_FULL;
        }
        BatteryManager bm = getSystemService(BatteryManager.class);
        float ma = Math.abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)) / 1000f;
        if (ma > 20000) ma /= 1000f;                        // some gauges report nA
        Store.battMa = ma;
        float w = ma / 1000f * Store.battVolt;
        Store.powerW = (Store.charging || Store.full) ? -w : w;   // negative while charging

        // network
        long rx = TrafficStats.getTotalRxBytes(), tx = TrafficStats.getTotalTxBytes();
        if (prevRx >= 0 && now > prevT) {
            Store.rxRate = Math.max(0, (rx - prevRx) * 1000 / (now - prevT));
            Store.txRate = Math.max(0, (tx - prevTx) * 1000 / (now - prevT));
        }
        prevRx = rx; prevTx = tx; prevT = now;
        Store.rxTotal = rx; Store.txTotal = tx;
        Store.mobRx = TrafficStats.getMobileRxBytes(); Store.mobTx = TrafficStats.getMobileTxBytes();

        s[Store.CPU] = Store.cpu;
        s[Store.MEM] = Store.memTotal > 0 ? 100f * (Store.memTotal - Store.memAvail) / Store.memTotal : 0;
        s[Store.BAT] = Store.battPct;
        s[Store.PWR] = Store.powerW;
        s[Store.BTEMP] = Store.battTemp;
        s[Store.CTEMP] = Store.cpuTemp;
        s[Store.RX] = Store.rxRate;
        s[Store.TX] = Store.txRate;
        s[Store.GPU] = Store.gpu;
        Store.push(s, now);
    }
}
