package os.phonebox.remote;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import javax.net.ssl.KeyManagerFactory;

/**
 * The remote's own TLS identity: an RSA-2048 key and a self-signed certificate. The TV remembers it after pairing,
 * so it is created once and kept in the app's private files. The certificate is DER-encoded here because Android
 * has no public API for creating certificates.
 */
final class ClientCert {
    private static final String KEY_FILE = "client.key";
    private static final String CERT_FILE = "client.crt";
    private static final char[] PASSWORD = "boxremote".toCharArray();

    final PrivateKey key;
    final X509Certificate cert;

    private ClientCert(PrivateKey key, X509Certificate cert) {
        this.key = key;
        this.cert = cert;
    }

    /** Loads the identity from {@code dir}, creating it on first use. */
    static ClientCert loadOrCreate(File dir, String name) throws IOException, GeneralSecurityException {
        File keyFile = new File(dir, KEY_FILE);
        File certFile = new File(dir, CERT_FILE);
        if (keyFile.isFile() && certFile.isFile()) {
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(read(keyFile)));
            return new ClientCert(key, parse(read(certFile)));
        }
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048, new SecureRandom());
        KeyPair pair = gen.generateKeyPair();
        byte[] der = selfSigned(pair, name);
        write(keyFile, pair.getPrivate().getEncoded());
        write(certFile, der);
        return new ClientCert(pair.getPrivate(), parse(der));
    }

    /** Key managers that present this identity as the TLS client certificate. */
    javax.net.ssl.KeyManager[] keyManagers() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        store.setKeyEntry("client", key, PASSWORD, new Certificate[] {cert});
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(store, PASSWORD);
        return kmf.getKeyManagers();
    }

    static X509Certificate parse(byte[] der) throws GeneralSecurityException {
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
    }

    // --- DER encoding of a minimal X.509 v3 certificate -------------------------------------------------------

    private static final byte[] SHA256_WITH_RSA = {
            0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x0b, 0x05, 0x00};

    static byte[] selfSigned(KeyPair pair, String commonName) throws GeneralSecurityException {
        byte[] name = seq(set(seq(
                tlv(0x06, new byte[] {0x55, 0x04, 0x03}), // id-at-commonName
                tlv(0x0c, commonName.getBytes(StandardCharsets.UTF_8)))));
        long now = System.currentTimeMillis();
        byte[] validity = seq(utcTime(new Date(now - 24L * 3600 * 1000)),
                utcTime(new Date(now + 10L * 365 * 24 * 3600 * 1000)));
        byte[] serial = new BigInteger(63, new SecureRandom()).add(BigInteger.ONE).toByteArray();
        byte[] tbs = seq(
                tlv(0xa0, tlv(0x02, new byte[] {2})), // version: v3
                tlv(0x02, serial),
                SHA256_WITH_RSA,
                name,
                validity,
                name,
                pair.getPublic().getEncoded()); // SubjectPublicKeyInfo
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(pair.getPrivate());
        sig.update(tbs);
        byte[] signature = sig.sign();
        byte[] bits = new byte[signature.length + 1]; // BIT STRING: leading "unused bits" byte
        System.arraycopy(signature, 0, bits, 1, signature.length);
        return seq(tbs, SHA256_WITH_RSA, tlv(0x03, bits));
    }

    private static byte[] utcTime(Date date) {
        SimpleDateFormat f = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return tlv(0x17, f.format(date).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] seq(byte[]... parts) {
        return tlv(0x30, concat(parts));
    }

    private static byte[] set(byte[]... parts) {
        return tlv(0x31, concat(parts));
    }

    private static byte[] tlv(int tag, byte[] value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(value.length + 6);
        out.write(tag);
        int len = value.length;
        if (len < 0x80) {
            out.write(len);
        } else {
            int n = len > 0xffffff ? 4 : len > 0xffff ? 3 : len > 0xff ? 2 : 1;
            out.write(0x80 | n);
            for (int i = n - 1; i >= 0; i--) out.write(len >>> (8 * i));
        }
        out.write(value, 0, value.length);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p, 0, p.length);
        return out.toByteArray();
    }

    private static byte[] read(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static void write(File f, byte[] data) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        if (!tmp.renameTo(f)) throw new IOException("cannot write " + f);
    }
}
