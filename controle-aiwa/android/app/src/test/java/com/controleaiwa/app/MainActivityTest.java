package com.controleaiwa.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34})
public class MainActivityTest {
    @Test
    public void withoutTvTheButtonsDriveTheSimulatedTv() {
        ActivityController<MainActivity> ac = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ac.get();
        View root = a.findViewById(android.R.id.content);

        View bluetooth = find(root, "Parear por Bluetooth");
        assertNotNull("botão de parear por Bluetooth", bluetooth);
        assertEquals(View.VISIBLE, bluetooth.getVisibility());
        View wifi = find(root, "Parear com a TV pelo Wi-Fi");
        assertNotNull("botão de parear pelo Wi-Fi", wifi);
        assertEquals(View.VISIBLE, wifi.getVisibility());
        assertNotNull(find(root, "Liga/desliga"));
        assertNotNull(find(root, "Abrir Netflix"));
        assertNotNull(find(root, "Volume mais"));

        find(root, "Liga/desliga").performClick();
        find(root, "Abrir Netflix").performClick();
        String screen = text(root);
        assertTrue(screen, screen.contains("SIMULAÇÃO"));
        assertTrue(screen, screen.contains("Netflix"));
        ac.pause().stop().destroy();
    }

    private static View find(View v, String description) {
        if (description.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = find(g.getChildAt(i), description);
                if (f != null) return f;
            }
        }
        return null;
    }

    private static String text(View v) {
        List<String> out = new ArrayList<>();
        collect(v, out);
        return String.join(" | ", out);
    }

    private static void collect(View v, List<String> out) {
        if (v instanceof TextView) out.add(((TextView) v).getText().toString());
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) collect(((ViewGroup) v).getChildAt(i), out);
    }
}
