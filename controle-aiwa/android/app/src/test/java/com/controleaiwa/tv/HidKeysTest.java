package com.controleaiwa.tv;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class HidKeysTest {
    @Test
    public void arrowsOkAndDigitsAreKeyboardKeys() {
        assertEquals(0x52, HidKeys.of(Keys.DPAD_UP).code);
        assertEquals(0x51, HidKeys.of(Keys.DPAD_DOWN).code);
        assertEquals(0x50, HidKeys.of(Keys.DPAD_LEFT).code);
        assertEquals(0x4F, HidKeys.of(Keys.DPAD_RIGHT).code);
        assertEquals(0x28, HidKeys.of(Keys.DPAD_CENTER).code);
        assertEquals(0x1E, HidKeys.of(Keys.digit(1)).code);
        assertEquals(0x26, HidKeys.of(Keys.digit(9)).code);
        assertEquals(0x27, HidKeys.of(Keys.digit(0)).code);
        assertArrayEquals(new byte[] {0, 0, 0x52, 0, 0, 0, 0, 0}, HidKeys.of(Keys.DPAD_UP).press());
        assertArrayEquals(new byte[8], HidKeys.of(Keys.DPAD_UP).release());
        assertEquals(HidKeys.REPORT_KEYBOARD, HidKeys.of(Keys.digit(5)).report);
    }

    @Test
    public void tvKeysAreConsumerUsagesLittleEndian() {
        HidKeys.Usage power = HidKeys.of(Keys.POWER);
        assertEquals(HidKeys.REPORT_CONSUMER, power.report);
        assertArrayEquals(new byte[] {0x30, 0}, power.press());
        assertArrayEquals(new byte[] {0x23, 0x02}, HidKeys.of(Keys.HOME).press());
        assertArrayEquals(new byte[] {0x24, 0x02}, HidKeys.of(Keys.BACK).press());
        assertArrayEquals(new byte[] {(byte) 0xE9, 0}, HidKeys.of(Keys.VOLUME_UP).press());
        assertArrayEquals(new byte[2], HidKeys.of(Keys.VOLUME_UP).release());
    }

    @Test
    public void everyRemoteButtonExceptInputHasAUsage() {
        int[] keys = {Keys.HOME, Keys.BACK, Keys.DPAD_UP, Keys.DPAD_DOWN, Keys.DPAD_LEFT, Keys.DPAD_RIGHT, Keys.DPAD_CENTER,
                Keys.VOLUME_UP, Keys.VOLUME_DOWN, Keys.POWER, Keys.MENU, Keys.MEDIA_PLAY_PAUSE, Keys.MEDIA_REWIND,
                Keys.MEDIA_FAST_FORWARD, Keys.VOLUME_MUTE, Keys.INFO, Keys.CHANNEL_UP, Keys.CHANNEL_DOWN, Keys.GUIDE,
                Keys.SETTINGS, Keys.PROG_RED, Keys.PROG_GREEN, Keys.PROG_YELLOW, Keys.PROG_BLUE, Keys.ASSIST};
        for (int k : keys) assertNotNull(Keys.label(k), HidKeys.of(k));
        assertNull("Fonte não tem tecla HID padrão", HidKeys.of(Keys.TV_INPUT));
    }

    @Test
    public void descriptorDeclaresBothReports() {
        byte[] d = HidKeys.DESCRIPTOR;
        int reportIds = 0, collections = 0, ends = 0;
        for (int i = 0; i < d.length; i++) {
            int b = d[i] & 0xff;
            if (b == 0x85) reportIds++;
            if (b == 0xA1) collections++;
            if (b == 0xC0) ends++;
        }
        assertEquals(2, reportIds);
        assertEquals(2, collections);
        assertEquals(2, ends);
    }
}
