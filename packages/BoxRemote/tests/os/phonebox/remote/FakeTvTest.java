package os.phonebox.remote;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/** Plays the TV side of pairing and remote control against AtvProtocol over real TLS on localhost. */
public class FakeTvTest {
    static final AtomicReference<String> shownCode = new AtomicReference<>();
    static final AtomicReference<String> log = new AtomicReference<>("");
    static volatile int receivedKey = -1;
    static volatile long pingAnswer = -1;
    static volatile long configuredFeatures = -1;

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("FAILED: " + what);
        System.out.println("ok   " + what);
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]);
        ClientCert client = ClientCert.loadOrCreate(dir, "BoxRemote");
        ClientCert again = ClientCert.loadOrCreate(dir, "BoxRemote");
        check(client.cert.equals(again.cert), "certificate is kept and reloaded");
        client.cert.checkValidity();
        client.cert.verify(client.cert.getPublicKey());
        check(((RSAPublicKey) client.cert.getPublicKey()).getModulus().bitLength() == 2048, "RSA-2048 self-signed, signature valid");

        File tvDir = new File(dir, "tv");
        tvDir.mkdirs();
        ClientCert tv = ClientCert.loadOrCreate(tvDir, "FakeTV");
        SSLContext tvCtx = AtvProtocol.tlsContext(tv); // TV side: present own cert, accept any client cert
        Thread pairServer = server(tvCtx, AtvProtocol.PAIRING_PORT, true, tv);
        Thread remoteServer = server(tvCtx, AtvProtocol.REMOTE_PORT, false, tv);

        // Pairing: wrong code first, then the right one.
        AtvProtocol.Pairing p = new AtvProtocol.Pairing(client, "127.0.0.1");
        p.start("BoxRemote test");
        String code = shownCode.get();
        check(code != null && code.matches("[0-9A-F]{6}"), "TV shows a 6-digit hex code after configuration (" + code + ")");
        String wrong = String.format("%02X", (Integer.parseInt(code.substring(0, 2), 16) + 1) & 0xff) + code.substring(2);
        try {
            p.finish(wrong);
            check(false, "wrong code rejected locally");
        } catch (IllegalArgumentException e) {
            check(true, "wrong code rejected before sending (" + e.getMessage() + ")");
        }
        p.finish(code.toLowerCase());
        p.close();
        pairServer.join(5000);
        check(log.get().contains("secret-ok"), "TV accepted the secret (lower-case code accepted)");

        // Remote session.
        final CountDownLatch ready = new CountDownLatch(1);
        final boolean[] power = {false};
        AtvProtocol.Remote r = new AtvProtocol.Remote(client, "127.0.0.1", "Nexus 7", "asus", new AtvProtocol.RemoteListener() {
            public void onReady() { ready.countDown(); }
            public void onPowerState(boolean on) { power[0] = on; }
        });
        Thread loop = new Thread(r);
        loop.start();
        check(ready.await(5, TimeUnit.SECONDS), "remote session became ready");
        check(power[0], "TV reported its screen is on");
        r.key(19); // DPAD_UP
        Thread.sleep(500);
        r.close();
        loop.join(3000);
        remoteServer.join(3000);
        check(configuredFeatures == (AtvProtocol.FEATURES & 0x263), "configure answered with shared features (" + configuredFeatures + ")");
        check(pingAnswer == 4242, "ping answered with the same value");
        check(receivedKey == 19, "key press reached the TV (DPAD_UP)");
        System.out.println("ALL PASSED");
    }

    static Thread server(final SSLContext ctx, final int port, final boolean pairing, final ClientCert tv) throws Exception {
        final SSLServerSocket ss = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(port);
        ss.setNeedClientAuth(true);
        Thread t = new Thread(new Runnable() {
            public void run() {
                try (SSLSocket s = (SSLSocket) ss.accept()) {
                    s.setSoTimeout(10000);
                    X509Certificate clientCert = (X509Certificate) s.getSession().getPeerCertificates()[0];
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();
                    if (pairing) pairingSide(in, out, clientCert, tv); else remoteSide(in, out);
                } catch (Exception e) {
                    log.set(log.get() + " error:" + e);
                } finally {
                    try { ss.close(); } catch (Exception ignored) { }
                }
            }
        });
        t.start();
        return t;
    }

    static Proto.Writer outer(int field, Proto.Writer inner) {
        return new Proto.Writer().varint(1, 2).varint(2, 200).message(field, inner);
    }

    static void pairingSide(InputStream in, OutputStream out, X509Certificate client, ClientCert tv) throws Exception {
        byte[] expectedHash = null;
        while (true) {
            Proto.Reader r = new Proto.Reader(Proto.receive(in));
            int got = -1;
            byte[] body = null;
            long version = -1;
            while (r.next()) {
                if (r.field == 1) version = r.varint;
                if (r.field >= 10) { got = r.field; body = r.bytes; }
            }
            if (version != 2) throw new Exception("protocol_version " + version);
            if (got == 10) {
                Proto.Reader req = new Proto.Reader(body);
                String service = null;
                while (req.next()) if (req.field == 1) service = new String(req.bytes, "UTF-8");
                if (!"atvremote".equals(service)) throw new Exception("service_name " + service);
                Proto.send(out, outer(11, new Proto.Writer().string(1, "FakeTV")));
            } else if (got == 20) {
                Proto.Writer enc = new Proto.Writer().varint(1, 3).varint(2, 6);
                Proto.send(out, outer(20, new Proto.Writer().message(1, enc).varint(3, 1)));
            } else if (got == 30) {
                // Like a TV: random nonce, hash over both keys, show hash[0] + nonce.
                byte[] nonce = new byte[2];
                new SecureRandom().nextBytes(nonce);
                RSAPublicKey ck = (RSAPublicKey) client.getPublicKey();
                RSAPublicKey sk = (RSAPublicKey) tv.cert.getPublicKey();
                MessageDigest sha = MessageDigest.getInstance("SHA-256");
                for (java.math.BigInteger n : new java.math.BigInteger[] {ck.getModulus(), ck.getPublicExponent(), sk.getModulus(), sk.getPublicExponent()}) {
                    String hex = n.toString(16);
                    if (hex.length() % 2 == 1) hex = "0" + hex;
                    byte[] b = new byte[hex.length() / 2];
                    for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
                    sha.update(b);
                }
                sha.update(nonce);
                expectedHash = sha.digest();
                shownCode.set(String.format("%02X%02X%02X", expectedHash[0] & 0xff, nonce[0] & 0xff, nonce[1] & 0xff));
                Proto.send(out, outer(31, new Proto.Writer()));
            } else if (got == 40) {
                Proto.Reader sec = new Proto.Reader(body);
                byte[] secret = null;
                while (sec.next()) if (sec.field == 1) secret = sec.bytes;
                if (!java.util.Arrays.equals(secret, expectedHash)) {
                    Proto.send(out, new Proto.Writer().varint(1, 2).varint(2, 402));
                    throw new Exception("bad secret");
                }
                Proto.send(out, outer(41, new Proto.Writer().bytes(1, secret)));
                log.set(log.get() + " secret-ok");
                return;
            } else {
                throw new Exception("unexpected field " + got);
            }
        }
    }

    static long firstVarint(byte[] msg, int field) throws Exception {
        Proto.Reader r = new Proto.Reader(msg);
        while (r.next()) if (r.field == field && r.wireType == 0) return r.varint;
        return -1;
    }

    static byte[] sub(byte[] msg, int field) throws Exception {
        Proto.Reader r = new Proto.Reader(msg);
        while (r.next()) if (r.field == field) return r.bytes;
        return null;
    }

    static void remoteSide(InputStream in, OutputStream out) throws Exception {
        // TV supports PING|KEY|IME|POWER|VOLUME|APP_LINK (0x267) minus IME for the check below: 0x263.
        Proto.Writer info = new Proto.Writer().string(1, "FakeTV").string(2, "TCL").varint(3, 1).string(4, "1").string(5, "tv").string(6, "5");
        Proto.send(out, new Proto.Writer().message(1, new Proto.Writer().varint(1, 0x263).message(2, info)));
        byte[] reply = Proto.receive(in);
        configuredFeatures = firstVarint(sub(reply, 1), 1);
        Proto.send(out, new Proto.Writer().message(2, new Proto.Writer().varint(1, 622)));
        reply = Proto.receive(in);
        if (sub(reply, 2) == null) throw new Exception("no set_active answer");
        Proto.send(out, new Proto.Writer().message(40, new Proto.Writer().varint(1, 1)));
        Proto.send(out, new Proto.Writer().message(8, new Proto.Writer().varint(1, 4242).varint(2, 7)));
        // The ping answer and the key press may arrive in either order.
        while (pingAnswer < 0 || receivedKey < 0) {
            byte[] m = Proto.receive(in);
            if (sub(m, 9) != null) pingAnswer = firstVarint(sub(m, 9), 1);
            byte[] key = sub(m, 10);
            if (key != null) {
                if (firstVarint(key, 2) != 3) throw new Exception("direction not SHORT");
                receivedKey = (int) firstVarint(key, 1);
            }
        }
    }
}
