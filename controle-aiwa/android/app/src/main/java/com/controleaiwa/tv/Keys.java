package com.controleaiwa.tv;

/**
 * Teclas do controle. Os números são os códigos de tecla do Android (KeyEvent.KEYCODE_*), que é
 * o que a TV espera no protocolo; ficam aqui para a parte do protocolo não depender do Android.
 */
public final class Keys {
    private Keys() {}

    public static final int HOME = 3;
    public static final int BACK = 4;
    public static final int NUM_0 = 7;
    public static final int NUM_9 = 16;
    public static final int DPAD_UP = 19;
    public static final int DPAD_DOWN = 20;
    public static final int DPAD_LEFT = 21;
    public static final int DPAD_RIGHT = 22;
    public static final int DPAD_CENTER = 23;
    public static final int VOLUME_UP = 24;
    public static final int VOLUME_DOWN = 25;
    public static final int POWER = 26;
    public static final int MENU = 82;
    public static final int MEDIA_PLAY_PAUSE = 85;
    public static final int MEDIA_REWIND = 89;
    public static final int MEDIA_FAST_FORWARD = 90;
    public static final int VOLUME_MUTE = 164;
    public static final int INFO = 165;
    public static final int CHANNEL_UP = 166;
    public static final int CHANNEL_DOWN = 167;
    public static final int GUIDE = 172;
    public static final int CAPTIONS = 175;
    public static final int SETTINGS = 176;
    public static final int TV_INPUT = 178;
    public static final int PROG_RED = 183;
    public static final int PROG_GREEN = 184;
    public static final int PROG_YELLOW = 185;
    public static final int PROG_BLUE = 186;
    public static final int ASSIST = 219;

    public static int digit(int n) {
        if (n < 0 || n > 9) throw new IllegalArgumentException("dígito " + n);
        return NUM_0 + n;
    }

    /** Teclas que repetem enquanto o dedo fica no botão. */
    public static boolean repeats(int key) {
        return key == VOLUME_UP || key == VOLUME_DOWN || key == CHANNEL_UP || key == CHANNEL_DOWN
                || key == DPAD_UP || key == DPAD_DOWN || key == DPAD_LEFT || key == DPAD_RIGHT;
    }

    /** Nome da tecla para a tela ("Volume +"). */
    public static String label(int key) {
        if (key >= NUM_0 && key <= NUM_9) return String.valueOf(key - NUM_0);
        switch (key) {
            case HOME: return "Início";
            case BACK: return "Voltar";
            case DPAD_UP: return "Cima";
            case DPAD_DOWN: return "Baixo";
            case DPAD_LEFT: return "Esquerda";
            case DPAD_RIGHT: return "Direita";
            case DPAD_CENTER: return "OK";
            case VOLUME_UP: return "Volume +";
            case VOLUME_DOWN: return "Volume −";
            case POWER: return "Liga/desliga";
            case MENU: return "Menu";
            case MEDIA_PLAY_PAUSE: return "Play/pausa";
            case MEDIA_REWIND: return "Voltar o vídeo";
            case MEDIA_FAST_FORWARD: return "Avançar o vídeo";
            case VOLUME_MUTE: return "Mudo";
            case INFO: return "Info";
            case CHANNEL_UP: return "Canal +";
            case CHANNEL_DOWN: return "Canal −";
            case GUIDE: return "Guia";
            case CAPTIONS: return "Legendas";
            case SETTINGS: return "Ajustes";
            case TV_INPUT: return "Fonte";
            case PROG_RED: return "Vermelho";
            case PROG_GREEN: return "Verde";
            case PROG_YELLOW: return "Amarelo";
            case PROG_BLUE: return "Azul";
            case ASSIST: return "Google Assistente";
            default: return "Tecla " + key;
        }
    }
}
