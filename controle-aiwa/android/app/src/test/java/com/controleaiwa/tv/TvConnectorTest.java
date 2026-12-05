package com.controleaiwa.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Pareamento e controle de ponta a ponta, por TLS de verdade, contra uma TV de mentira que segue
 * o protocolo: certificado próprio de cada lado, código mostrado "na tela", recusa de quem não
 * pareou e conferência da impressão digital da TV.
 */
public class TvConnectorTest {
    private static final char[] PASS = "senha-teste".toCharArray();
    private static File dir;
    private static File serverP12;
    private static File otherServerP12;
    private static File clientP12;
    private static File strangerP12;

    @BeforeClass
    public static void makeCertificates() throws Exception {
        dir = Files.createTempDirectory("controle-aiwa").toFile();
        serverP12 = keytool("tv", "CN=atvremote/aiwa/aiwa/Aiwa 43 Google TV/AA:BB:CC:DD:EE:FF");
        otherServerP12 = keytool("outra", "CN=atvremote/x/x/Outra TV/11:22:33:44:55:66");
        clientP12 = keytool("celular", "CN=atvremote");
        strangerP12 = keytool("estranho", "CN=atvremote");
    }

    @AfterClass
    public static void cleanup() {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
        dir.delete();
    }

    private static File keytool(String name, String dn) throws Exception {
        File out = new File(dir, name + ".p12");
        String keytool = new File(System.getProperty("java.home"), "bin/keytool").getPath();
        Process p = new ProcessBuilder(keytool, "-genkeypair", "-alias", "k", "-keyalg", "RSA", "-keysize", "2048",
                "-validity", "3650", "-dname", dn, "-storetype", "PKCS12", "-keystore", out.getPath(),
                "-storepass", new String(PASS), "-keypass", new String(PASS)).redirectErrorStream(true).start();
        byte[] log = p.getInputStream().readAllBytes();
        if (p.waitFor() != 0) throw new IOException("keytool: " + new String(log));
        return out;
    }

    private static KeyStore load(File p12) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(p12)) {
            ks.load(in, PASS);
        }
        return ks;
    }

    static TvConnector.Identity identity(File p12) {
        return new TvConnector.Identity() {
            @Override
            public KeyManager[] keyManagers() throws java.security.GeneralSecurityException {
                try {
                    KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                    kmf.init(load(p12), PASS);
                    return kmf.getKeyManagers();
                } catch (java.security.GeneralSecurityException e) {
                    throw e;
                } catch (Exception e) {
                    throw new java.security.GeneralSecurityException(e);
                }
            }

            @Override
            public RSAPublicKey publicKey() throws java.security.GeneralSecurityException {
                try {
                    return (RSAPublicKey) load(p12).getCertificate("k").getPublicKey();
                } catch (java.security.GeneralSecurityException e) {
                    throw e;
                } catch (Exception e) {
                    throw new java.security.GeneralSecurityException(e);
                }
            }
        };
    }

    /** A TV de mentira: porta de pareamento e porta do controle, com o certificado `p12`. */
    static final class FakeTv implements AutoCloseable {
        final SSLServerSocket pairing;
        final SSLServerSocket remote;
        final X509Certificate cert;
        final Set<String> paired = Collections.synchronizedSet(new HashSet<>());
        final BlockingQueue<String> shownCodes = new LinkedBlockingQueue<>();
        final BlockingQueue<String> received = new LinkedBlockingQueue<>();
        final CountDownLatch remoteHandshakeDone = new CountDownLatch(1);
        volatile SSLSocket remoteClient;

        FakeTv(File p12) throws Exception {
            KeyStore ks = load(p12);
            cert = (X509Certificate) ks.getCertificate("k");
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, PASS);
            TrustManager anyClient = new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {}

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {}

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            };
            // o servidor de mentira usa o TLS do Java; o do Android (Conscrypt, que o Robolectric
            // instala) não aceita conexões nesta JVM. O celular usa o provedor padrão, como no aparelho.
            SSLContext ctx = SSLContext.getInstance("TLS", "SunJSSE");
            ctx.init(kmf.getKeyManagers(), new TrustManager[] {anyClient}, null);
            pairing = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(0);
            remote = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(0);
            pairing.setNeedClientAuth(true);
            remote.setNeedClientAuth(true);
            daemon(this::servePairing);
            daemon(this::serveRemote);
        }

        private static void daemon(Runnable r) {
            Thread t = new Thread(r);
            t.setDaemon(true);
            t.start();
        }

        private void servePairing() {
            while (!pairing.isClosed()) {
                try (SSLSocket s = (SSLSocket) pairing.accept()) {
                    s.startHandshake();
                    X509Certificate client = (X509Certificate) s.getSession().getPeerCertificates()[0];
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();
                    expectField(in, 10);
                    Proto.writeFrame(out, Hex.decode("080210c8015a060a0441697761"));
                    expectField(in, 20);
                    Proto.writeFrame(out, Hex.decode("080210c801a201080a04080310061801"));
                    expectField(in, 30);
                    // a TV escolhe 2 bytes e mostra o código
                    String tail = String.format("%04X", new java.util.Random().nextInt(0x10000));
                    byte[] hash = ProtocolBytesTest.referenceSecret((RSAPublicKey) client.getPublicKey(), (RSAPublicKey) cert.getPublicKey(), "00" + tail);
                    String code = String.format("%02X", hash[0] & 0xff) + tail;
                    shownCodes.add(code);
                    Proto.writeFrame(out, Hex.decode("080210c801fa0100"));
                    byte[] secret = secretFrom(Proto.readFrame(in));
                    if (java.util.Arrays.equals(secret, hash)) {
                        paired.add(TvConnector.fingerprint(client));
                        Proto.writeFrame(out, Hex.decode("080210c801ca02040a020102"));
                    } else {
                        Proto.writeFrame(out, Hex.decode("0802109203"));
                    }
                    s.getInputStream().read(); // espera o celular fechar
                } catch (Exception e) {
                    // conexão seguinte
                }
            }
        }

        private void serveRemote() {
            while (!remote.isClosed()) {
                try {
                    SSLSocket s = (SSLSocket) remote.accept();
                    try {
                        s.startHandshake();
                    } catch (IOException e) {
                        s.close();
                        continue;
                    }
                    X509Certificate client = (X509Certificate) s.getSession().getPeerCertificates()[0];
                    if (!paired.contains(TvConnector.fingerprint(client))) {
                        s.close(); // não conhece este celular: fecha, como a TV de verdade
                        continue;
                    }
                    remoteClient = s;
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();
                    Proto.writeFrame(out, Hex.decode("0a3108ee04122c0a0f4157532d54562d34332d424c2d303212044169776118012201312a09616e64726f696474763203352e32"));
                    received.add(Hex.encode(Proto.readFrame(in)));
                    Proto.writeFrame(out, Hex.decode("1200"));
                    received.add(Hex.encode(Proto.readFrame(in)));
                    Proto.writeFrame(out, Hex.decode("c202020801"));
                    Proto.writeFrame(out, Hex.decode("9203091a0178306438234001"));
                    Proto.writeFrame(out, Hex.decode("420408071009"));
                    remoteHandshakeDone.countDown();
                    while (true) received.add(Hex.encode(Proto.readFrame(in)));
                } catch (Exception e) {
                    // conexão caiu: espera a próxima
                }
            }
        }

        private static void expectField(InputStream in, int field) throws IOException {
            Proto.Reader r = new Proto.Reader(Proto.readFrame(in));
            boolean found = false;
            while (r.next()) {
                if (r.field() == field) found = true;
                r.skip();
            }
            if (!found) throw new IOException("esperava o campo " + field);
        }

        private static byte[] secretFrom(byte[] frame) throws IOException {
            Proto.Reader r = new Proto.Reader(frame);
            while (r.next()) {
                if (r.field() == 40) {
                    Proto.Reader s = r.message();
                    while (s.next()) {
                        if (s.field() == 1) return s.bytes();
                        s.skip();
                    }
                } else r.skip();
            }
            return new byte[0];
        }

        String host() {
            return "127.0.0.1";
        }

        @Override
        public void close() throws IOException {
            pairing.close();
            remote.close();
            if (remoteClient != null) remoteClient.close();
        }
    }

    private static final class Events implements RemoteSession.Listener {
        final BlockingQueue<String> q = new LinkedBlockingQueue<>();

        @Override
        public void onReady(String vendor, String model) {
            q.add("pronta " + vendor + " " + model);
        }

        @Override
        public void onPower(boolean on) {
            q.add("ligada " + on);
        }

        @Override
        public void onVolume(int level, int max, boolean muted) {
            q.add("volume " + level + "/" + max + (muted ? " mudo" : ""));
        }
    }

    @Test
    public void pairsThenControlsTheTv() throws Exception {
        try (FakeTv tv = new FakeTv(serverP12)) {
            TvConnector phone = new TvConnector(identity(clientP12), "Controle Aiwa", 3000, 5000);

            TvConnector.Pairing pairing = phone.startPairing(tv.host(), tv.pairing.getLocalPort());
            assertEquals("Aiwa 43 Google TV", pairing.tvName());
            String code = tv.shownCodes.poll(5, TimeUnit.SECONDS);
            assertNotNull("a TV mostrou um código", code);
            String fingerprint = pairing.finish(code.toLowerCase());
            assertEquals(TvConnector.fingerprint(tv.cert), fingerprint);

            Events events = new Events();
            CountDownLatch closed = new CountDownLatch(1);
            TvConnector.Remote remote = phone.openRemote(tv.host(), tv.remote.getLocalPort(), fingerprint, events, why -> closed.countDown());
            assertTrue(remote.isReady());
            assertEquals("pronta Aiwa AWS-TV-43-BL-02", events.q.poll(5, TimeUnit.SECONDS));
            assertTrue(tv.remoteHandshakeDone.await(5, TimeUnit.SECONDS));
            assertEquals("ligada true", events.q.poll(5, TimeUnit.SECONDS));
            assertEquals("volume 35/100 mudo", events.q.poll(5, TimeUnit.SECONDS));

            // respostas do aperto de mão e do "ainda está aí?"
            assertEquals("0a3a08e20412350a0d436f6e74726f6c652041697761120d436f6e74726f6c65204169776118012201312a0961747672656d6f74653205312e302e30", tv.received.poll(5, TimeUnit.SECONDS));
            assertEquals("120308e204", tv.received.poll(5, TimeUnit.SECONDS));
            assertEquals("4a020807", tv.received.poll(5, TimeUnit.SECONDS));

            remote.sendKey(Keys.POWER, RemoteSession.DIRECTION_SHORT);
            remote.sendKey(Keys.VOLUME_UP, RemoteSession.DIRECTION_SHORT);
            remote.launchApp("https://www.youtube.com");
            assertEquals("5204081a1003", tv.received.poll(5, TimeUnit.SECONDS));
            assertEquals("520408181003", tv.received.poll(5, TimeUnit.SECONDS));
            assertEquals("d205190a1768747470733a2f2f7777772e796f75747562652e636f6d", tv.received.poll(5, TimeUnit.SECONDS));

            // a TV caiu: o app fica sabendo
            tv.remoteClient.close();
            assertTrue("avisou que a conexão caiu", closed.await(5, TimeUnit.SECONDS));
            remote.close();
        }
    }

    @Test
    public void phoneThatNeverPairedIsRefused() throws Exception {
        try (FakeTv tv = new FakeTv(serverP12)) {
            TvConnector stranger = new TvConnector(identity(strangerP12), "Outro", 3000, 4000);
            try {
                stranger.openRemote(tv.host(), tv.remote.getLocalPort(), TvConnector.fingerprint(tv.cert), new Events(), null);
                fail("a TV não conhece este celular");
            } catch (TvConnector.TvException e) {
                assertEquals(TvConnector.TvException.Kind.NOT_PAIRED, e.kind);
            }
        }
    }

    @Test
    public void anotherDeviceAtTheSameAddressIsNotTrusted() throws Exception {
        try (FakeTv real = new FakeTv(serverP12); FakeTv other = new FakeTv(otherServerP12)) {
            TvConnector phone = new TvConnector(identity(clientP12), "Controle Aiwa", 3000, 4000);
            try {
                phone.openRemote(other.host(), other.remote.getLocalPort(), TvConnector.fingerprint(real.cert), new Events(), null);
                fail("impressão digital diferente");
            } catch (TvConnector.TvException e) {
                assertEquals(TvConnector.TvException.Kind.TV_CHANGED, e.kind);
            }
        }
    }

    @Test
    public void nobodyListeningIsUnreachable() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        TvConnector phone = new TvConnector(identity(clientP12), "Controle Aiwa", 1000, 2000);
        for (boolean pairingPort : new boolean[] {true, false}) {
            try {
                if (pairingPort) phone.startPairing("127.0.0.1", port);
                else phone.openRemote("127.0.0.1", port, null, new Events(), null);
                fail("ninguém escutando");
            } catch (TvConnector.TvException e) {
                assertEquals(TvConnector.TvException.Kind.UNREACHABLE, e.kind);
            }
        }
    }

    @Test
    public void silentServerTimesOut() throws Exception {
        try (ServerSocket silent = new ServerSocket(0)) {
            Thread t = new Thread(() -> {
                try (Socket s = silent.accept()) {
                    s.getInputStream().read(new byte[1 << 16]);
                    Thread.sleep(4000);
                } catch (Exception ignored) {
                    // fim
                }
            });
            t.setDaemon(true);
            t.start();
            TvConnector phone = new TvConnector(identity(clientP12), "Controle Aiwa", 1000, 1500);
            long t0 = System.currentTimeMillis();
            try {
                phone.startPairing("127.0.0.1", silent.getLocalPort());
                fail("não é uma TV");
            } catch (TvConnector.TvException e) {
                assertTrue(System.currentTimeMillis() - t0 < 6000);
            }
        }
    }
}
