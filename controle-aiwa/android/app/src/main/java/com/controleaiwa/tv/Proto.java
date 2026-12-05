package com.controleaiwa.tv;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Protobuf mínimo, só o que o protocolo do controle remoto das TVs Android usa: números
 * (varint), textos, bytes e mensagens dentro de mensagens. Cada mensagem trafega precedida
 * do seu tamanho, também em varint.
 */
public final class Proto {
    private Proto() {}

    public static final int VARINT = 0;
    public static final int FIXED64 = 1;
    public static final int LENGTH = 2;
    public static final int FIXED32 = 5;

    /** Maior mensagem aceita da TV: as reais têm poucas centenas de bytes. */
    public static final int MAX_FRAME = 64 * 1024;

    /** Monta uma mensagem campo a campo. */
    public static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        public Writer uint(int field, long value) {
            tag(field, VARINT);
            varint(out, value);
            return this;
        }

        /** int32 do protobuf: negativo vira um varint de 10 bytes (extensão de sinal). */
        public Writer int32(int field, int value) {
            return uint(field, (long) value);
        }

        public Writer bool(int field, boolean value) {
            return uint(field, value ? 1 : 0);
        }

        public Writer string(int field, String value) {
            return bytes(field, value.getBytes(StandardCharsets.UTF_8));
        }

        public Writer bytes(int field, byte[] value) {
            tag(field, LENGTH);
            varint(out, value.length);
            out.write(value, 0, value.length);
            return this;
        }

        public Writer message(int field, Writer value) {
            return bytes(field, value.toByteArray());
        }

        public byte[] toByteArray() {
            return out.toByteArray();
        }

        private void tag(int field, int wire) {
            varint(out, ((long) field << 3) | wire);
        }
    }

    /** Lê os campos de uma mensagem, um por vez: {@code while (r.next()) switch (r.field()) ...}. */
    public static final class Reader {
        private final byte[] buf;
        private int pos;
        private final int end;
        private int field;
        private int wire;

        public Reader(byte[] buf) {
            this(buf, 0, buf.length);
        }

        private Reader(byte[] buf, int start, int end) {
            this.buf = buf;
            this.pos = start;
            this.end = end;
        }

        /** Avança para o próximo campo; false no fim da mensagem. */
        public boolean next() throws IOException {
            if (pos >= end) return false;
            long tag = varint();
            field = (int) (tag >>> 3);
            wire = (int) (tag & 7);
            if (field <= 0) throw new IOException("campo inválido na mensagem da TV");
            return true;
        }

        public int field() {
            return field;
        }

        public int wire() {
            return wire;
        }

        public long varint() throws IOException {
            long result = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (pos >= end) throw new IOException("mensagem da TV cortada");
                int b = buf[pos++] & 0xff;
                result |= (long) (b & 0x7f) << shift;
                if ((b & 0x80) == 0) return result;
            }
            throw new IOException("número malformado na mensagem da TV");
        }

        public int int32() throws IOException {
            return (int) varint();
        }

        public boolean bool() throws IOException {
            return varint() != 0;
        }

        public byte[] bytes() throws IOException {
            int len = length();
            byte[] out = new byte[len];
            System.arraycopy(buf, pos, out, 0, len);
            pos += len;
            return out;
        }

        public String string() throws IOException {
            return new String(bytes(), StandardCharsets.UTF_8);
        }

        public Reader message() throws IOException {
            int len = length();
            Reader sub = new Reader(buf, pos, pos + len);
            pos += len;
            return sub;
        }

        /** Pula o campo atual (o que o app não usa). */
        public void skip() throws IOException {
            switch (wire) {
                case VARINT: varint(); break;
                case FIXED64: advance(8); break;
                case LENGTH: advance(length()); break;
                case FIXED32: advance(4); break;
                default: throw new IOException("tipo de campo desconhecido: " + wire);
            }
        }

        private int length() throws IOException {
            long len = varint();
            if (len < 0 || len > end - pos) throw new IOException("tamanho inválido na mensagem da TV");
            return (int) len;
        }

        private void advance(int n) throws IOException {
            if (n > end - pos) throw new IOException("mensagem da TV cortada");
            pos += n;
        }
    }

    static void varint(OutputStream out, long value) {
        try {
            while ((value & ~0x7fL) != 0) {
                out.write((int) ((value & 0x7f) | 0x80));
                value >>>= 7;
            }
            out.write((int) value);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Envia uma mensagem com o tamanho na frente. */
    public static void writeFrame(OutputStream out, byte[] message) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(message.length + 5);
        varint(frame, message.length);
        frame.write(message, 0, message.length);
        out.write(frame.toByteArray());
        out.flush();
    }

    /** Lê uma mensagem com o tamanho na frente. Lança {@link EOFException} se a TV fechou a conexão. */
    public static byte[] readFrame(InputStream in) throws IOException {
        long len = 0;
        for (int shift = 0; ; shift += 7) {
            int b = in.read();
            if (b < 0) throw new EOFException("a TV fechou a conexão");
            len |= (long) (b & 0x7f) << shift;
            if ((b & 0x80) == 0) break;
            if (shift > 28) throw new IOException("tamanho de mensagem inválido");
        }
        if (len > MAX_FRAME) throw new IOException("mensagem grande demais: " + len + " bytes");
        byte[] out = new byte[(int) len];
        int got = 0;
        while (got < out.length) {
            int n = in.read(out, got, out.length - got);
            if (n < 0) throw new EOFException("a TV fechou a conexão no meio de uma mensagem");
            got += n;
        }
        return out;
    }
}
