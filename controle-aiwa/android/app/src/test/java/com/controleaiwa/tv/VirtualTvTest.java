package com.controleaiwa.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VirtualTvTest {
    @Test
    public void onlyPowerWorksInStandby() {
        VirtualTv tv = new VirtualTv();
        assertFalse(tv.isOn());
        tv.press(Keys.VOLUME_UP);
        tv.press(Keys.CHANNEL_UP);
        assertEquals(15, tv.volume());
        assertEquals(2, tv.channel());
        assertEquals("", tv.screen());
        tv.press(Keys.POWER);
        assertTrue(tv.isOn());
        assertEquals("Canal 2\nAiwa", tv.screen());
    }

    @Test
    public void volumeMuteAndLimits() {
        VirtualTv tv = on();
        tv.press(Keys.VOLUME_MUTE);
        assertTrue(tv.muted());
        tv.press(Keys.VOLUME_UP);
        assertFalse("mexer no volume tira o mudo", tv.muted());
        assertEquals(16, tv.volume());
        for (int i = 0; i < 200; i++) tv.press(Keys.VOLUME_UP);
        assertEquals(VirtualTv.MAX_VOLUME, tv.volume());
        for (int i = 0; i < 200; i++) tv.press(Keys.VOLUME_DOWN);
        assertEquals(0, tv.volume());
    }

    @Test
    public void channelsWrapAndDigitsTune() {
        VirtualTv tv = on();
        tv.press(Keys.CHANNEL_DOWN);
        assertEquals(1, tv.channel());
        tv.press(Keys.CHANNEL_DOWN);
        assertEquals(VirtualTv.MAX_CHANNEL, tv.channel());
        tv.press(Keys.CHANNEL_UP);
        assertEquals(1, tv.channel());
        tv.press(Keys.digit(1));
        tv.press(Keys.digit(3));
        assertEquals(13, tv.channel());
        assertEquals("Canal 13", tv.screen());
        tv.press(Keys.digit(0));
        assertEquals(130, tv.channel());
        tv.press(Keys.VOLUME_UP); // outra tecla recomeça o número
        tv.press(Keys.digit(5));
        assertEquals(5, tv.channel());
    }

    @Test
    public void inputsAppsHomeAndBack() {
        VirtualTv tv = on();
        tv.press(Keys.TV_INPUT);
        assertEquals("HDMI 1", tv.input());
        assertTrue(tv.screen().startsWith("HDMI 1\nSem sinal"));
        tv.openApp("Netflix");
        assertEquals("Netflix", tv.app());
        tv.press(Keys.BACK);
        assertEquals(null, tv.app());
        tv.press(Keys.HOME);
        assertEquals("Tela inicial", tv.app());
        tv.press(Keys.CHANNEL_UP);
        assertEquals(null, tv.app());
        assertEquals("TV", tv.input());
        tv.press(Keys.POWER);
        tv.openApp("YouTube");
        assertEquals("desligada não abre app", null, tv.app());
    }

    @Test
    public void everyKeyHasAName() {
        int[] keys = {Keys.HOME, Keys.BACK, Keys.DPAD_UP, Keys.DPAD_DOWN, Keys.DPAD_LEFT, Keys.DPAD_RIGHT, Keys.DPAD_CENTER,
                Keys.VOLUME_UP, Keys.VOLUME_DOWN, Keys.POWER, Keys.MENU, Keys.MEDIA_PLAY_PAUSE, Keys.MEDIA_REWIND,
                Keys.MEDIA_FAST_FORWARD, Keys.VOLUME_MUTE, Keys.INFO, Keys.CHANNEL_UP, Keys.CHANNEL_DOWN, Keys.GUIDE,
                Keys.CAPTIONS, Keys.SETTINGS, Keys.TV_INPUT, Keys.PROG_RED, Keys.PROG_GREEN, Keys.PROG_YELLOW, Keys.PROG_BLUE, Keys.ASSIST};
        for (int k : keys) assertFalse(Keys.label(k).startsWith("Tecla "));
        assertEquals("7", Keys.label(Keys.digit(7)));
    }

    private static VirtualTv on() {
        VirtualTv tv = new VirtualTv();
        tv.press(Keys.POWER);
        return tv;
    }
}
