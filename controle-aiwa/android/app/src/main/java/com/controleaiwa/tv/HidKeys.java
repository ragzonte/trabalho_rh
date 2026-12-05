package com.controleaiwa.tv;

/**
 * O controle por Bluetooth: o celular se apresenta à TV como um teclado com teclas de mídia
 * (Bluetooth HID, o mesmo tipo de aparelho que um controle remoto Bluetooth ou um teclado sem fio).
 *
 * Dois relatórios:
 *  - id 1, teclado: [modificadores, reservado, 6 teclas] (8 bytes), para setas, OK e números;
 *  - id 2, controle de consumo: um "uso" de 16 bits, para liga/desliga, volume, mídia, Início, Voltar...
 *
 * O Android da TV converte cada uso HID numa tecla do Android (setas -> DPAD, uso 0x30 -> POWER etc.),
 * então a TV reage como ao controle original.
 */
public final class HidKeys {
    private HidKeys() {}

    public static final int REPORT_KEYBOARD = 1;
    public static final int REPORT_CONSUMER = 2;

    /** Descritor HID: teclado (id 1) + controle de consumo (id 2). */
    public static final byte[] DESCRIPTOR = bytes(
            0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, REPORT_KEYBOARD,
            0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
            0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00,
            0xC0,
            0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, REPORT_CONSUMER,
            0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03, 0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
            0xC0);

    /** Como uma tecla do controle vai pelo Bluetooth. */
    public static final class Usage {
        public final int report;
        public final int code;

        Usage(int report, int code) {
            this.report = report;
            this.code = code;
        }

        /** O relatório com a tecla apertada. */
        public byte[] press() {
            return report == REPORT_KEYBOARD ? new byte[] {0, 0, (byte) code, 0, 0, 0, 0, 0} : new byte[] {(byte) (code & 0xff), (byte) (code >> 8)};
        }

        /** O relatório com a tecla solta. */
        public byte[] release() {
            return report == REPORT_KEYBOARD ? new byte[8] : new byte[2];
        }
    }

    /** A tecla do controle em HID, ou null se o Bluetooth não tem como mandá-la. */
    public static Usage of(int key) {
        if (key >= Keys.NUM_0 + 1 && key <= Keys.NUM_9) return kb(0x1E + (key - Keys.NUM_0 - 1)); // 1..9
        switch (key) {
            case Keys.NUM_0: return kb(0x27);
            case Keys.DPAD_UP: return kb(0x52);
            case Keys.DPAD_DOWN: return kb(0x51);
            case Keys.DPAD_LEFT: return kb(0x50);
            case Keys.DPAD_RIGHT: return kb(0x4F);
            case Keys.DPAD_CENTER: return kb(0x28); // Enter
            case Keys.MENU: return kb(0x76);
            case Keys.POWER: return cc(0x030);
            case Keys.HOME: return cc(0x223);
            case Keys.BACK: return cc(0x224);
            case Keys.VOLUME_UP: return cc(0x0E9);
            case Keys.VOLUME_DOWN: return cc(0x0EA);
            case Keys.VOLUME_MUTE: return cc(0x0E2);
            case Keys.CHANNEL_UP: return cc(0x09C);
            case Keys.CHANNEL_DOWN: return cc(0x09D);
            case Keys.MEDIA_PLAY_PAUSE: return cc(0x0CD);
            case Keys.MEDIA_FAST_FORWARD: return cc(0x0B3);
            case Keys.MEDIA_REWIND: return cc(0x0B4);
            case Keys.GUIDE: return cc(0x08D);
            case Keys.INFO: return cc(0x060);
            case Keys.CAPTIONS: return cc(0x061);
            case Keys.PROG_RED: return cc(0x069);
            case Keys.PROG_GREEN: return cc(0x06A);
            case Keys.PROG_BLUE: return cc(0x06B);
            case Keys.PROG_YELLOW: return cc(0x06C);
            case Keys.ASSIST: return cc(0x221); // pesquisa: abre o Google Assistente
            case Keys.SETTINGS: return cc(0x19F);
            default: return null;
        }
    }

    private static Usage kb(int code) {
        return new Usage(REPORT_KEYBOARD, code);
    }

    private static Usage cc(int code) {
        return new Usage(REPORT_CONSUMER, code);
    }

    private static byte[] bytes(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }
}
