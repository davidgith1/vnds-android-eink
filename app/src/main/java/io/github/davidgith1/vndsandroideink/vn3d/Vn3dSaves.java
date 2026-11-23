package io.github.davidgith1.vndsandroideink.vn3d;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import io.github.davidgith1.vndsandroideink.SaveManager;

/**
 * 3DVN saves on this device: the same files the 3DS / Wii U / PC versions use,
 * {@code <game>_<slot>.3vsav} (slots 1..{@link #SLOT_COUNT}) plus {@code <game>.3vglobal}
 * (endings and unlocks), all in one folder so they can be synced with a game-sync server.
 * The reader's automatic resume point is a separate hidden file the sync leaves alone.
 */
public final class Vn3dSaves {
    /** As on the consoles. */
    public static final int SLOT_COUNT = 15;

    private Vn3dSaves() {
    }

    public static File savesDir(Context context) {
        File dir = new File(context.getFilesDir(), "3dvn/saves");
        dir.mkdirs();
        return dir;
    }

    public static File settingsDir(Context context) {
        File dir = new File(context.getFilesDir(), "3dvn/settings");
        dir.mkdirs();
        return dir;
    }

    public static File slotFile(Context context, String game, int slot) {
        if (slot == SaveManager.SLOT_RESUME) {
            // <game>_resume.3vsav, the same file as on the 3DS / Wii U / PC (and synced);
            // earlier versions kept a hidden ".<game>.resume.3vsav": moved over once
            File shared = new File(savesDir(context), game + "_resume.3vsav");
            File old = new File(savesDir(context), "." + game + ".resume.3vsav");
            if (old.isFile() && !shared.exists()) {
                //noinspection ResultOfMethodCallIgnored
                old.renameTo(shared);
            }
            return shared;
        }
        return new File(savesDir(context), game + "_" + slot + ".3vsav");
    }

    /** When the slot was saved (milliseconds) and its preview, or null if empty / not a save. */
    public static SaveManager.SlotInfo slotInfo(Context context, String game, int slot) {
        File file = slotFile(context, game, slot);
        if (!file.isFile()) {
            return new SaveManager.SlotInfo(slot, false, "", 0);
        }
        byte[] header = new byte[88];
        try (FileInputStream in = new FileInputStream(file)) {
            int got = 0;
            while (got < header.length) {
                int n = in.read(header, got, header.length - got);
                if (n < 0) {
                    break;
                }
                got += n;
            }
        } catch (IOException e) {
            return new SaveManager.SlotInfo(slot, false, "", 0);
        }
        String[] preview = new String[1];
        long seconds = Vn3dNative.peek(header, preview);
        if (seconds == 0) {
            return new SaveManager.SlotInfo(slot, false, "", 0);
        }
        return new SaveManager.SlotInfo(slot, true, preview[0] != null ? preview[0] : "", seconds * 1000L);
    }

    public static List<SaveManager.SlotInfo> listSlots(Context context, String game) {
        List<SaveManager.SlotInfo> result = new ArrayList<>();
        for (int slot = 1; slot <= SLOT_COUNT; slot++) {
            result.add(slotInfo(context, game, slot));
        }
        return result;
    }

    public static boolean hasResume(Context context, String game) {
        return slotFile(context, game, SaveManager.SLOT_RESUME).isFile();
    }

    public static SaveManager.SlotInfo resumeSlotInfo(Context context, String game) {
        return slotInfo(context, game, SaveManager.SLOT_RESUME);
    }

    public static void clearResume(Context context, String game) {
        //noinspection ResultOfMethodCallIgnored
        slotFile(context, game, SaveManager.SLOT_RESUME).delete();
    }
}
