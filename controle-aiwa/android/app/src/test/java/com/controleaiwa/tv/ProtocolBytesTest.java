package com.controleaiwa.tv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.List;

/**
 * Os bytes que o app manda e entende, comparados com os gerados pelas definições protobuf oficiais
 * do protocolo (polo.proto e remotemessage.proto, pela biblioteca Python androidtvremote2).
 */
public class ProtocolBytesTest {
    private static final String NAME = "Controle Aiwa";

    // referência: protobuf oficial
    private static final String PAIR_REQUEST = "080210c801521a0a0961747672656d6f7465120d436f6e74726f6c652041697761";
    private static final String OPTIONS = "080210c801a201080a04080310061801";
    private static final String CONFIGURATION = "080210c801f201080a04080310061001";
    private static final String TV_ACK = "080210c8015a060a0441697761";
    private static final String TV_OPTIONS = "080210c801a201080a04080310061801";
    private static final String TV_CONFIG_ACK = "080210c801fa0100";
    private static final String TV_SECRET_ACK = "080210c801ca02040a020102";
    private static final String TV_BAD_SECRET = "0802109203";

    private static final String TV_CONFIGURE = "0a3108ee04122c0a0f4157532d54562d34332d424c2d303212044169776118012201312a09616e64726f696474763203352e32";
    private static final String TV_SET_ACTIVE = "1200";
    private static final String REPLY_CONFIGURE = "0a3a08e20412350a0d436f6e74726f6c652041697761120d436f6e74726f6c65204169776118012201312a0961747672656d6f74653205312e302e30";
    private static final String REPLY_ACTIVE = "120308e204";
    private static final String TV_PING = "420408071009";
    private static final String PONG = "4a020807";
    private static final String KEY_POWER = "5204081a1003";
    private static final String APP_NETFLIX = "d2051f0a1d68747470733a2f2f7777772e6e6574666c69782e636f6d2f7469746c65";
    private static final String TV_VOLUME = "9203091a0178306438234001";
    private static final String TV_START = "c202020801";

    @Test
    public void varintsAndNegatives() throws IOException {
        // int32 negativo: 10 bytes, como no protobuf
        assertEquals("4a0b08fbffffffffffffffff01", Hex.encode(new Proto.Writer().message(9, new Proto.Writer().int32(1, -5)).toByteArray()));
        Proto.Reader r = new Proto.Reader(Hex.decode("08fbffffffffffffffff01"));
        assertTrue(r.next());
        assertEquals(-5, r.int32());
        assertFalse(r.next());
    }

    @Test
    public void framesRoundTrip() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] big = new byte[300];
        Proto.writeFrame(out, big);
        Proto.writeFrame(out, Hex.decode(KEY_POWER));
        byte[] all = out.toByteArray();
        assertEquals("ac02", Hex.encode(new byte[] {all[0], all[1]}));
        ByteArrayInputStream in = new ByteArrayInputStream(all);
        assertEquals(300, Proto.readFrame(in).length);
        assertEquals(KEY_POWER, Hex.encode(Proto.readFrame(in)));
        try {
            Proto.readFrame(in);
            fail("fim da conexão");
        } catch (java.io.EOFException expected) {
            // ok
        }
    }

    @Test
    public void corruptMessagesFailCleanly() {
        for (String bad : new String[] {"0a", "0aff", "0a05aabb", "ff", "0800ffffffffffffffffffffff"}) {
            try {
                Proto.Reader r = new Proto.Reader(Hex.decode(bad));
                while (r.next()) r.skip();
                fail("deveria recusar " + bad);
            } catch (IOException expected) {
                // ok
            }
        }
        try {
            Proto.readFrame(new ByteArrayInputStream(Hex.decode("ffffffff0f")));
            fail("tamanho absurdo");
        } catch (IOException expected) {
            // ok
        }
    }

    @Test
    public void pairingSendsTheOfficialMessagesAndTheRightSecret() throws Exception {
        KeyPair client = rsa();
        KeyPair server = rsa();
        String code = codeFor(client, server, 0x3a7f);

        ByteArrayOutputStream tv = new ByteArrayOutputStream();
        for (String m : new String[] {TV_ACK, TV_OPTIONS, TV_CONFIG_ACK, TV_SECRET_ACK}) Proto.writeFrame(tv, Hex.decode(m));
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        PairingSession s = new PairingSession(new ByteArrayInputStream(tv.toByteArray()), sent,
                (RSAPublicKey) client.getPublic(), (RSAPublicKey) server.getPublic(), NAME);
        s.start();
        s.finish(code.toLowerCase());

        List<String> frames = frames(sent.toByteArray());
        assertEquals(4, frames.size());
        assertEquals(PAIR_REQUEST, frames.get(0));
        assertEquals(OPTIONS, frames.get(1));
        assertEquals(CONFIGURATION, frames.get(2));
        byte[] expected = referenceSecret((RSAPublicKey) client.getPublic(), (RSAPublicKey) server.getPublic(), code);
        assertEquals("080210c801c202220a20" + Hex.encode(expected), frames.get(3));
    }

    @Test
    public void wrongCodeIsCaughtBeforeSending() throws Exception {
        KeyPair client = rsa();
        KeyPair server = rsa();
        String code = codeFor(client, server, 0x0102);
        String wrong = String.format("%02X", (Integer.parseInt(code.substring(0, 2), 16) + 1) & 0xff) + code.substring(2);
        assertNull(PairingSession.secret((RSAPublicKey) client.getPublic(), (RSAPublicKey) server.getPublic(), wrong));
        assertNotNull(PairingSession.secret((RSAPublicKey) client.getPublic(), (RSAPublicKey) server.getPublic(), code));

        ByteArrayOutputStream tv = new ByteArrayOutputStream();
        for (String m : new String[] {TV_ACK, TV_OPTIONS, TV_CONFIG_ACK}) Proto.writeFrame(tv, Hex.decode(m));
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        PairingSession s = new PairingSession(new ByteArrayInputStream(tv.toByteArray()), sent,
                (RSAPublicKey) client.getPublic(), (RSAPublicKey) server.getPublic(), NAME);
        s.start();
        try {
            s.finish(wrong);
            fail("código errado");
        } catch (PairingSession.PairingException e) {
            assertEquals(PairingSession.PairingException.Kind.BAD_CODE, e.kind);
        }
        assertEquals("nada foi enviado depois da configuração", 3, frames(sent.toByteArray()).size());
    }

    @Test
    public void tvRejectingTheSecretIsReported() throws Exception {
        KeyPair client = rsa();
        KeyPair server = rsa();
        String code = codeFor(client, server, 0xbeef);
        ByteArrayOutputStream tv = new ByteArrayOutputStream();
        for (String m : new String[] {TV_ACK, TV_OPTIONS, TV_CONFIG_ACK, TV_BAD_SECRET}) Proto.writeFrame(tv, Hex.decode(m));
        PairingSession s = new PairingSession(new ByteArrayInputStream(tv.toByteArray()), new ByteArrayOutputStream(),
                (RSAPublicKey) client.getPublic(), (RSAPublicKey) server.getPublic(), NAME);
        s.start();
        try {
            s.finish(code);
            fail("a TV recusou");
        } catch (PairingSession.PairingException e) {
            assertEquals(PairingSession.PairingException.Kind.BAD_CODE, e.kind);
        }
    }

    @Test
    public void normalizesTypedCodes() {
        assertEquals("0A1B2C", PairingSession.normalizeCode(" oa1b 2c "));
        assertEquals("ABCDEF", PairingSession.normalizeCode("abc-def"));
        assertNull(PairingSession.normalizeCode("ABCDE"));
        assertNull(PairingSession.normalizeCode("ABCDEG"));
        assertNull(PairingSession.normalizeCode(null));
    }

    @Test
    public void unsignedBytesHaveNoSignByte() {
        assertArrayEquals(new byte[] {1, 0, 1}, PairingSession.unsigned(java.math.BigInteger.valueOf(65537)));
        assertArrayEquals(new byte[] {(byte) 0x80}, PairingSession.unsigned(java.math.BigInteger.valueOf(128)));
        assertArrayEquals(new byte[] {0}, PairingSession.unsigned(java.math.BigInteger.ZERO));
    }

    @Test
    public void remoteHandshakePingKeysAndAppsMatchTheOfficialBytes() throws Exception {
        ByteArrayOutputStream tv = new ByteArrayOutputStream();
        for (String m : new String[] {TV_CONFIGURE, TV_SET_ACTIVE, TV_START, TV_VOLUME, TV_PING}) Proto.writeFrame(tv, Hex.decode(m));
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        final List<String> events = new ArrayList<>();
        RemoteSession s = new RemoteSession(new ByteArrayInputStream(tv.toByteArray()), sent, NAME, new RemoteSession.Listener() {
            @Override
            public void onReady(String vendor, String model) {
                events.add("pronta " + vendor + " " + model);
            }

            @Override
            public void onPower(boolean on) {
                events.add("ligada " + on);
            }

            @Override
            public void onVolume(int level, int max, boolean muted) {
                events.add("volume " + level + "/" + max + " mudo " + muted);
            }
        });
        try {
            s.run();
            fail("run() só sai quando a conexão cai");
        } catch (java.io.EOFException expected) {
            // a "TV" acabou
        }
        assertTrue(s.isReady());
        s.sendKey(Keys.POWER, RemoteSession.DIRECTION_SHORT);
        s.launchApp("https://www.netflix.com/title");

        List<String> frames = frames(sent.toByteArray());
        assertEquals(REPLY_CONFIGURE, frames.get(0));
        assertEquals(REPLY_ACTIVE, frames.get(1));
        assertEquals(PONG, frames.get(2));
        assertEquals(KEY_POWER, frames.get(3));
        assertEquals(APP_NETFLIX, frames.get(4));
        assertEquals(5, frames.size());
        assertEquals(List.of("pronta Aiwa AWS-TV-43-BL-02", "ligada true", "volume 35/100 mudo true"), events);
    }

    @Test
    public void unknownMessagesAreIgnored() throws Exception {
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        RemoteSession s = new RemoteSession(new ByteArrayInputStream(new byte[0]), sent, NAME, null);
        // RemoteImeKeyInject (20) e um campo varint solto: ignorados, nada respondido
        s.handle(Hex.decode("a2010408011002" + "f80301"));
        assertEquals(0, sent.size());
    }

    // --- ajudas -----------------------------------------------------------------------------

    static KeyPair rsa() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        return g.generateKeyPair();
    }

    /** O código que a TV mostraria para estas chaves e estes 2 bytes finais. */
    static String codeFor(KeyPair client, KeyPair server, int lastTwoBytes) throws Exception {
        String tail = String.format("%04X", lastTwoBytes);
        byte[] hash = referenceSecret((RSAPublicKey) client.getPublic(), (RSAPublicKey) server.getPublic(), "00" + tail);
        return String.format("%02X", hash[0] & 0xff) + tail;
    }

    /** O algoritmo como na implementação de referência (int.to_bytes sem zeros à esquerda). */
    static byte[] referenceSecret(RSAPublicKey c, RSAPublicKey s, String code) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        for (java.math.BigInteger n : new java.math.BigInteger[] {c.getModulus(), c.getPublicExponent(), s.getModulus(), s.getPublicExponent()}) {
            String hex = n.toString(16);
            if (hex.length() % 2 == 1) hex = "0" + hex;
            sha.update(Hex.decode(hex));
        }
        sha.update(Hex.decode(code.substring(2)));
        return sha.digest();
    }

    static List<String> frames(byte[] all) throws IOException {
        List<String> out = new ArrayList<>();
        ByteArrayInputStream in = new ByteArrayInputStream(all);
        while (in.available() > 0) out.add(Hex.encode(Proto.readFrame(in)));
        return out;
    }
}
