package dev.cadviewer.app.dwg

/** JNI bridge to the bundled LibreDWG build: converts a DWG file into ASCII DXF. */
object DwgNative {
    val available: Boolean = try {
        System.loadLibrary("dwgjni"); true
    } catch (t: Throwable) {
        false
    }

    @JvmStatic
    external fun dwgToDxf(inPath: String, outPath: String): Int
}
