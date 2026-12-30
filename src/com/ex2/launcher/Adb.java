package com.ex2.launcher;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Minimal adb client for this device's own adbd: one command per connection.
 * shortcut: no key handling, because the EX2's adbd accepts any client (measured 2026-12-27); needed if a firmware update starts to ask for one.
 */
final class Adb {
    private Adb() { }

    /** adbd wants a key: this firmware no longer lets us in. */
    static final class Denied extends IOException { Denied() { super("adbd asks for a key"); } }

    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f, OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    private static final int MAX_DATA = 4096, MAX_OUT = 1 << 16;

    private static final class Msg { int cmd, a0; byte[] data; }

    /** Runs cmd in adbd's shell and returns what it printed. Blocks: never on the main thread. */
    static String exec(int port, String cmd) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            s.setSoTimeout(15000);
            DataInputStream in = new DataInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            send(out, CNXN, 0x01000000, MAX_DATA, "host::\0");
            int hello = read(in).cmd;
            if (hello == AUTH) throw new Denied();
            if (hello != CNXN) throw new IOException("handshake " + Integer.toHexString(hello));
            send(out, OPEN, 1, 0, "exec:" + cmd + "\0");
            ByteArrayOutputStream res = new ByteArrayOutputStream();
            for (;;) {
                Msg m = read(in);
                if (m.cmd == CLSE) return new String(res.toByteArray(), StandardCharsets.UTF_8);
                if (m.cmd != WRTE) continue;
                if (res.size() + m.data.length > MAX_OUT) throw new IOException("output too long");
                res.write(m.data);
                send(out, OKAY, 1, m.a0, "");
            }
        }
    }

    private static void send(OutputStream out, int cmd, int a0, int a1, String data) throws IOException {
        byte[] d = data.getBytes(StandardCharsets.UTF_8);
        if (d.length > MAX_DATA) throw new IOException("payload too long");
        int sum = 0;
        for (byte b : d) sum += b & 0xff;
        out.write(ByteBuffer.allocate(24 + d.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(cmd).putInt(a0).putInt(a1).putInt(d.length).putInt(sum).putInt(~cmd).put(d).array());
        out.flush();
    }

    private static Msg read(DataInputStream in) throws IOException {
        byte[] h = new byte[24];
        in.readFully(h);
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        Msg m = new Msg();
        m.cmd = b.getInt(0);
        m.a0 = b.getInt(4);
        int len = b.getInt(12);
        if (b.getInt(20) != ~m.cmd || len < 0 || len > MAX_OUT) throw new IOException("bad adb message");
        m.data = new byte[len];
        in.readFully(m.data);
        return m;
    }
}
