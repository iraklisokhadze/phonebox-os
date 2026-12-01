package os.phonebox.remote;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Google TV / Android TV "remote protocol v2": pairing on port 6467 and remote control on port 6466, both over
 * TLS with the client certificate from {@link ClientCert}. Message layouts follow polo.proto and
 * remotemessage.proto as used by androidtvremote2 (Apache-2.0). No Android APIs, so it can be tested on a PC.
 */
final class AtvProtocol {
    static final int PAIRING_PORT = 6467;
    static final int REMOTE_PORT = 6466;
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int STATUS_OK = 200;

    // Remote features (remote.py Feature): PING | KEY | POWER | VOLUME | APP_LINK.
    static final int FEATURES = 1 | 2 | 32 | 64 | 512;

    private AtvProtocol() {
    }

    /** The TV uses a self-signed certificate; pairing (the code on screen) is what authenticates it. */
    static SSLContext tlsContext(ClientCert cert) throws GeneralSecurityException, IOException {
        TrustManager trustAll = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(cert.keyManagers(), new TrustManager[] {trustAll}, new SecureRandom());
        return ctx;
    }

    static SSLSocket connect(SSLContext ctx, String host, int port, int readTimeoutMs) throws IOException {
        SSLSocket s = (SSLSocket) ctx.getSocketFactory().createSocket();
        try {
            s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            s.setSoTimeout(readTimeoutMs);
            s.setTcpNoDelay(true);
            s.startHandshake();
            return s;
        } catch (IOException e) {
            closeQuietly(s);
            throw e;
        }
    }

    // --- Pairing -------------------------------------------------------------------------------------------

    /** One pairing attempt: {@link #start()} makes the TV show a code, {@link #finish(String)} sends it back. */
    static final class Pairing implements Closeable {
        private final ClientCert cert;
        private final SSLSocket socket;
        private final InputStream in;
        private final OutputStream out;
        private final RSAPublicKey serverKey;

        Pairing(ClientCert cert, String host) throws IOException, GeneralSecurityException {
            this.cert = cert;
            socket = connect(tlsContext(cert), host, PAIRING_PORT, 15000);
            in = socket.getInputStream();
            out = socket.getOutputStream();
            Certificate[] peer = socket.getSession().getPeerCertificates();
            serverKey = (RSAPublicKey) peer[0].getPublicKey();
        }

        /** Runs the handshake up to the point where the TV displays the 6-character code. */
        void start(String clientName) throws IOException {
            exchange(new Proto.Writer().string(1, "atvremote").string(2, clientName), 10, 11);
            Proto.Writer hex6 = new Proto.Writer().varint(1, 3).varint(2, 6); // HEXADECIMAL, 6 symbols
            exchange(new Proto.Writer().message(1, hex6).varint(3, 1), 20, 20); // options, role INPUT
            exchange(new Proto.Writer().message(1, hex6).varint(2, 1), 30, 31); // configuration -> ack
        }

        /** Sends the code shown on the TV. Throws {@link IllegalArgumentException} if it cannot be right. */
        void finish(String code) throws IOException {
            byte[] secret = secret(cert.cert, serverKey, code);
            exchange(new Proto.Writer().bytes(1, secret), 40, 41);
        }

        private void exchange(Proto.Writer inner, int sendField, int expectField) throws IOException {
            Proto.send(out, new Proto.Writer().varint(1, 2).varint(2, STATUS_OK).message(sendField, inner));
            Proto.Reader r = new Proto.Reader(Proto.receive(in));
            long status = -1;
            boolean found = false;
            while (r.next()) {
                if (r.field == 2 && r.wireType == 0) status = r.varint;
                if (r.field == expectField) found = true;
            }
            if (status != STATUS_OK) throw new IOException("TV answered status " + status);
            if (!found) throw new IOException("unexpected answer from the TV (no field " + expectField + ")");
        }

        @Override
        public void close() {
            closeQuietly(socket);
        }
    }

    /**
     * The pairing secret: SHA-256 over both RSA moduli and exponents and the last four hex digits of the code.
     * The TV shows the first byte of the same hash as the first two digits, which lets typos be caught here.
     */
    static byte[] secret(X509Certificate client, RSAPublicKey server, String code) {
        String c = code == null ? "" : code.trim().toUpperCase(java.util.Locale.US);
        if (!c.matches("[0-9A-F]{6}")) throw new IllegalArgumentException("the code has 6 characters, 0-9 and A-F");
        RSAPublicKey clientKey = (RSAPublicKey) client.getPublicKey();
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(unsigned(clientKey.getModulus()));
            sha.update(unsigned(clientKey.getPublicExponent()));
            sha.update(unsigned(server.getModulus()));
            sha.update(unsigned(server.getPublicExponent()));
            sha.update(new byte[] {(byte) Integer.parseInt(c.substring(2, 4), 16),
                    (byte) Integer.parseInt(c.substring(4, 6), 16)});
            byte[] hash = sha.digest();
            if ((hash[0] & 0xff) != Integer.parseInt(c.substring(0, 2), 16)) {
                throw new IllegalArgumentException("that code does not match; check it and try again");
            }
            return hash;
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Big-endian bytes without the sign byte BigInteger.toByteArray() may add (Python's int.to_bytes). */
    static byte[] unsigned(BigInteger n) {
        byte[] b = n.toByteArray();
        if (b.length > 1 && b[0] == 0) {
            byte[] t = new byte[b.length - 1];
            System.arraycopy(b, 1, t, 0, t.length);
            return t;
        }
        return b;
    }

    // --- Remote control ------------------------------------------------------------------------------------

    interface RemoteListener {
        /** The TV accepted the session and is ready for keys. */
        void onReady();

        /** The TV reported whether its screen is on. */
        void onPowerState(boolean on);
    }

    /** A remote-control session. {@link #run()} answers the TV until the connection ends. */
    static final class Remote implements Closeable, Runnable {
        private final SSLSocket socket;
        private final InputStream in;
        private final OutputStream out;
        private final RemoteListener listener;
        private final String model;
        private final String vendor;
        private volatile IOException failure;

        /** Throws if the TV refuses the connection, which usually means this tablet is not paired with it. */
        Remote(ClientCert cert, String host, String model, String vendor, RemoteListener listener)
                throws IOException, GeneralSecurityException {
            // The TV pings every few seconds; 20 s of silence means the connection is gone.
            socket = connect(tlsContext(cert), host, REMOTE_PORT, 20000);
            in = socket.getInputStream();
            out = socket.getOutputStream();
            this.listener = listener;
            this.model = model;
            this.vendor = vendor;
        }

        @Override
        public void run() {
            try {
                while (true) handle(Proto.receive(in));
            } catch (IOException e) {
                failure = e;
            } finally {
                closeQuietly(socket);
            }
        }

        IOException failure() {
            return failure;
        }

        private void handle(byte[] message) throws IOException {
            Proto.Reader r = new Proto.Reader(message);
            while (r.next()) {
                switch (r.field) {
                    case 1: { // remote_configure: answer with the features both sides support
                        long supported = FEATURES;
                        Proto.Reader cfg = new Proto.Reader(r.bytes);
                        while (cfg.next()) {
                            if (cfg.field == 1 && cfg.wireType == 0) supported = cfg.varint;
                        }
                        Proto.Writer info = new Proto.Writer().string(1, model).string(2, vendor).varint(3, 1)
                                .string(4, "1").string(5, "atvremote").string(6, "1.0.0");
                        send(new Proto.Writer().message(1,
                                new Proto.Writer().varint(1, FEATURES & supported).message(2, info)));
                        break;
                    }
                    case 2: // remote_set_active
                        send(new Proto.Writer().message(2, new Proto.Writer().varint(1, FEATURES)));
                        break;
                    case 8: { // remote_ping_request -> remote_ping_response with the same value
                        long val = 0;
                        Proto.Reader ping = new Proto.Reader(r.bytes);
                        while (ping.next()) {
                            if (ping.field == 1 && ping.wireType == 0) val = ping.varint;
                        }
                        send(new Proto.Writer().message(9, new Proto.Writer().varint(1, val)));
                        break;
                    }
                    case 40: { // remote_start: the session is up; tells whether the screen is on
                        boolean on = false;
                        Proto.Reader start = new Proto.Reader(r.bytes);
                        while (start.next()) {
                            if (start.field == 1 && start.wireType == 0) on = start.varint != 0;
                        }
                        listener.onReady();
                        listener.onPowerState(on);
                        break;
                    }
                    case 3: // remote_error
                        throw new IOException("the TV reported an error");
                    default:
                        break; // volume, IME and app updates are not shown in this remote
                }
            }
        }

        /** Presses and releases a key (Android KeyEvent key code). Safe to call from any thread. */
        void key(int keyCode) throws IOException {
            send(new Proto.Writer().message(10, new Proto.Writer().varint(1, keyCode).varint(2, 3))); // SHORT
        }

        /** Opens a link or app on the TV, e.g. "https://www.youtube.com". */
        void openLink(String link) throws IOException {
            send(new Proto.Writer().message(90, new Proto.Writer().string(1, link)));
        }

        private synchronized void send(Proto.Writer message) throws IOException {
            Proto.send(out, message);
        }

        @Override
        public void close() {
            closeQuietly(socket);
        }
    }

    static void closeQuietly(Closeable c) {
        try {
            if (c != null) c.close();
        } catch (IOException ignored) {
            // Nothing useful to do.
        }
    }
}
