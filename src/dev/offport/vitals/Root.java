package dev.offport.vitals;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;

/** One long-lived root shell. Commands are written to it and read back up to a marker line. */
final class Root {
    private Process p;
    private BufferedWriter w;
    private BufferedReader r;
    private int n;

    synchronized String run(String cmd) {
        try {
            if (p == null) {
                p = new ProcessBuilder("su").redirectErrorStream(true).start();
                w = new BufferedWriter(new OutputStreamWriter(p.getOutputStream()));
                r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            }
            String mark = "__VITALS_END_" + (n++) + "__";
            w.write(cmd + "\necho\necho " + mark + "\n");
            w.flush();
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) {
                if (l.equals(mark)) return sb.toString();
                sb.append(l).append('\n');
            }
            close();
            return "";
        } catch (Exception e) {
            close();
            return "";
        }
    }

    boolean ok() {
        return run("id -u").trim().equals("0");
    }

    synchronized void close() {
        try { if (p != null) p.destroy(); } catch (Exception ignored) { }
        p = null;
    }
}
