package com.controleaiwa.tv;

import java.util.Locale;

/**
 * A TV de mentira do modo simulação: uma Aiwa 43" que reage às teclas como a de verdade reagiria
 * (liga e desliga, volume, mudo, canais, fontes, apps). Serve para conhecer o controle sem a TV e
 * para mostrar o que cada botão faz. Não fala com a rede.
 */
public final class VirtualTv {
    public static final String MODEL = "Aiwa 43\" Smart TV";
    static final String[] INPUTS = {"TV", "HDMI 1", "HDMI 2", "HDMI 3", "AV"};
    public static final int MAX_VOLUME = 100;
    public static final int MAX_CHANNEL = 999;

    private boolean on;
    private int volume = 15;
    private boolean muted;
    private int channel = 2;
    private int input;
    private String app;
    private String typed = "";
    private String overlay = "";

    public boolean isOn() {
        return on;
    }

    public int volume() {
        return volume;
    }

    public boolean muted() {
        return muted;
    }

    public int channel() {
        return channel;
    }

    public String input() {
        return INPUTS[input];
    }

    public String app() {
        return app;
    }

    /** Aplica uma tecla. */
    public void press(int key) {
        if (key == Keys.POWER) {
            on = !on;
            app = null;
            typed = "";
            overlay = on ? "Aiwa" : "";
            return;
        }
        if (!on) return; // em espera só o liga/desliga responde
        if (key >= Keys.NUM_0 && key <= Keys.NUM_9) {
            typed = (typed + (key - Keys.NUM_0));
            if (typed.length() > 3) typed = typed.substring(typed.length() - 3);
            int n = Integer.parseInt(typed);
            if (n >= 1) {
                channel = n;
                app = null;
                input = 0;
            }
            overlay = "Canal " + typed;
            return;
        }
        typed = "";
        switch (key) {
            case Keys.VOLUME_UP:
                volume = Math.min(MAX_VOLUME, volume + 1);
                muted = false;
                overlay = "Volume " + volume;
                break;
            case Keys.VOLUME_DOWN:
                volume = Math.max(0, volume - 1);
                muted = false;
                overlay = "Volume " + volume;
                break;
            case Keys.VOLUME_MUTE:
                muted = !muted;
                overlay = muted ? "Mudo" : "Volume " + volume;
                break;
            case Keys.CHANNEL_UP:
                channel = channel >= MAX_CHANNEL ? 1 : channel + 1;
                app = null;
                input = 0;
                overlay = "Canal " + channel;
                break;
            case Keys.CHANNEL_DOWN:
                channel = channel <= 1 ? MAX_CHANNEL : channel - 1;
                app = null;
                input = 0;
                overlay = "Canal " + channel;
                break;
            case Keys.TV_INPUT:
                input = (input + 1) % INPUTS.length;
                app = null;
                overlay = "Fonte: " + INPUTS[input];
                break;
            case Keys.HOME:
                app = "Tela inicial";
                overlay = "";
                break;
            case Keys.BACK:
                if (app != null) app = null;
                overlay = "";
                break;
            default:
                overlay = Keys.label(key);
        }
    }

    /** Abre um app pelo nome (Netflix, YouTube...). */
    public void openApp(String name) {
        if (!on) return;
        app = name;
        typed = "";
        overlay = "";
    }

    /** O que aparece na tela da TV, em até duas linhas. */
    public String screen() {
        if (!on) return "";
        String main;
        if (app != null) main = app;
        else if (input != 0) main = INPUTS[input] + "\nSem sinal";
        else main = String.format(Locale.ROOT, "Canal %d", channel);
        if (overlay.isEmpty() || overlay.equals(main)) return main;
        return main + "\n" + overlay;
    }
}
