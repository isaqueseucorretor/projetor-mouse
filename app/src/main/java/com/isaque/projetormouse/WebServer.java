package com.isaque.projetormouse;

import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Servidor HTTP + WebSocket minúsculo, sem bibliotecas. */
public class WebServer {

    public interface Handler {
        /** Responde GET. Retorna null para 404. */
        Response onHttp(String path);
        void onMessage(String msg);
        void onClientsChanged(int count);
    }

    public static class Response {
        final String type;
        final byte[] body;
        public Response(String type, byte[] body) { this.type = type; this.body = body; }
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private final int port;
    private final Handler handler;
    private final List<OutputStream> clients = new CopyOnWriteArrayList<>();
    private volatile ServerSocket server;
    private volatile boolean running;
    /** Porta realmente em uso (pula portas ocupadas por outros apps). */
    public static volatile int activePort = 0;

    public WebServer(int port, Handler handler) {
        this.port = port;
        this.handler = handler;
    }

    public void start() {
        running = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { acceptLoop(); }
        }, "web-server");
        t.setDaemon(true);
        t.start();
    }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
    }

    private void acceptLoop() {
        while (running) {
            try {
                server = null;
                for (int p = port; p < port + 10 && server == null; p++) {
                    try {
                        ServerSocket ss = new ServerSocket();
                        ss.setReuseAddress(true);
                        ss.bind(new java.net.InetSocketAddress(p));
                        server = ss;
                        activePort = p;
                    } catch (IOException busy) { }
                }
                if (server == null) throw new IOException("sem porta livre");
                while (running) {
                    final Socket s = server.accept();
                    Thread t = new Thread(new Runnable() {
                        @Override public void run() { handle(s); }
                    }, "web-client");
                    t.setDaemon(true);
                    t.start();
                }
            } catch (IOException e) {
                try { if (server != null) server.close(); } catch (IOException ignored) { }
                if (running) try { Thread.sleep(2000); } catch (InterruptedException ignored) { }
            }
        }
    }

    private void handle(Socket s) {
        try {
            s.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            String head = readHead(in);
            if (head == null) { s.close(); return; }
            String[] lines = head.split("\r\n");
            String[] req = lines[0].split(" ");
            String path = req.length > 1 ? req[1] : "/";
            Map<String, String> headers = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c > 0) headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.US), lines[i].substring(c + 1).trim());
            }
            String upgrade = headers.get("upgrade");
            if (upgrade != null && upgrade.equalsIgnoreCase("websocket")) {
                webSocket(s, in, out, headers.get("sec-websocket-key"));
                return;
            }
            Response r = handler.onHttp(path);
            if (r == null) r = new Response("text/plain; charset=utf-8", "Não encontrado".getBytes(UTF8));
            String h = "HTTP/1.1 200 OK\r\nContent-Type: " + r.type + "\r\nContent-Length: " + r.body.length
                    + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
            out.write(h.getBytes(UTF8));
            out.write(r.body);
            out.flush();
            s.close();
        } catch (Exception e) {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int state = 0;
        while (buf.size() < 16384) {
            int b = in.read();
            if (b < 0) return null;
            buf.write(b);
            if (b == '\r' && (state == 0 || state == 2)) state++;
            else if (b == '\n' && (state == 1 || state == 3)) state++;
            else state = 0;
            if (state == 4) return new String(buf.toByteArray(), UTF8);
        }
        return null;
    }

    private void webSocket(Socket s, InputStream in, OutputStream out, String key) throws Exception {
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
        String accept = Base64.encodeToString(
                sha1.digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(UTF8)), Base64.NO_WRAP);
        out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(UTF8));
        out.flush();
        clients.add(out);
        handler.onClientsChanged(clients.size());
        try {
            while (running) {
                int b0 = in.read();
                int b1 = in.read();
                if (b0 < 0 || b1 < 0) break;
                int opcode = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) len = (in.read() << 8) | in.read();
                else if (len == 127) { len = 0; for (int i = 0; i < 8; i++) len = (len << 8) | in.read(); }
                if (len > 65536) break;
                byte[] mask = new byte[4];
                if ((b1 & 0x80) != 0) readFully(in, mask);
                byte[] payload = new byte[(int) len];
                readFully(in, payload);
                if ((b1 & 0x80) != 0) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
                if (opcode == 0x8) break;
                if (opcode == 0x9) { sendFrame(out, 0xA, payload); continue; }
                if (opcode == 0x1) handler.onMessage(new String(payload, UTF8));
            }
        } finally {
            clients.remove(out);
            handler.onClientsChanged(clients.size());
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    private static void readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) throw new IOException("fim");
            off += n;
        }
    }

    private static void sendFrame(OutputStream out, int opcode, byte[] data) throws IOException {
        synchronized (out) {
            out.write(0x80 | opcode);
            if (data.length < 126) out.write(data.length);
            else { out.write(126); out.write((data.length >> 8) & 0xFF); out.write(data.length & 0xFF); }
            out.write(data);
            out.flush();
        }
    }

    /** Envia texto para todos os celulares conectados. */
    public void broadcast(String msg) {
        byte[] d = msg.getBytes(UTF8);
        for (OutputStream o : clients) {
            try { sendFrame(o, 0x1, d); } catch (IOException e) { clients.remove(o); }
        }
    }

    public int clientCount() { return clients.size(); }
}
