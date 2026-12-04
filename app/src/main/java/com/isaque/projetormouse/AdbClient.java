package com.isaque.projetormouse;

import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Cipher;

/** Cliente ADB mínimo: conecta no adbd do próprio projetor e roda comandos de shell. */
public class AdbClient {

    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public interface OutputListener { void onOutput(String text); }

    public static class Stream {
        final int localId;
        volatile int remoteId;
        volatile boolean closed;
        final Semaphore opened = new Semaphore(0);
        final Semaphore okay = new Semaphore(0);
        final CountDownLatch done = new CountDownLatch(1);
        final StringBuffer output = new StringBuffer();
        volatile OutputListener listener;
        Stream(int id) { localId = id; }
        public boolean isClosed() { return closed; }
    }

    private Socket sock;
    private InputStream in;
    private OutputStream out;
    private final Map<Integer, Stream> streams = new ConcurrentHashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(1);
    private volatile boolean alive;

    public boolean isAlive() { return alive; }

    /** Conecta e autentica. onWaitingUser é chamado quando o projetor mostra "Permitir depuração?". */
    public void connect(String host, int port, File keyDir, Runnable onWaitingUser) throws Exception {
        sock = new Socket();
        sock.connect(new InetSocketAddress(host, port), 4000);
        sock.setTcpNoDelay(true);
        in = new BufferedInputStream(sock.getInputStream());
        out = sock.getOutputStream();
        KeyPair kp = loadOrCreateKey(keyDir);
        send(CNXN, 0x01000000, 4096, "host::projetormouse\0".getBytes(UTF8));
        boolean sentSig = false, sentKey = false;
        while (true) {
            int[] h = new int[6];
            byte[] data = read(h);
            if (h[0] == AUTH && h[1] == 1) {
                if (!sentSig) {
                    send(AUTH, 2, 0, sign(kp.getPrivate(), data));
                    sentSig = true;
                } else if (!sentKey) {
                    send(AUTH, 3, 0, adbPublicKey((RSAPublicKey) kp.getPublic()));
                    sentKey = true;
                    if (onWaitingUser != null) onWaitingUser.run();
                } else {
                    throw new IOException("Autorização recusada");
                }
            } else if (h[0] == CNXN) {
                break;
            }
        }
        alive = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { readLoop(); }
        }, "adb-reader");
        t.setDaemon(true);
        t.start();
    }

    public void close() {
        alive = false;
        try { if (sock != null) sock.close(); } catch (IOException ignored) { }
    }

    private void readLoop() {
        try {
            while (alive) {
                int[] h = new int[6];
                byte[] data = read(h);
                Stream s = streams.get(h[2]);
                if (s == null) continue;
                if (h[0] == OKAY) {
                    if (s.remoteId == 0) { s.remoteId = h[1]; s.opened.release(); }
                    else s.okay.release();
                } else if (h[0] == WRTE) {
                    String txt = new String(data, UTF8);
                    s.output.append(txt);
                    OutputListener l = s.listener;
                    if (l != null) l.onOutput(txt);
                    send(OKAY, s.localId, h[1], new byte[0]);
                } else if (h[0] == CLSE) {
                    finish(s);
                }
            }
        } catch (Exception ignored) {
        } finally {
            alive = false;
            for (Stream s : streams.values()) finish(s);
        }
    }

    private void finish(Stream s) {
        streams.remove(s.localId);
        s.closed = true;
        s.opened.release();
        s.okay.release();
        s.done.countDown();
    }

    public Stream open(String dest) throws Exception {
        Stream s = new Stream(nextId.getAndIncrement());
        streams.put(s.localId, s);
        send(OPEN, s.localId, 0, (dest + "\0").getBytes(UTF8));
        if (!s.opened.tryAcquire(15, TimeUnit.SECONDS) || s.closed) {
            finish(s);
            throw new IOException("Não abriu: " + dest);
        }
        return s;
    }

    public void write(Stream s, String text) throws Exception {
        if (s.closed) throw new IOException("fechado");
        send(WRTE, s.localId, s.remoteId, text.getBytes(UTF8));
        s.okay.tryAcquire(5, TimeUnit.SECONDS);
    }

    /** Roda um comando e devolve a saída. */
    public String exec(String cmd, long timeoutMs) throws Exception {
        Stream s = open("shell:" + cmd);
        s.done.await(timeoutMs, TimeUnit.MILLISECONDS);
        return s.output.toString();
    }

    // ---------------- protocolo ----------------
    private synchronized void send(int cmd, int a0, int a1, byte[] data) throws IOException {
        int sum = 0;
        for (byte b : data) sum += b & 0xFF;
        ByteBuffer bb = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(cmd).putInt(a0).putInt(a1).putInt(data.length).putInt(sum).putInt(cmd ^ 0xFFFFFFFF);
        bb.put(data);
        out.write(bb.array());
        out.flush();
    }

    private byte[] read(int[] h) throws IOException {
        byte[] head = new byte[24];
        readFully(head);
        ByteBuffer bb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 6; i++) h[i] = bb.getInt();
        int len = h[3];
        if (len < 0 || len > 1024 * 1024) throw new IOException("pacote inválido");
        byte[] data = new byte[len];
        readFully(data);
        return data;
    }

    private void readFully(byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) throw new IOException("conexão fechada");
            off += n;
        }
    }

    // ---------------- chaves ----------------
    private static KeyPair loadOrCreateKey(File dir) throws Exception {
        File priv = new File(dir, "adbkey"), pub = new File(dir, "adbkey.pub");
        KeyFactory kf = KeyFactory.getInstance("RSA");
        if (priv.exists() && pub.exists()) {
            try {
                PrivateKey pk = kf.generatePrivate(new PKCS8EncodedKeySpec(readFile(priv)));
                PublicKey pu = kf.generatePublic(new X509EncodedKeySpec(readFile(pub)));
                return new KeyPair(pu, pk);
            } catch (Exception ignored) { }
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        writeFile(priv, kp.getPrivate().getEncoded());
        writeFile(pub, kp.getPublic().getEncoded());
        return kp;
    }

    private static byte[] readFile(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toByteArray();
    }

    private static void writeFile(File f, byte[] d) throws IOException {
        FileOutputStream o = new FileOutputStream(f);
        o.write(d);
        o.close();
    }

    /** Assinatura no formato que o adbd espera (PKCS#1 v1.5 + SHA-1 sobre o token). */
    private static byte[] sign(PrivateKey key, byte[] token) throws Exception {
        byte[] digestInfo = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
        byte[] block = new byte[256];
        block[0] = 0x00;
        block[1] = 0x01;
        int padEnd = 256 - digestInfo.length - token.length - 1;
        for (int i = 2; i < padEnd; i++) block[i] = (byte) 0xFF;
        block[padEnd] = 0x00;
        System.arraycopy(digestInfo, 0, block, padEnd + 1, digestInfo.length);
        System.arraycopy(token, 0, block, padEnd + 1 + digestInfo.length, token.length);
        Cipher c = Cipher.getInstance("RSA/ECB/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        return c.doFinal(block);
    }

    /** Chave pública no formato do Android (mincrypt RSAPublicKey) em base64. */
    private static byte[] adbPublicKey(RSAPublicKey pub) {
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n = pub.getModulus();
        BigInteger n0inv = n.mod(r32).modInverse(r32).negate().mod(r32);
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(n);
        ByteBuffer bb = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(64);
        bb.putInt(n0inv.intValue());
        BigInteger t = n;
        for (int i = 0; i < 64; i++) { bb.putInt(t.mod(r32).intValue()); t = t.shiftRight(32); }
        t = rr;
        for (int i = 0; i < 64; i++) { bb.putInt(t.mod(r32).intValue()); t = t.shiftRight(32); }
        bb.putInt(pub.getPublicExponent().intValue());
        String s = Base64.encodeToString(bb.array(), Base64.NO_WRAP) + " ProjetorMouse@projetor\0";
        return s.getBytes(UTF8);
    }
}
