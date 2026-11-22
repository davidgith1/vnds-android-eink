package io.github.davidgith1.vndsandroideink.vn3d;

/**
 * JNI bridge to 3DVN's script VM and save format (app/src/main/cpp). One handle per running
 * game; not thread-safe (call from one thread).
 */
public final class Vn3dNative {
    static {
        System.loadLibrary("vn3d");
    }

    private Vn3dNative() {
    }

    /** Event types (3DVN's GsEventType). */
    public static final int EV_END = 0, EV_SAY = 1, EV_MENU = 2, EV_BG = 3, EV_SHOW = 4, EV_HIDE = 5,
            EV_MUSIC = 6, EV_SFX = 7, EV_WAIT = 8, EV_ERROR = 9, EV_VIDEO = 10, EV_BGLOOP = 11,
            EV_WAITBG = 12, EV_PAGE = 13, EV_EFFECT = 14, EV_SCRIPT = 15, EV_GALLERY = 16;

    /** @return a handle, or 0 with the reason in error[0]. */
    public static native long open(String gameDir, String savesDir, String name, String[] error);

    public static native void close(long handle);

    /** Next event: {type, speaker, text, name, asset, pos, seconds, color, choices...}. */
    public static native String[] next(long handle);

    /** The current event (e.g. right after a load), same layout as {@link #next}. */
    public static native String[] current(long handle);

    public static native boolean choose(long handle, int index);

    /** {bg, music, then name, asset, pos for each sprite on screen}. */
    public static native String[] scene(long handle);

    /** Oldest first: speaker, text, speaker, text, ... */
    public static native String[] backlog(long handle);

    public static native String variable(long handle, String name);

    public static native String script(long handle);

    /** Combines a re-read globals file (after a sync) with the running game's flags. */
    public static native void reloadGlobals(long handle);

    public static native int pc(long handle);

    /** @return null on success, else why not. */
    public static native String save(long handle, String path, String preview);

    /** @return null on success, else why not. */
    public static native String load(long handle, String path);

    /** @return when a save was made (seconds), 0 if the bytes are not a save; preview in out[0]. */
    public static native long peek(byte[] header, String[] previewOut);

    /** A sound file (Ogg Vorbis, or WAV incl. MS-ADPCM) decoded to interleaved 16-bit PCM, with
     * {rate, channels} in info[0..1]; null if it can't be decoded. */
    public static native short[] decode(String path, int[] info);

    /** A save in the shared format every 3DVN version reads (older Wii U saves converted). */
    public static native byte[] portable(byte[] data);
}
