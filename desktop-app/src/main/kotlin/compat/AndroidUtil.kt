package android.util

object Log {
    @JvmStatic fun e(tag: String, msg: String, tr: Throwable? = null): Int { System.err.println("E/$tag: $msg"); tr?.printStackTrace(); return 0 }
    @JvmStatic fun getStackTraceString(t: Throwable): String = java.io.StringWriter().also { t.printStackTrace(java.io.PrintWriter(it)) }.toString()
}
object Base64 {
    const val DEFAULT = 0; const val NO_WRAP = 2
    @JvmStatic fun encodeToString(b: ByteArray, flags: Int): String = if (flags and NO_WRAP != 0) java.util.Base64.getEncoder().encodeToString(b) else java.util.Base64.getMimeEncoder().encodeToString(b)
    @JvmStatic fun decode(s: String, flags: Int): ByteArray = java.util.Base64.getMimeDecoder().decode(s)
}
