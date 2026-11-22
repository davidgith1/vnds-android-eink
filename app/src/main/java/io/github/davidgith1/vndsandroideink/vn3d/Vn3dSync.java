package io.github.davidgith1.vndsandroideink.vn3d;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Syncs one game's 3DVN saves with a game-sync FTP server, the same way the 3DS / Wii U / PC
 * versions do (and in the same server folder, /3dvn): each save slot is compared by the time
 * it was saved, the player picks Pull, Push or Newest of each, and the endings / unlocks file
 * is merged both ways. Saves are stored in the shared format; replaced files keep a .bak copy
 * here and on the server. Network work: call from a background thread.
 */
public final class Vn3dSync {

    public enum Status { SAME, LOCAL_NEWER, REMOTE_NEWER, LOCAL_ONLY, REMOTE_ONLY }

    public enum Mode { PULL, PUSH, NEWEST }

    public static final class Item {
        public final int slot;
        public final Status status;
        public final long localTime, remoteTime;   // seconds, 0 = none
        final byte[] remote;

        Item(int slot, Status status, long localTime, long remoteTime, byte[] remote) {
            this.slot = slot;
            this.status = status;
            this.localTime = localTime;
            this.remoteTime = remoteTime;
            this.remote = remote;
        }
    }

    public static final class Server {
        public final String host, user, password, folder;
        public final int port;

        Server(String host, int port, String user, String password, String folder) {
            this.host = host;
            this.port = port;
            this.user = user;
            this.password = password;
            this.folder = folder;
        }
    }

    private static final String PREFS = "vn3d_sync";

    private Vn3dSync() {
    }

    public static boolean isAutoSync(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return p.getBoolean("auto", false) && !p.getString("address", "").trim().isEmpty();
    }

    public static boolean autoSyncSetting(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("auto", false);
    }

    public static void setAutoSync(Context context, boolean on) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("auto", on).apply();
    }

    /**
     * Auto sync (background, while playing): newest of each with the saved server.
     * @return a summary when saves were downloaded or uploaded, null when nothing changed.
     */
    public static String autoSync(Context context, String game) throws IOException {
        Server server = server(context, savedAddress(context));
        List<Item> items = scan(context, server, game);
        boolean any = false;
        for (Item item : items) {
            any |= item.status != Status.SAME;
        }
        String summary = apply(context, server, game, items, Mode.NEWEST);
        return any ? "Auto sync: " + summary : null;
    }

    public static String savedAddress(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("address", "");
    }

    /** "host[:port]" (default port 2121), optional login stored with it. */
    public static Server server(Context context, String address) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        p.edit().putString("address", address.trim()).apply();
        String host = address.trim();
        int port = 2121;
        int colon = host.lastIndexOf(':');
        if (colon > 0) {
            try {
                port = Integer.parseInt(host.substring(colon + 1));
            } catch (NumberFormatException e) {
                port = 2121;
            }
            host = host.substring(0, colon);
        }
        return new Server(host, port, p.getString("user", ""), p.getString("password", ""),
                p.getString("folder", "/3dvn"));
    }

    private static byte[] readFile(File file) {
        if (!file.isFile()) {
            return null;
        }
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] data = new byte[(int) file.length()];
            int got = 0;
            while (got < data.length) {
                int n = in.read(data, got, data.length - got);
                if (n < 0) {
                    break;
                }
                got += n;
            }
            return got == data.length ? data : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** Writes a file, keeping the old one as .bak. */
    private static void writeFile(File file, byte[] data) throws IOException {
        File temporary = new File(file.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(temporary)) {
            out.write(data);
        }
        File backup = new File(file.getPath() + ".bak");
        //noinspection ResultOfMethodCallIgnored
        backup.delete();
        //noinspection ResultOfMethodCallIgnored
        file.renameTo(backup);
        if (!temporary.renameTo(file)) {
            throw new IOException("can't write " + file.getName());
        }
    }

    private static long saveTime(byte[] data) {
        if (data == null || data.length < 88) {
            return 0;
        }
        return Vn3dNative.peek(Arrays.copyOf(data, 88), null);
    }

    /** Compares every slot of the game with the server. */
    public static List<Item> scan(Context context, Server server, String game) throws IOException {
        List<Item> items = new ArrayList<>();
        try (FtpClient ftp = new FtpClient(server.host, server.port, server.user, server.password)) {
            List<String> names = ftp.list(server.folder + "/saves");
            for (int slot = 1; slot <= Vn3dSaves.SLOT_COUNT; slot++) {
                String name = game + "_" + slot + ".3vsav";
                byte[] local = readFile(Vn3dSaves.slotFile(context, game, slot));
                byte[] remote = names.contains(name) ? ftp.get(server.folder + "/saves/" + name) : null;
                if (local == null && remote == null) {
                    continue;
                }
                long localTime = saveTime(local), remoteTime = saveTime(remote);
                Status status;
                if (local == null) {
                    status = Status.REMOTE_ONLY;
                } else if (remote == null) {
                    status = Status.LOCAL_ONLY;
                } else if (Arrays.equals(local, remote)) {
                    status = Status.SAME;
                } else if (localTime == remoteTime) {
                    // the same save in another byte order / with other unused bytes
                    status = Arrays.equals(Vn3dNative.portable(local), Vn3dNative.portable(remote))
                            ? Status.SAME : Status.LOCAL_NEWER;
                } else {
                    status = localTime > remoteTime ? Status.LOCAL_NEWER : Status.REMOTE_NEWER;
                }
                items.add(new Item(slot, status, localTime, remoteTime, remote));
            }
        }
        return items;
    }

    /** The choice the differences point to. */
    public static Mode suggestion(List<Item> items) {
        boolean remote = false, local = false;
        for (Item item : items) {
            remote |= item.status == Status.REMOTE_NEWER || item.status == Status.REMOTE_ONLY;
            local |= item.status == Status.LOCAL_NEWER || item.status == Status.LOCAL_ONLY;
        }
        return remote && !local ? Mode.PULL : local && !remote ? Mode.PUSH : Mode.NEWEST;
    }

    /** @return a summary for the player. */
    public static String apply(Context context, Server server, String game, List<Item> items, Mode mode)
            throws IOException {
        int pulled = 0, pushed = 0;
        boolean merged = false;
        try (FtpClient ftp = new FtpClient(server.host, server.port, server.user, server.password)) {
            ftp.mkdir(server.folder);
            ftp.mkdir(server.folder + "/saves");
            ftp.mkdir(server.folder + "/settings");
            for (Item item : items) {
                if (item.status == Status.SAME) {
                    continue;
                }
                boolean remoteWins = item.status == Status.REMOTE_NEWER || item.status == Status.REMOTE_ONLY;
                boolean pull = mode == Mode.PULL ? item.remote != null : mode == Mode.NEWEST && remoteWins;
                boolean push = mode == Mode.PUSH ? item.status != Status.REMOTE_ONLY : mode == Mode.NEWEST && !remoteWins;
                File local = Vn3dSaves.slotFile(context, game, item.slot);
                if (pull) {
                    if (saveTime(readFile(local)) != item.localTime) {
                        continue;   // saved over since the check: keep the newer local save
                    }
                    writeFile(local, Vn3dNative.portable(item.remote));
                    pulled++;
                } else if (push) {
                    byte[] data = readFile(local);
                    if (data != null) {
                        ftp.put(server.folder + "/saves/" + game + "_" + item.slot + ".3vsav", Vn3dNative.portable(data));
                        pushed++;
                    }
                }
            }
            // endings and unlocks: every flag keeps its highest value from either side
            File globals = new File(Vn3dSaves.savesDir(context), game + ".3vglobal");
            String remotePath = server.folder + "/saves/" + game + ".3vglobal";
            byte[] here = readFile(globals), there = ftp.get(remotePath);
            if (here != null || there != null) {
                byte[] both = mergeGlobals(here, there);
                if (here == null || !Arrays.equals(here, both)) {
                    writeFile(globals, both);
                    merged = true;
                }
                if (there == null || !Arrays.equals(there, both)) {
                    ftp.put(remotePath, both);
                    merged = true;
                }
            }
        }
        String summary = pulled + pushed == 0 ? "Saves were already the same"
                : "Done: " + pulled + " save(s) downloaded, " + pushed + " uploaded";
        return summary + (merged ? "; endings and unlocks merged." : ".");
    }

    static byte[] mergeGlobals(byte[] a, byte[] b) {
        Map<String, Long> values = new LinkedHashMap<>();
        for (byte[] text : new byte[][]{a, b}) {
            if (text == null) {
                continue;
            }
            for (String line : new String(text, StandardCharsets.UTF_8).split("\n")) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length == 2 && parts[0].startsWith("g_")) {
                    try {
                        long value = Long.parseLong(parts[1]);
                        Long old = values.get(parts[0]);
                        values.put(parts[0], old == null ? value : Math.max(old, value));
                    } catch (NumberFormatException e) {
                        // not a flag line
                    }
                }
            }
        }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Long> entry : values.entrySet()) {
            out.append(entry.getKey()).append(' ').append(entry.getValue()).append('\n');
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }
}
