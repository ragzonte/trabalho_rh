package com.controleaiwa.tv;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * O controle remoto em si (porta 6466), depois do pareamento.
 *
 * <pre>
 *                                      <--   RemoteConfigure (o que a TV sabe fazer, fabricante, modelo)
 *   RemoteConfigure (o que o app usa)  -->
 *                                      <--   RemoteSetActive
 *   RemoteSetActive                    -->
 *                                      <--   RemoteStart (TV ligada ou em espera), volume...
 *   RemoteKeyInject (tecla)            -->   ... e a TV pergunta "ainda está aí?" a cada ~5 s:
 *                                      <--   RemotePingRequest
 *   RemotePingResponse                 -->
 * </pre>
 *
 * {@link #run()} fica lendo a conexão (numa thread própria) e responde sozinho ao que precisa;
 * as teclas saem por {@link #sendKey}, de qualquer thread.
 */
public final class RemoteSession {
    // Recursos do protocolo (campo code1): o app usa estes; a TV responde com os que tem.
    static final int FEATURE_PING = 1;
    static final int FEATURE_KEY = 2;
    static final int FEATURE_POWER = 32;
    static final int FEATURE_VOLUME = 64;
    static final int FEATURE_APP_LINK = 512;
    static final int FEATURES = FEATURE_PING | FEATURE_KEY | FEATURE_POWER | FEATURE_VOLUME | FEATURE_APP_LINK;

    public static final int DIRECTION_START_LONG = 1;
    public static final int DIRECTION_END_LONG = 2;
    public static final int DIRECTION_SHORT = 3;

    /** O que a TV conta durante a conexão. Chamado na thread de leitura. */
    public interface Listener {
        /** A TV aceitou o controle: dá para mandar teclas. */
        void onReady(String vendor, String model);

        /** TV ligada (true) ou em espera (false). */
        void onPower(boolean on);

        void onVolume(int level, int max, boolean muted);
    }

    private final InputStream in;
    private final OutputStream out;
    private final Listener listener;
    private final String clientName;
    private final Object writeLock = new Object();
    private volatile int active = FEATURES;
    private volatile boolean ready;
    private String vendor = "";
    private String model = "";

    public RemoteSession(InputStream in, OutputStream out, String clientName, Listener listener) {
        this.in = in;
        this.out = out;
        this.clientName = clientName;
        this.listener = listener;
    }

    public boolean isReady() {
        return ready;
    }

    /** Lê e responde as mensagens da TV até a conexão cair (aí lança a IOException). */
    public void run() throws IOException {
        while (true) handle(Proto.readFrame(in));
    }

    /** Uma tecla: código de tecla do Android (KeyEvent.KEYCODE_*) e {@link #DIRECTION_SHORT} etc. */
    public void sendKey(int keyCode, int direction) throws IOException {
        send(new Proto.Writer().message(10, new Proto.Writer().uint(1, keyCode).uint(2, direction)));
    }

    /** Abre um app na TV pelo endereço (ex.: https://www.netflix.com/title). */
    public void launchApp(String link) throws IOException {
        send(new Proto.Writer().message(90, new Proto.Writer().string(1, link)));
    }

    void handle(byte[] frame) throws IOException {
        Proto.Reader r = new Proto.Reader(frame);
        while (r.next()) {
            if (r.wire() != Proto.LENGTH) {
                r.skip();
                continue;
            }
            switch (r.field()) {
                case 1: onConfigure(r.message()); break;
                case 2: r.skip(); onSetActive(); break;
                case 8: onPing(r.message()); break;
                case 40: onStart(r.message()); break;
                case 50: onVolume(r.message()); break;
                default: r.skip();
            }
        }
    }

    private void onConfigure(Proto.Reader cfg) throws IOException {
        int supported = FEATURES;
        while (cfg.next()) {
            if (cfg.field() == 1 && cfg.wire() == Proto.VARINT) supported = cfg.int32();
            else if (cfg.field() == 2 && cfg.wire() == Proto.LENGTH) {
                Proto.Reader info = cfg.message();
                while (info.next()) {
                    if (info.field() == 1 && info.wire() == Proto.LENGTH) model = info.string();
                    else if (info.field() == 2 && info.wire() == Proto.LENGTH) vendor = info.string();
                    else info.skip();
                }
            } else cfg.skip();
        }
        active = FEATURES & supported;
        Proto.Writer device = new Proto.Writer()
                .string(1, clientName)
                .string(2, clientName)
                .uint(3, 1)
                .string(4, "1")
                .string(5, "atvremote")
                .string(6, "1.0.0");
        send(new Proto.Writer().message(1, new Proto.Writer().int32(1, active).message(2, device)));
    }

    private void onSetActive() throws IOException {
        send(new Proto.Writer().message(2, new Proto.Writer().int32(1, active)));
        if (!ready) {
            ready = true;
            listener.onReady(vendor, model);
        }
    }

    private void onPing(Proto.Reader ping) throws IOException {
        int val1 = 0;
        while (ping.next()) {
            if (ping.field() == 1 && ping.wire() == Proto.VARINT) val1 = ping.int32();
            else ping.skip();
        }
        Proto.Writer pong = new Proto.Writer();
        if (val1 != 0) pong.int32(1, val1);
        send(new Proto.Writer().message(9, pong));
    }

    private void onStart(Proto.Reader start) throws IOException {
        boolean on = false;
        while (start.next()) {
            if (start.field() == 1 && start.wire() == Proto.VARINT) on = start.bool();
            else start.skip();
        }
        listener.onPower(on);
    }

    private void onVolume(Proto.Reader vol) throws IOException {
        int max = 0, level = 0;
        boolean muted = false;
        while (vol.next()) {
            if (vol.wire() != Proto.VARINT) {
                vol.skip();
                continue;
            }
            switch (vol.field()) {
                case 6: max = vol.int32(); break;
                case 7: level = vol.int32(); break;
                case 8: muted = vol.bool(); break;
                default: vol.varint();
            }
        }
        listener.onVolume(level, max, muted);
    }

    private void send(Proto.Writer message) throws IOException {
        synchronized (writeLock) {
            Proto.writeFrame(out, message.toByteArray());
        }
    }
}
