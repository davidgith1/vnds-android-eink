package io.github.davidgith1.vndsandroideink.vn3d;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A small FTP client (passive mode, binary) for save sync with a game-sync server
 * (3DVN-wiiu's sync-server/). Every network wait has a timeout. Not thread-safe; use it from
 * one background thread.
 */
public final class FtpClient implements Closeable {
    private static final int TIMEOUT_MS = 8000;
    private static final int MAX_FILE = 4 << 20;
    private static final Pattern PASV = Pattern.compile("\\((\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)\\)");

    private final String host;
    private final Socket control;
    private final BufferedReader in;
    private final OutputStream out;
    private String lastReply = "";

    public FtpClient(String host, int port, String user, String password) throws IOException {
        this.host = host;
        control = new Socket();
        control.connect(new InetSocketAddress(host, port), TIMEOUT_MS);
        control.setSoTimeout(TIMEOUT_MS);
        in = new BufferedReader(new InputStreamReader(control.getInputStream(), StandardCharsets.UTF_8));
        out = control.getOutputStream();
        if (reply() != 220) {
            close();
            throw new IOException("not an FTP server");
        }
        int code = command("USER " + (user == null || user.isEmpty() ? "anonymous" : user));
        if (code == 331) {
            code = command("PASS " + (password == null || password.isEmpty() ? "3dvn@" : password));
        }
        if (code != 230) {
            close();
            throw new IOException("login refused (" + code + ")");
        }
        if (command("TYPE I") != 200) {
            close();
            throw new IOException("binary mode refused");
        }
    }

    private int reply() throws IOException {
        String line = in.readLine();
        if (line == null || line.length() < 3) {
            throw new IOException("the server closed the connection");
        }
        int code = Integer.parseInt(line.substring(0, 3));
        if (line.length() > 3 && line.charAt(3) == '-') {   // multi-line reply
            String end = line.substring(0, 3) + " ";
            while ((line = in.readLine()) != null && !line.startsWith(end)) {
                // skip
            }
        }
        lastReply = line != null ? line : "";
        return code;
    }

    private int command(String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        return reply();
    }

    /** Passive data connection, to the control connection's host (works behind NAT too). */
    private Socket openData() throws IOException {
        if (command("PASV") != 227) {
            throw new IOException("passive mode refused");
        }
        Matcher m = PASV.matcher(lastReply);
        if (!m.find()) {
            throw new IOException("odd passive reply");
        }
        int port = Integer.parseInt(m.group(5)) * 256 + Integer.parseInt(m.group(6));
        Socket data = new Socket();
        data.connect(new InetSocketAddress(host, port), TIMEOUT_MS);
        data.setSoTimeout(TIMEOUT_MS);
        return data;
    }

    private static byte[] readAll(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int n;
        while ((n = stream.read(chunk)) > 0) {
            buffer.write(chunk, 0, n);
            if (buffer.size() > MAX_FILE) {
                throw new IOException("file too large");
            }
        }
        return buffer.toByteArray();
    }

    /** Names in a folder; a missing folder lists as empty. */
    public List<String> list(String folder) throws IOException {
        try (Socket data = openData()) {
            int code = command("NLST " + folder);
            if (code == 550 || code == 450) {
                return new ArrayList<>();
            }
            if (code != 150 && code != 125) {
                throw new IOException("can't list " + folder + " (" + code + ")");
            }
            byte[] bytes = readAll(data.getInputStream());
            data.close();
            int done = reply();
            if (done != 226 && done != 250) {
                throw new IOException("listing failed (" + done + ")");
            }
            List<String> names = new ArrayList<>();
            for (String line : new String(bytes, StandardCharsets.UTF_8).split("\r?\n")) {
                String name = line.substring(line.lastIndexOf('/') + 1).trim();
                if (!name.isEmpty()) {
                    names.add(name);
                }
            }
            return names;
        }
    }

    /** A whole file, or null if it doesn't exist. */
    public byte[] get(String path) throws IOException {
        try (Socket data = openData()) {
            int code = command("RETR " + path);
            if (code == 550) {
                return null;
            }
            if (code != 150 && code != 125) {
                throw new IOException("can't download " + path + " (" + code + ")");
            }
            byte[] bytes = readAll(data.getInputStream());
            data.close();
            int done = reply();
            if (done != 226 && done != 250) {
                throw new IOException("download of " + path + " failed (" + done + ")");
            }
            return bytes;
        }
    }

    private void store(String path, byte[] bytes) throws IOException {
        try (Socket data = openData()) {
            int code = command("STOR " + path);
            if (code != 150 && code != 125) {
                throw new IOException("can't upload " + path + " (" + code + ")");
            }
            data.getOutputStream().write(bytes);
            data.getOutputStream().flush();
            data.close();
            int done = reply();
            if (done != 226 && done != 250) {
                throw new IOException("upload of " + path + " failed (" + done + ")");
            }
        }
    }

    /** Uploads to PATH.new, reads it back, keeps the old PATH as PATH.bak, then renames. */
    public void put(String path, byte[] bytes) throws IOException {
        String temporary = path + ".new", backup = path + ".bak";
        store(temporary, bytes);
        byte[] check = get(temporary);
        if (check == null || !Arrays.equals(check, bytes)) {
            throw new IOException("upload of " + path + " came out different");
        }
        if (command("RNFR " + path) == 350) {
            command("DELE " + backup);
            command("RNFR " + path);
            if (command("RNTO " + backup) != 250) {
                command("DELE " + path);
            }
        }
        if (command("RNFR " + temporary) != 350 || command("RNTO " + path) != 250) {
            throw new IOException("can't put " + path + " in place");
        }
    }

    /** Moves PATH out of the way, to PATH.bak (so it can still be recovered). */
    public void retire(String path) throws IOException {
        if (command("RNFR " + path) != 350) {
            return;   // not there
        }
        command("DELE " + path + ".bak");
        command("RNFR " + path);
        command("RNTO " + path + ".bak");
    }

    public void mkdir(String folder) throws IOException {
        command("MKD " + folder);
    }

    @Override
    public void close() {
        try {
            command("QUIT");
        } catch (IOException e) {
            // closing anyway
        }
        try {
            control.close();
        } catch (IOException e) {
            // ignore
        }
    }
}
