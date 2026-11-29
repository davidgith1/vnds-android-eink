package io.github.davidgith1.vndsandroideink.vn3d;

import android.graphics.BitmapFactory;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.davidgith1.vndsandroideink.engine.VnEngine;

/**
 * Plays a 3DVN game (main.3vs, ch/*.3vs, bg/, sprites/, audio/, optional hd/) with 3DVN's own
 * script VM in C (see {@link Vn3dNative}), driving the reader through {@link
 * VnEngine.Listener} like the VNDS and NScripter engines do.
 *
 * <p>Geometry: 3DVN scripts place sprites on a 400x240 screen with the backgrounds centred
 * on it. Here the scene is the background's own size ({@link #canvasWidth} x {@link
 * #canvasHeight}, e.g. 320x240 or 427x240), so x is shifted by the centring offset. When a
 * game has {@code hd/} pictures they are used, with {@link Vn3dListener#onSpriteScaled}'s
 * density telling the host to draw them at their normal size, only sharper.
 */
public final class Vn3dEngine implements VnEngine {

    /** Host callbacks beyond {@link VnEngine.Listener}. */
    public interface Vn3dListener extends VnEngine.Listener {
        /** A sprite whose image is {@code density} times larger than its size in the scene. */
        default void onSpriteScaled(int layer, int x, int y, File imageFile, float density) {
            onSprite(layer, x, y, imageFile, SpriteTransparency.OPAQUE, 1);
        }
    }

    private static final int SCREEN_W = 400;

    private final File gameDir;
    private final String gameName;
    private final Vn3dListener listener;
    private final long handle;
    private State state = State.RUNNING;
    private boolean delaysEnabled = true;
    private final Map<String, Integer> layers = new HashMap<>();
    private final int canvasWidth, canvasHeight;
    private String[] lastMenu;

    public Vn3dEngine(File gameDir, File savesDir, String gameName, Vn3dListener listener) {
        this.gameDir = gameDir;
        this.gameName = gameName;
        this.listener = listener;
        String[] error = new String[1];
        handle = Vn3dNative.open(gameDir.getAbsolutePath(), savesDir.getAbsolutePath(), gameName, error);
        if (handle == 0) {
            throw new IllegalStateException(error[0] != null ? error[0] : "can't open the game");
        }
        int[] size = canvasSize(gameDir);
        canvasWidth = size[0];
        canvasHeight = size[1];
    }

    /** The scene size: the game's normal backgrounds' size (default 400x240). */
    public static int[] canvasSize(File gameDir) {
        File[] backgrounds = new File(gameDir, "bg").listFiles((dir, name) -> name.endsWith(".jpg") || name.endsWith(".png"));
        if (backgrounds != null) {
            Arrays.sort(backgrounds);
            for (File bg : backgrounds) {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(bg.getAbsolutePath(), options);
                if (options.outWidth > 0 && options.outHeight > 0) {
                    return new int[]{options.outWidth, options.outHeight};
                }
            }
        }
        return new int[]{SCREEN_W, 240};
    }

    public int getCanvasWidth() {
        return canvasWidth;
    }

    public int getCanvasHeight() {
        return canvasHeight;
    }

    public void close() {
        Vn3dNative.close(handle);
    }

    // ---- running -----------------------------------------------------------------------------

    @Override
    public void start() {
        run();
    }

    private void run() {
        state = State.RUNNING;
        while (true) {
            String[] e = Vn3dNative.next(handle);
            int type = Integer.parseInt(e[0]);
            switch (type) {
                case Vn3dNative.EV_SAY:
                    listener.onSpeaker(e[1]);
                    listener.onTextLine(clean(e[2]));
                    state = State.WAITING_TAP;
                    return;
                case Vn3dNative.EV_PAGE:
                    listener.onTextClear();
                    break;
                case Vn3dNative.EV_MENU:
                    lastMenu = e;
                    listener.onChoices(choices(e));
                    state = State.WAITING_CHOICE;
                    return;
                case Vn3dNative.EV_BG:
                case Vn3dNative.EV_BGLOOP:
                    listener.onBackground(background(e[4]), 0, SpriteTransparency.OPAQUE, 1);
                    break;
                case Vn3dNative.EV_SHOW:
                    showSprite(e[3], e[4], e[5]);
                    break;
                case Vn3dNative.EV_HIDE: {
                    if ("*".equals(e[3])) {   // hide *: every sprite
                        for (Integer all : layers.values()) {
                            listener.onSpriteCleared(all);
                        }
                        break;
                    }
                    Integer layer = layers.get(e[3]);
                    if (layer != null) {
                        listener.onSpriteCleared(layer);
                    }
                    break;
                }
                case Vn3dNative.EV_MUSIC:
                    listener.onMusic(e[4].isEmpty() ? null : audio(e[4]));
                    break;
                case Vn3dNative.EV_SFX:
                    if (!e[4].isEmpty() && !"stop".equals(e[4])) {
                        File sound = audio(e[4]);
                        if (sound != null) {
                            listener.onSound(sound, "loop".equals(e[5]) ? -1 : 1);
                        }
                    } else {
                        listener.onSound(null, 0);
                    }
                    break;
                case Vn3dNative.EV_WAIT: {
                    float seconds = parseFloat(e[6]);
                    if (delaysEnabled && seconds > 0) {
                        state = State.WAITING_DELAY;
                        listener.onDelay(Math.round(seconds * 60));
                        return;
                    }
                    break;
                }
                case Vn3dNative.EV_ERROR:
                    listener.onTextLine("Script error: " + e[2]);
                    state = State.FINISHED;
                    listener.onFinished();
                    return;
                case Vn3dNative.EV_END:
                    state = State.FINISHED;
                    listener.onFinished();
                    return;
                default:
                    break;   // effects, videos ... nothing to show on e-ink
            }
        }
    }

    private static List<String> choices(String[] e) {
        List<String> options = new ArrayList<>();
        for (int i = 8; i < e.length; i++) {
            options.add(clean(e[i]));
        }
        return options;
    }

    /** 3DVN's italic markup isn't shown here. */
    private static String clean(String text) {
        return text.replace("[i]", "").replace("[/i]", "");
    }

    private static float parseFloat(String text) {
        try {
            return Float.parseFloat(text);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---- assets ------------------------------------------------------------------------------

    private File picture(String folder, String name) {
        for (String root : new String[]{"hd/" + folder, folder}) {
            for (String ext : new String[]{".jpg", ".png"}) {
                File file = new File(gameDir, root + "/" + name + ext);
                if (file.isFile()) {
                    return file;
                }
            }
        }
        return null;
    }

    private File normalPicture(String folder, String name) {
        for (String ext : new String[]{".png", ".jpg"}) {
            File file = new File(gameDir, folder + "/" + name + ext);
            if (file.isFile()) {
                return file;
            }
        }
        return null;
    }

    private File background(String name) {
        if (name.isEmpty() || "black".equals(name) || "white".equals(name)) {
            return null;
        }
        return picture("bg", name);
    }

    private File audio(String name) {
        // .flac: soundtrack music in PC / Wii U packs (3DVN tries it first too)
        for (String ext : new String[]{".flac", ".ogg", ".wav"}) {
            File file = new File(gameDir, "audio/" + name + ext);
            if (file.isFile()) {
                return file;
            }
        }
        return null;
    }

    private static int[] bounds(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        return new int[]{Math.max(1, options.outWidth), Math.max(1, options.outHeight)};
    }

    private void showSprite(String name, String asset, String pos) {
        File normal = normalPicture("sprites", asset);
        File shown = picture("sprites", asset);
        if (normal == null || shown == null) {
            return;
        }
        int[] size = bounds(normal);
        float density = shown.equals(normal) ? 1f : bounds(shown)[0] / (float) size[0];
        int offset = (SCREEN_W - canvasWidth) / 2;   // where the background sits on 3DVN's screen
        int x, y;
        if ("face".equals(pos)) {
            // speaker portrait: bottom left of the scene, just above the text
            x = 2;
            y = canvasHeight - size[1];
        } else if (pos.contains(",")) {
            String[] xy = pos.split(",");
            x = parseInt(xy[0]) - offset;
            y = xy.length > 1 ? parseInt(xy[1]) : 0;
        } else {
            int center = "left".equals(pos) ? 90 : "right".equals(pos) ? 310
                    : "farleft".equals(pos) ? 40 : "farright".equals(pos) ? 360 : 200;
            x = center - size[0] / 2 - offset;
            y = canvasHeight - size[1];
        }
        Integer layer = layers.get(name);
        if (layer == null) {
            layer = layers.size() + 1;
            layers.put(name, layer);
        }
        listener.onSpriteScaled(layer, x, y, shown, density);
    }

    private static int parseInt(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---- saves -------------------------------------------------------------------------------

    /** @return null on success, else why not. */
    public String save(File file, String preview) {
        return Vn3dNative.save(handle, file.getAbsolutePath(), preview);
    }

    /**
     * Loads a save and redraws its scene (background, sprites, music) and its line or choice.
     * @return null on success, else why not.
     */
    public String load(File file) {
        String problem = Vn3dNative.load(handle, file.getAbsolutePath());
        if (problem != null) {
            return problem;
        }
        layers.clear();
        listener.onSpriteCleared(-1);
        String[] scene = Vn3dNative.scene(handle);
        listener.onBackground(background(scene[0]), 0, SpriteTransparency.OPAQUE, 1);
        listener.onMusic(scene[1].isEmpty() ? null : audio(scene[1]));
        for (int i = 2; i + 2 < scene.length; i += 3) {
            showSprite(scene[i], scene[i + 1], scene[i + 2]);
        }
        String[] e = Vn3dNative.current(handle);
        listener.onTextClear();
        if (Integer.parseInt(e[0]) == Vn3dNative.EV_MENU) {
            lastMenu = e;
            listener.onChoices(choices(e));
            state = State.WAITING_CHOICE;
        } else {
            listener.onSpeaker(e[1]);
            listener.onTextLine(clean(e[2]));
            state = State.WAITING_TAP;
        }
        return null;
    }

    /** After a sync merged the endings / unlocks file: combine it with this game's flags. */
    public void reloadGlobals() {
        Vn3dNative.reloadGlobals(handle);
    }

    /** Oldest first: {speaker, text} pairs of the last 40 lines. */
    public List<String[]> backlog() {
        String[] items = Vn3dNative.backlog(handle);
        List<String[]> result = new ArrayList<>();
        for (int i = 0; i + 1 < items.length; i += 2) {
            result.add(new String[]{items[i], clean(items[i + 1])});
        }
        return result;
    }

    // ---- VnEngine ----------------------------------------------------------------------------

    @Override
    public void setDelaysEnabled(boolean enabled) {
        delaysEnabled = enabled;
    }

    @Override
    public State getState() {
        return state;
    }

    @Override
    public String getCurrentFile() {
        String script = Vn3dNative.script(handle);
        return script.isEmpty() ? "main.3vs" : script + ".3vs";
    }

    @Override
    public int getPc() {
        return Vn3dNative.pc(handle);
    }

    @Override
    public Map<String, String> getVariablesSnapshot() {
        return Collections.emptyMap();
    }

    @Override
    public Map<String, String> getGlobalsSnapshot() {
        return Collections.emptyMap();
    }

    @Override
    public void setVariable(String name, String value) {
    }

    @Override
    public void setGlobal(String name, String value) {
    }

    @Override
    public boolean isPageEndPending() {
        return false;
    }

    @Override
    public void restoreState(String file, int savedPc, Map<String, String> vars) {
        // 3DVN saves are restored with load(File)
    }

    @Override
    public void resumeFromTap() {
        if (state == State.WAITING_TAP) {
            run();
        }
    }

    @Override
    public void resumeFromDelay() {
        if (state == State.WAITING_DELAY) {
            run();
        }
    }

    @Override
    public void pauseForHostTiming() {
    }

    @Override
    public void choose(int zeroBasedIndex) {
        if (state != State.WAITING_CHOICE) {
            return;
        }
        if (Vn3dNative.choose(handle, zeroBasedIndex)) {
            lastMenu = null;
            run();
        }
    }

    @Override
    public boolean reshowLastChoiceMenu() {
        if (state == State.WAITING_CHOICE && lastMenu != null) {
            listener.onChoices(choices(lastMenu));
            return true;
        }
        return false;
    }

    public String getGameName() {
        return gameName;
    }
}
