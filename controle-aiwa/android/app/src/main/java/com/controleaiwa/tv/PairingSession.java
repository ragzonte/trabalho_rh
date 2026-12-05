package com.controleaiwa.tv;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.util.Locale;

/**
 * Pareamento com uma TV Android/Google TV (protocolo "polo", porta 6467), já dentro da conexão TLS.
 *
 * <pre>
 *   celular                                  TV
 *   PairingRequest("atvremote", nome)  -->
 *                                      <--   PairingRequestAck
 *   Options(entrada, hexadecimal, 6)   -->
 *                                      <--   Options
 *   Configuration(hexadecimal, 6)      -->
 *                                      <--   ConfigurationAck   (a TV mostra um código de 6 caracteres)
 *   Secret(sha256(...))                -->
 *                                      <--   SecretAck          (pareado: a TV passa a aceitar o certificado do celular)
 * </pre>
 *
 * O segredo prova que o celular viu o código: sha256(módulo e expoente da chave do celular,
 * módulo e expoente da chave da TV, os 2 últimos bytes do código). O primeiro byte do código é
 * o primeiro byte desse hash: assim dá para saber, antes de enviar, se o código foi digitado errado.
 */
public final class PairingSession {
    static final int PROTOCOL_VERSION = 2;
    static final int STATUS_OK = 200;
    static final int STATUS_ERROR = 400;
    static final int STATUS_BAD_CONFIGURATION = 401;
    static final int STATUS_BAD_SECRET = 402;

    static final int ENCODING_HEXADECIMAL = 3;
    static final int ROLE_INPUT = 1;
    static final int CODE_LENGTH = 6;

    /** Algo deu errado no pareamento; {@link #kind} diz o quê, para a tela explicar. */
    public static final class PairingException extends IOException {
        public enum Kind { BAD_CODE, REJECTED, PROTOCOL }

        public final Kind kind;

        public PairingException(Kind kind, String message) {
            super(message);
            this.kind = kind;
        }
    }

    private final InputStream in;
    private final OutputStream out;
    private final RSAPublicKey clientKey;
    private final RSAPublicKey serverKey;
    private final String clientName;
    private boolean started;

    public PairingSession(InputStream in, OutputStream out, RSAPublicKey clientKey, RSAPublicKey serverKey, String clientName) {
        this.in = in;
        this.out = out;
        this.clientKey = clientKey;
        this.serverKey = serverKey;
        this.clientName = clientName;
    }

    /** Pede o pareamento. Quando volta, a TV está mostrando o código na tela. */
    public void start() throws IOException {
        send(outer().message(10, new Proto.Writer().string(1, "atvremote").string(2, clientName)));
        expect(11, "confirmação do pedido de pareamento");

        Proto.Writer encoding = new Proto.Writer().uint(1, ENCODING_HEXADECIMAL).uint(2, CODE_LENGTH);
        send(outer().message(20, new Proto.Writer().message(1, encoding).uint(3, ROLE_INPUT)));
        expect(20, "opções de pareamento");

        Proto.Writer encoding2 = new Proto.Writer().uint(1, ENCODING_HEXADECIMAL).uint(2, CODE_LENGTH);
        send(outer().message(30, new Proto.Writer().message(1, encoding2).uint(2, ROLE_INPUT)));
        expect(31, "configuração do pareamento");
        started = true;
    }

    /** Envia o código que a TV mostrou. Volta normalmente quando a TV confirma o pareamento. */
    public void finish(String typedCode) throws IOException {
        if (!started) throw new IllegalStateException("start() primeiro");
        String code = normalizeCode(typedCode);
        if (code == null) {
            throw new PairingException(PairingException.Kind.BAD_CODE, "O código tem 6 caracteres, de 0 a 9 e de A a F.");
        }
        byte[] secret = secret(clientKey, serverKey, code);
        if (secret == null) {
            throw new PairingException(PairingException.Kind.BAD_CODE, "Esse código não confere. Confira as letras e os números na tela da TV.");
        }
        send(outer().message(40, new Proto.Writer().bytes(1, secret)));
        expect(41, "confirmação do código");
    }

    /**
     * Código digitado -> 6 caracteres hexadecimais em maiúsculas, ou null se não pode ser um código.
     * Aceita espaços e letras minúsculas; troca O por 0 (fácil de confundir na tela).
     */
    public static String normalizeCode(String typed) {
        if (typed == null) return null;
        String code = typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT).replace('O', '0');
        if (code.length() != CODE_LENGTH || !code.matches("[0-9A-F]{6}")) return null;
        return code;
    }

    /** O segredo do pareamento, ou null se o código não confere com as duas chaves. */
    public static byte[] secret(RSAPublicKey client, RSAPublicKey server, String code) {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        sha.update(unsigned(client.getModulus()));
        sha.update(unsigned(client.getPublicExponent()));
        sha.update(unsigned(server.getModulus()));
        sha.update(unsigned(server.getPublicExponent()));
        sha.update(hex(code.substring(2)));
        byte[] hash = sha.digest();
        int check = Integer.parseInt(code.substring(0, 2), 16);
        return (hash[0] & 0xff) == check ? hash : null;
    }

    /** Número positivo em bytes, do mais significativo ao menos, sem zeros à esquerda. */
    static byte[] unsigned(BigInteger value) {
        byte[] raw = value.toByteArray();
        int skip = 0;
        while (skip < raw.length - 1 && raw[skip] == 0) skip++;
        byte[] out = new byte[raw.length - skip];
        System.arraycopy(raw, skip, out, 0, out.length);
        return out;
    }

    static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return out;
    }

    private static Proto.Writer outer() {
        return new Proto.Writer().uint(1, PROTOCOL_VERSION).uint(2, STATUS_OK);
    }

    private void send(Proto.Writer message) throws IOException {
        Proto.writeFrame(out, message.toByteArray());
    }

    /** Lê a resposta da TV e confere que é a esperada (campo `field` da OuterMessage). */
    private void expect(int field, String what) throws IOException {
        Proto.Reader r = new Proto.Reader(Proto.readFrame(in));
        int status = STATUS_OK;
        boolean found = false;
        while (r.next()) {
            if (r.field() == 2 && r.wire() == Proto.VARINT) status = r.int32();
            else if (r.field() == field) {
                found = true;
                r.skip();
            } else r.skip();
        }
        if (status == STATUS_BAD_SECRET) {
            throw new PairingException(PairingException.Kind.BAD_CODE, "A TV recusou o código. Tente parear de novo e digite o código novo.");
        }
        if (status != STATUS_OK) {
            throw new PairingException(PairingException.Kind.REJECTED, "A TV recusou o pareamento (" + status + ").");
        }
        if (!found) throw new PairingException(PairingException.Kind.PROTOCOL, "A TV respondeu algo inesperado em vez da " + what + ".");
    }
}
