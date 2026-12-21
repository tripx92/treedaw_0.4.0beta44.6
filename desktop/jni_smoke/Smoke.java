import com.minidaw.app.Native;
public class Smoke {
    static int bad = 0;
    static void ck(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); bad++; } }
    public static void main(String[] a) throws Exception {
        System.load(a[0]);
        Native n = new Native();
        ck(n.nativeStart(false), "nativeStart");
        float[] v = new float[9]; n.nativePerf(v); ck(v[4] > 0 && v[5] >= v[4], "perf burst/buffer");
        ck(n.nativeSetBufferMode(2) >= 1024, "buffer mode safe");
        ck(n.nativeXRuns() == 0, "xruns");
        ck("-12.5 dB".equals(n.paramFormat(0, 0, 0.5f)) || n.paramFormat(0, 0, 0.5f).endsWith("dB"), "paramFormat vol: " + n.paramFormat(0, 0, 0.5f));
        ck(n.paramFormat(0, 16, 12.5f).equals("+12.5 ms"), "paramFormat delay: " + n.paramFormat(0, 16, 12.5f));
        n.nativeStop();
        System.out.println(bad == 0 ? "ALL OK" : "FAILED"); System.exit(bad);
    }
}
