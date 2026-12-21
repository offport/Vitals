package dev.offport.vitals;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;

/** Latest readings, the five-minute live buffer and the recorded history. */
final class Store {
    static final int CPU = 0, MEM = 1, BAT = 2, PWR = 3, BTEMP = 4, CTEMP = 5, RX = 6, TX = 7, GPU = 8, N = 9;
    static final int RT = 150;                 // live points, one every 2 s
    static final long HIST_STEP = 60_000L;     // one history point a minute
    static final long HIST_KEEP = 26L * 3600_000L;

    private static final float[][] rt = new float[N][RT];
    private static int rtCount;
    private static final ArrayList<float[]> hv = new ArrayList<>();
    private static final ArrayList<Long> ht = new ArrayList<>();
    private static long lastHist, lastLive;
    private static File file;

    // latest snapshot
    static volatile boolean rootOk, hasData;
    static volatile float cpu, gpu, cpuTemp, gpuTemp, skinTemp, battTemp, battPct, battVolt, battMa, powerW;
    static volatile boolean charging, full;
    static volatile float[] corePct = new float[0], coreGhz = new float[0];
    static volatile String load = "";
    static volatile long memTotal, memAvail, swapTotal, swapFree, rxRate, txRate, rxTotal, txTotal, mobRx, mobTx;
    static volatile long chargeFull, chargeDesign;

    static synchronized void push(float[] s, long now) {
        if (now - lastLive > 10_000L) rtCount = 0;   // the live chart only holds evenly spaced points
        lastLive = now;
        if (rtCount == RT) for (int k = 0; k < N; k++) System.arraycopy(rt[k], 1, rt[k], 0, RT - 1);
        else rtCount++;
        for (int k = 0; k < N; k++) rt[k][rtCount - 1] = s[k];
        if (now - lastHist >= HIST_STEP) {
            lastHist = now;
            hv.add(s.clone());
            ht.add(now);
            while (!ht.isEmpty() && now - ht.get(0) > HIST_KEEP) { ht.remove(0); hv.remove(0); }
            append(s, now);
        }
        hasData = true;
    }

    static synchronized float[] live(int k) {
        float[] o = new float[rtCount];
        System.arraycopy(rt[k], 0, o, 0, rtCount);
        return o;
    }

    /** History of one series since a time: {long[] times, float[] values}. */
    static synchronized Object[] hist(int k, long since) {
        int i0 = 0;
        while (i0 < ht.size() && ht.get(i0) < since) i0++;
        int n = ht.size() - i0;
        long[] t = new long[n];
        float[] v = new float[n];
        for (int i = 0; i < n; i++) { t[i] = ht.get(i0 + i); v[i] = hv.get(i0 + i)[k]; }
        return new Object[]{t, v};
    }

    static synchronized int histCount() { return ht.size(); }

    static synchronized void load(File f) {
        if (file != null) return;
        file = f;
        long now = System.currentTimeMillis();
        ArrayList<String> keep = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String l;
            while ((l = r.readLine()) != null) {
                String[] a = l.split(",");
                if (a.length != N + 1) continue;
                long t = Long.parseLong(a[0]);
                if (now - t > HIST_KEEP || t > now) continue;
                float[] s = new float[N];
                for (int k = 0; k < N; k++) s[k] = Float.parseFloat(a[k + 1]);
                ht.add(t); hv.add(s); keep.add(l);
            }
        } catch (Exception ignored) { }
        try (FileWriter w = new FileWriter(f, false)) {      // drop lines that are too old
            for (String l : keep) w.write(l + "\n");
        } catch (Exception ignored) { }
        if (!ht.isEmpty()) lastHist = ht.get(ht.size() - 1);
    }

    private static void append(float[] s, long now) {
        if (file == null) return;
        StringBuilder sb = new StringBuilder().append(now);
        for (float x : s) sb.append(',').append(Math.round(x * 100) / 100f);
        try (FileWriter w = new FileWriter(file, true)) { w.write(sb.append('\n').toString()); } catch (Exception ignored) { }
    }
}
