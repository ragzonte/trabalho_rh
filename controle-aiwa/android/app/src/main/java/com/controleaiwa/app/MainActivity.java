package com.controleaiwa.app;

import android.app.Activity;
import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.widget.ArrayAdapter;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.controleaiwa.tv.HidKeys;
import com.controleaiwa.tv.Keys;
import com.controleaiwa.tv.PairingSession;
import com.controleaiwa.tv.RemoteSession;
import com.controleaiwa.tv.VirtualTv;

import java.util.ArrayList;
import java.util.List;

/**
 * O controle remoto. Sem TV pareada, os botões comandam a TV simulada (a tela no alto mostra o
 * que aconteceria); com a TV conectada, vão para a TV de verdade.
 */
public final class MainActivity extends Activity implements TvController.Ui, BluetoothRemote.Listener {
    private static final int REQ_BT_PERMISSIONS = 1;
    private static final int REQ_BT_ENABLE = 2;
    private static final int REQ_BT_VISIBLE = 3;

    /** Apps com botão próprio no controle: nome, cor e endereço que a TV abre. */
    static final String[][] APPS = {
            {"Netflix", "#E50914", "https://www.netflix.com/title"},
            {"YouTube", "#FF0000", "https://www.youtube.com"},
            {"Prime Video", "#00A8E1", "https://app.primevideo.com"},
            {"Globoplay", "#FB0234", "https://globoplay.globo.com"},
    };

    private TvController controller;
    private final VirtualTv virtualTv = new VirtualTv();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView screenTitle;
    private TextView screenText;
    private TextView screenBadge;
    private TextView statusText;
    private View statusDot;
    private Button pairButton;
    private ProgressBar busy;
    private boolean simulationHintShown;
    private String lastKey = "";
    private int realVolume = -1;
    private int realVolumeMax;
    private boolean realMuted;
    private Boolean realPower;
    private AlertDialog dialog;
    private BluetoothRemote bt;
    private Button btButton;
    private AlertDialog btPicker;
    private ArrayAdapter<String> btAdapter;
    private final List<BluetoothDevice> btDevices = new ArrayList<>();
    private boolean btWantsSearch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        controller = new TvController(this);
        controller.attach(this);
        controller.autoConnect();
        if (Build.VERSION.SDK_INT >= 28) {
            bt = new BluetoothRemote(this, this);
            // já pareado por Bluetooth antes: reconecta sozinho (se o Bluetooth está ligado e há permissão)
            if (bt.savedTv() != null && bt.enabled() && hasBtPermissions()) bt.start(false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (controller != null && controller.hasPairedTv() && controller.state() == TvController.State.DISCONNECTED) controller.autoConnect();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (dialog != null) dialog.dismiss();
        if (controller != null) controller.close();
        if (bt != null) bt.close();
        super.onDestroy();
    }

    // --- montagem da tela -------------------------------------------------------------------

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = vertical();
        page.setPadding(dp(16), dp(12), dp(16), dp(24));
        scroll.addView(page, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // cabeçalho
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Controle Aiwa", 20, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageButton more = iconButton(R.drawable.ic_more, "Mais opções", Color.TRANSPARENT, 40);
        more.setOnClickListener(this::showMenu);
        header.addView(more);
        page.addView(header);

        page.addView(buildScreen(), marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 8));

        // situação e o botão de parear
        LinearLayout status = horizontal();
        status.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = new View(this);
        statusDot.setBackground(round(color(R.color.muted_text), dp(5)));
        status.addView(statusDot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        statusText = text("", 14, color(R.color.muted_text));
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        stp.leftMargin = dp(8);
        status.addView(statusText, stp);
        busy = new ProgressBar(this);
        busy.setIndeterminateTintList(ColorStateList.valueOf(color(R.color.accent)));
        busy.setVisibility(View.GONE);
        status.addView(busy, new LinearLayout.LayoutParams(dp(20), dp(20)));
        page.addView(status, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 12));

        btButton = new Button(this);
        btButton.setText("Parear por Bluetooth");
        btButton.setAllCaps(false);
        btButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btButton.setTypeface(Typeface.DEFAULT_BOLD);
        btButton.setTextColor(Color.WHITE);
        btButton.setBackground(keyBackground(color(R.color.accent), dp(26)));
        btButton.setContentDescription("Parear por Bluetooth");
        btButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            startBluetoothPairing();
        });
        LinearLayout.LayoutParams bbp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        bbp.topMargin = dp(10);
        page.addView(btButton, bbp);

        pairButton = new Button(this);
        pairButton.setText("Parear pelo Wi-Fi");
        pairButton.setAllCaps(false);
        pairButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        pairButton.setTextColor(Color.WHITE);
        pairButton.setBackground(keyBackground(color(R.color.key), dp(22)));
        pairButton.setContentDescription("Parear com a TV pelo Wi-Fi");
        pairButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            controller.pairButton(false);
        });
        LinearLayout.LayoutParams pbp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        pbp.topMargin = dp(8);
        page.addView(pairButton, pbp);

        page.addView(buildRemote(), marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 16));

        TextView note = text("App independente, não oficial da Aiwa. Funciona com TVs Aiwa com Android TV ou Google TV, por Bluetooth (Android 9 ou mais novo) ou pelo Wi-Fi.", 12, color(R.color.muted_text));
        note.setGravity(Gravity.CENTER);
        page.addView(note, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 16));
        return scroll;
    }

    /** A "TV" no alto: 16:9, mostra a TV simulada ou o estado da TV de verdade. */
    private View buildScreen() {
        FrameLayout frame = new FrameLayout(this) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int w = MeasureSpec.getSize(widthSpec);
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(w * 9 / 16, MeasureSpec.EXACTLY));
            }
        };
        GradientDrawable bezel = new GradientDrawable();
        bezel.setColor(color(R.color.screen));
        bezel.setCornerRadius(dp(10));
        bezel.setStroke(dp(4), Color.parseColor("#2A2A2E"));
        frame.setBackground(bezel);
        frame.setPadding(dp(14), dp(10), dp(14), dp(10));

        screenTitle = text("", 13, color(R.color.muted_text));
        frame.addView(screenTitle, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
        screenBadge = text("", 11, Color.WHITE);
        screenBadge.setPadding(dp(8), dp(2), dp(8), dp(2));
        frame.addView(screenBadge, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
        screenText = text("", 22, Color.WHITE);
        screenText.setGravity(Gravity.CENTER);
        screenText.setTypeface(Typeface.DEFAULT_BOLD);
        frame.addView(screenText, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        TextView brand = text("aiwa", 12, Color.parseColor("#8A8F98"));
        brand.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));
        frame.addView(brand, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        frame.setContentDescription("Tela da TV");
        return frame;
    }

    private View buildRemote() {
        LinearLayout body = vertical();
        GradientDrawable shell = new GradientDrawable();
        shell.setColor(color(R.color.body));
        shell.setCornerRadius(dp(36));
        shell.setStroke(dp(1), color(R.color.body_edge));
        body.setBackground(shell);
        body.setPadding(dp(18), dp(20), dp(18), dp(22));
        body.setGravity(Gravity.CENTER_HORIZONTAL);

        // liga/desliga, fonte, assistente, ajustes
        LinearLayout top = row();
        top.addView(keyIcon(Keys.POWER, R.drawable.ic_power, "Liga/desliga", color(R.color.power), 56), weight());
        top.addView(keyIcon(Keys.TV_INPUT, R.drawable.ic_input, "Fonte", color(R.color.key), 48), weight());
        top.addView(keyIcon(Keys.ASSIST, R.drawable.ic_mic, "Google Assistente", color(R.color.key), 48), weight());
        top.addView(keyIcon(Keys.SETTINGS, R.drawable.ic_settings, "Ajustes", color(R.color.key), 48), weight());
        body.addView(top, fullWidth());

        // teclado numérico
        for (int r = 0; r < 3; r++) {
            LinearLayout line = row();
            for (int c = 1; c <= 3; c++) {
                int n = r * 3 + c;
                line.addView(keyText(Keys.digit(n), String.valueOf(n), 20, 64, 44), weight());
            }
            body.addView(line, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 8));
        }
        LinearLayout last = row();
        last.addView(keyText(Keys.GUIDE, "Guia", 13, 64, 44), weight());
        last.addView(keyText(Keys.digit(0), "0", 20, 64, 44), weight());
        last.addView(keyText(Keys.INFO, "Info", 13, 64, 44), weight());
        body.addView(last, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 8));

        // apps
        LinearLayout apps1 = row();
        LinearLayout apps2 = row();
        for (int i = 0; i < APPS.length; i++) {
            (i < 2 ? apps1 : apps2).addView(appButton(APPS[i][0], Color.parseColor(APPS[i][1]), APPS[i][2]), weight());
        }
        body.addView(apps1, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 18));
        body.addView(apps2, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 8));

        // direcional
        body.addView(buildDpad(), marginTop(ViewGroup.LayoutParams.WRAP_CONTENT, 20));

        // voltar, início, menu
        LinearLayout nav = row();
        nav.addView(keyIcon(Keys.BACK, R.drawable.ic_back, "Voltar", color(R.color.key), 52), weight());
        nav.addView(keyIcon(Keys.HOME, R.drawable.ic_home, "Início", color(R.color.key), 52), weight());
        nav.addView(keyIcon(Keys.MENU, R.drawable.ic_menu, "Menu", color(R.color.key), 52), weight());
        body.addView(nav, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 18));

        // volume e canal, mudo no meio
        LinearLayout rockers = row();
        rockers.setGravity(Gravity.CENTER);
        rockers.addView(rocker("VOL", Keys.VOLUME_UP, Keys.VOLUME_DOWN, "Volume"), weight());
        LinearLayout middle = vertical();
        middle.setGravity(Gravity.CENTER);
        middle.addView(keyIcon(Keys.VOLUME_MUTE, R.drawable.ic_mute, "Mudo", color(R.color.key), 52));
        rockers.addView(middle, weight());
        rockers.addView(rocker("CH", Keys.CHANNEL_UP, Keys.CHANNEL_DOWN, "Canal"), weight());
        body.addView(rockers, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 18));

        // mídia
        LinearLayout media = row();
        media.addView(keyIcon(Keys.MEDIA_REWIND, R.drawable.ic_rew, "Voltar o vídeo", color(R.color.key), 46), weight());
        media.addView(keyIcon(Keys.MEDIA_PLAY_PAUSE, R.drawable.ic_play_pause, "Play/pausa", color(R.color.key), 46), weight());
        media.addView(keyIcon(Keys.MEDIA_FAST_FORWARD, R.drawable.ic_ff, "Avançar o vídeo", color(R.color.key), 46), weight());
        body.addView(media, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 18));

        // teclas coloridas
        LinearLayout colors = row();
        int[][] prog = {{Keys.PROG_RED, Color.parseColor("#E53935")}, {Keys.PROG_GREEN, Color.parseColor("#43A047")},
                {Keys.PROG_YELLOW, Color.parseColor("#FDD835")}, {Keys.PROG_BLUE, Color.parseColor("#1E88E5")}};
        for (int[] p : prog) {
            View v = keyText(p[0], "", 10, 52, 18);
            v.setBackground(keyBackground(p[1], dp(9)));
            v.setContentDescription(Keys.label(p[0]));
            colors.addView(v, weight());
        }
        body.addView(colors, marginTop(LinearLayout.LayoutParams.MATCH_PARENT, 16));

        TextView brand = text("aiwa", 18, Color.parseColor("#C9CDD3"));
        brand.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC));
        body.addView(brand, marginTop(ViewGroup.LayoutParams.WRAP_CONTENT, 18));
        return body;
    }

    private View buildDpad() {
        int size = dp(210);
        FrameLayout pad = new FrameLayout(this);
        View ring = new View(this);
        ring.setBackground(round(color(R.color.key), size / 2));
        pad.addView(ring, new FrameLayout.LayoutParams(size, size));
        int arm = dp(64);
        pad.addView(keyIcon(Keys.DPAD_UP, R.drawable.ic_up, "Cima", Color.TRANSPARENT, 64), new FrameLayout.LayoutParams(arm, arm, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        pad.addView(keyIcon(Keys.DPAD_DOWN, R.drawable.ic_down, "Baixo", Color.TRANSPARENT, 64), new FrameLayout.LayoutParams(arm, arm, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        pad.addView(keyIcon(Keys.DPAD_LEFT, R.drawable.ic_left, "Esquerda", Color.TRANSPARENT, 64), new FrameLayout.LayoutParams(arm, arm, Gravity.START | Gravity.CENTER_VERTICAL));
        pad.addView(keyIcon(Keys.DPAD_RIGHT, R.drawable.ic_right, "Direita", Color.TRANSPARENT, 64), new FrameLayout.LayoutParams(arm, arm, Gravity.END | Gravity.CENTER_VERTICAL));
        View ok = keyText(Keys.DPAD_CENTER, "OK", 18, 84, 84);
        ok.setBackground(keyBackground(color(R.color.key_pressed), dp(42)));
        pad.addView(ok, new FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER));
        pad.setLayoutParams(new ViewGroup.LayoutParams(size, size));
        FrameLayout holder = new FrameLayout(this);
        holder.addView(pad, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        return holder;
    }

    /** Tecla dupla vertical (volume, canal): + em cima, − embaixo, nome no meio. */
    private View rocker(String label, int upKey, int downKey, String spoken) {
        LinearLayout col = vertical();
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setBackground(round(color(R.color.key), dp(30)));
        View up = keyText(upKey, "+", 24, 60, 54);
        up.setBackground(keyBackground(Color.TRANSPARENT, dp(30)));
        up.setContentDescription(spoken + " mais");
        View down = keyText(downKey, "−", 24, 60, 54);
        down.setBackground(keyBackground(Color.TRANSPARENT, dp(30)));
        down.setContentDescription(spoken + " menos");
        TextView name = text(label, 12, color(R.color.muted_text));
        name.setGravity(Gravity.CENTER);
        col.addView(up, new LinearLayout.LayoutParams(dp(60), dp(54)));
        col.addView(name);
        col.addView(down, new LinearLayout.LayoutParams(dp(60), dp(54)));
        FrameLayout holder = new FrameLayout(this);
        holder.addView(col, new FrameLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        return holder;
    }

    private View appButton(String name, int bg, String link) {
        Button b = new Button(this);
        b.setText(name);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.WHITE);
        b.setBackground(keyBackground(bg, dp(12)));
        b.setContentDescription("Abrir " + name);
        b.setMinHeight(dp(44));
        b.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            if (btConnected() && !controller.isConnected()) {
                toast("Pelo Bluetooth os apps não abrem direto: use Início e escolha " + name + " na TV. (Pelo Wi-Fi o botão abre o app.)");
            } else if (controller.isConnected()) {
                controller.launchApp(link);
                showLast("Abrindo " + name);
            } else {
                virtualTv.openApp(name);
                simulated("Abrir " + name);
            }
        });
        FrameLayout holder = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        holder.addView(b, lp);
        return holder;
    }

    private View keyIcon(int key, int icon, String description, int bg, int sizeDp) {
        ImageButton b = iconButton(icon, description, bg, sizeDp);
        bindKey(b, key);
        FrameLayout holder = new FrameLayout(this);
        holder.addView(b, new FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER));
        return holder;
    }

    private View keyText(int key, String label, int textSp, int widthDp, int heightDp) {
        TextView b = text(label, textSp, color(R.color.key_text));
        b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(keyBackground(color(R.color.key), dp(heightDp / 2)));
        b.setContentDescription(Keys.label(key));
        b.setClickable(true);
        b.setFocusable(true);
        b.setMinWidth(dp(widthDp));
        b.setMinHeight(dp(heightDp));
        bindKey(b, key);
        FrameLayout holder = new FrameLayout(this);
        holder.addView(b, new FrameLayout.LayoutParams(dp(widthDp), dp(heightDp), Gravity.CENTER));
        return holder;
    }

    private ImageButton iconButton(int icon, String description, int bg, int sizeDp) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.setBackground(keyBackground(bg, dp(sizeDp) / 2));
        b.setContentDescription(description);
        b.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        return b;
    }

    /** Toque = uma tecla; volume, canal e setas repetem enquanto o dedo fica no botão. */
    private void bindKey(View v, int key) {
        if (!Keys.repeats(key)) {
            v.setOnClickListener(x -> {
                x.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                press(key);
            });
            return;
        }
        final Runnable[] repeat = new Runnable[1];
        repeat[0] = () -> {
            press(key);
            handler.postDelayed(repeat[0], 130);
        };
        v.setOnTouchListener((x, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x.setPressed(true);
                    x.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    press(key);
                    handler.postDelayed(repeat[0], 450);
                    return true;
                case MotionEvent.ACTION_UP:
                    x.performClick();
                    // fall through
                case MotionEvent.ACTION_CANCEL:
                    x.setPressed(false);
                    handler.removeCallbacks(repeat[0]);
                    return true;
                default:
                    return true;
            }
        });
        // leitor de tela e teclado: um toque = uma tecla
        v.setOnClickListener(x -> {
            if (!x.isInTouchMode()) press(key);
        });
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) {
                    press(key);
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
    }

    private void press(int key) {
        if (btConnected()) {
            if (bt.send(key)) {
                showLast(Keys.label(key));
                return;
            }
            if (HidKeys.of(key) == null && !controller.isConnected()) {
                toast("A tecla " + Keys.label(key) + " não existe no controle Bluetooth.");
                return;
            }
        }
        if (controller.isConnected()) {
            controller.press(key, RemoteSession.DIRECTION_SHORT);
            showLast(Keys.label(key));
        } else {
            virtualTv.press(key);
            simulated(Keys.label(key));
        }
    }

    // --- tela da TV ---------------------------------------------------------------------------

    private void simulated(String what) {
        lastKey = what;
        if (!simulationHintShown && !controller.hasPairedTv()) {
            simulationHintShown = true;
            toast("Modo simulação: pareie para comandar a TV de verdade.");
        }
        renderScreen();
    }

    private void showLast(String what) {
        lastKey = what;
        renderScreen();
    }

    private void renderScreen() {
        boolean viaBt = btConnected();
        if (viaBt || (controller != null && controller.isConnected())) {
            screenTitle.setText(viaBt && !controller.isConnected() ? bt.savedName() : controller.tvName());
            screenBadge.setText(viaBt ? "BLUETOOTH" : "WI-FI");
            screenBadge.setBackground(round(color(R.color.ok_green), dp(8)));
            StringBuilder sb = new StringBuilder();
            if (realPower != null) sb.append(realPower ? "Ligada" : "Em espera");
            if (realVolume >= 0) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(realMuted ? "Mudo" : "Volume " + realVolume + (realVolumeMax > 0 && realVolumeMax != 100 ? "/" + realVolumeMax : ""));
            }
            if (!lastKey.isEmpty()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append("› ").append(lastKey);
            }
            screenText.setText(sb.length() == 0 ? "Pronta para receber comandos" : sb.toString());
            screenText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            return;
        }
        screenTitle.setText(VirtualTv.MODEL);
        screenBadge.setText("SIMULAÇÃO");
        screenBadge.setBackground(round(Color.parseColor("#5B5F68"), dp(8)));
        String s = virtualTv.screen();
        if (!virtualTv.isOn()) {
            screenText.setText(lastKey.isEmpty() ? "TV desligada\nToque em ⏻ para ligar" : "TV desligada");
            screenText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            screenText.setTextColor(Color.parseColor("#6B7078"));
        } else {
            screenText.setText(s + (virtualTv.muted() ? "\n🔇" : ""));
            screenText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            screenText.setTextColor(Color.WHITE);
        }
    }

    // --- TvController.Ui ------------------------------------------------------------------------

    @Override
    public void onState(TvController.State state, String text) {
        statusText.setText(text);
        boolean working = state == TvController.State.SEARCHING || state == TvController.State.PAIRING || state == TvController.State.CONNECTING;
        busy.setVisibility(working ? View.VISIBLE : View.GONE);
        int dot;
        switch (state) {
            case CONNECTED: dot = color(R.color.ok_green); break;
            case DISCONNECTED: dot = color(R.color.warn); break;
            case NOT_PAIRED: dot = color(R.color.muted_text); break;
            default: dot = color(R.color.accent);
        }
        statusDot.setBackground(round(dot, dp(5)));
        pairButton.setEnabled(!working);
        pairButton.setAlpha(working ? 0.6f : 1f);
        if (state == TvController.State.CONNECTED) {
            if (pairButton.getVisibility() != View.GONE) lastKey = ""; // o que foi apertado na simulação não vale para a TV
            pairButton.setVisibility(View.GONE);
        } else {
            pairButton.setVisibility(View.VISIBLE);
            pairButton.setText(working ? "Aguarde…" : controller != null && controller.hasPairedTv() && state == TvController.State.DISCONNECTED ? "Reconectar pelo Wi-Fi" : "Parear pelo Wi-Fi");
        }
        if (btConnected()) statusText.setText("Conectado por Bluetooth a " + bt.savedName() + (state == TvController.State.CONNECTED ? " (e pelo Wi-Fi)" : ""));
        if (state != TvController.State.CONNECTED) {
            realPower = null;
            realVolume = -1;
        }
        renderScreen();
    }

    @Override
    public void chooseTv(List<TvFinder.Found> tvs, TvController.Answer<TvFinder.Found> answer) {
        String[] names = new String[tvs.size()];
        for (int i = 0; i < names.length; i++) names[i] = tvs.get(i).name + "  (" + tvs.get(i).host + ")";
        final boolean[] done = {false};
        dialog = new AlertDialog.Builder(this, R.style.Dialog)
                .setTitle("Qual é a sua TV Aiwa?")
                .setItems(names, (d, which) -> {
                    done[0] = true;
                    answer.give(tvs.get(which));
                })
                .setNegativeButton("Cancelar", null)
                .setOnDismissListener(d -> {
                    if (!done[0]) answer.give(null);
                })
                .show();
    }

    @Override
    public void askAddress(String why, TvController.Answer<String> answer) {
        EditText input = new EditText(this);
        input.setHint("Ex.: 192.168.0.25");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setSingleLine(true);
        final boolean[] done = {false};
        dialog = new AlertDialog.Builder(this, R.style.Dialog)
                .setTitle("TV não encontrada")
                .setMessage(why)
                .setView(padded(input))
                .setPositiveButton("Tentar este endereço", (d, w) -> {
                    String host = input.getText().toString().trim();
                    done[0] = true;
                    answer.give(host.isEmpty() ? null : host);
                })
                .setNeutralButton("Procurar de novo", (d, w) -> {
                    done[0] = true;
                    answer.give(null);
                    handler.postDelayed(() -> controller.pairButton(true), 300);
                })
                .setNegativeButton("Cancelar", null)
                .setOnDismissListener(d -> {
                    if (!done[0]) answer.give(null);
                })
                .show();
    }

    @Override
    public void askCode(String tvName, String error, TvController.Answer<String> answer) {
        EditText input = new EditText(this);
        input.setHint("Código de 6 caracteres");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        input.setFilters(new InputFilter[] {new InputFilter.AllCaps(), new InputFilter.LengthFilter(6)});
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        input.setLetterSpacing(0.3f);
        input.setGravity(Gravity.CENTER);
        input.setSingleLine(true);
        final boolean[] done = {false};
        String message = "Apareceu um código na tela de " + tvName + ". Digite aqui (letras de A a F e números).";
        if (error != null) message = error + "\n\n" + message;
        AlertDialog d = new AlertDialog.Builder(this, R.style.Dialog)
                .setTitle("Código da TV")
                .setMessage(message)
                .setView(padded(input))
                .setPositiveButton("Parear", (x, w) -> {
                    done[0] = true;
                    answer.give(input.getText().toString());
                })
                .setNegativeButton("Cancelar", null)
                .setOnDismissListener(x -> {
                    if (!done[0]) answer.give(null);
                })
                .create();
        // com os 6 caracteres certos digitados, confirma sozinho: nem precisa tocar em "Parear"
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (!done[0] && PairingSession.normalizeCode(s.toString()) != null) {
                    done[0] = true;
                    answer.give(s.toString());
                    d.dismiss();
                }
            }
        });
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dialog = d;
        d.show();
        input.requestFocus();
    }

    @Override
    public void onVolume(int level, int max, boolean muted) {
        realVolume = level;
        realVolumeMax = max;
        realMuted = muted;
        renderScreen();
    }

    @Override
    public void onPower(boolean on) {
        realPower = on;
        renderScreen();
    }

    @Override
    public void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, "Parear com outra TV pelo Wi-Fi");
        if (bt != null && bt.savedTv() != null) menu.getMenu().add(0, 4, 3, "Esquecer a TV do Bluetooth");
        if (controller.hasPairedTv()) menu.getMenu().add(0, 2, 1, "Esquecer a TV pareada");
        menu.getMenu().add(0, 3, 2, "Como funciona");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: controller.pairButton(true); return true;
                case 2: controller.forget(); return true;
                case 3: showHelp(); return true;
                case 4:
                    bt.forget();
                    onBluetoothState(BluetoothRemote.State.READY, "TV do Bluetooth esquecida.");
                    return true;
                default: return false;
            }
        });
        menu.show();
    }

    private void showHelp() {
        dialog = new AlertDialog.Builder(this, R.style.Dialog)
                .setTitle("Como funciona")
                .setMessage("POR BLUETOOTH (não precisa do controle original nem de Wi-Fi)\n"
                        + "1. Ligue a TV e toque em “Parear por Bluetooth”. Aceite as permissões e deixe o celular visível.\n"
                        + "2. Escolha a sua TV na lista. Se a TV pedir confirmação, aceite.\n"
                        + "3. Se a TV não aparecer na lista: ela só fica visível na tela de procurar controles "
                        + "(por exemplo ao ligar sem nenhum controle pareado, ou em Configurações › Controles e acessórios › "
                        + "Adicionar acessório). Com o app aberto nessa hora, a TV acha o celular como um controle.\n\n"
                        + "PELO WI-FI\n"
                        + "1. Deixe o celular no mesmo Wi-Fi da TV e toque em “Parear pelo Wi-Fi”.\n"
                        + "2. A TV mostra um código de 6 caracteres: digite no celular. Os botões de apps (Netflix...) "
                        + "só abrem o app direto por aqui.\n\n"
                        + "Das próximas vezes o app reconecta sozinho. Sem TV, os botões comandam a TV simulada no alto da tela.")
                .setPositiveButton("Entendi", null)
                .show();
    }

    // --- Bluetooth ------------------------------------------------------------------------------

    private boolean btConnected() {
        return bt != null && bt.isConnected();
    }

    private String[] btPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return new String[] {Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE};
        }
        return new String[] {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
    }

    private boolean hasBtPermissions() {
        for (String p : btPermissions()) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    /** O botão “Parear por Bluetooth”: permissões -> Bluetooth ligado -> celular visível -> lista de TVs. */
    @SuppressLint("MissingPermission")
    private void startBluetoothPairing() {
        if (Build.VERSION.SDK_INT < 28 || bt == null) {
            dialog = new AlertDialog.Builder(this, R.style.Dialog)
                    .setTitle("Bluetooth indisponível")
                    .setMessage("O controle por Bluetooth precisa do Android 9 ou mais novo. Neste celular, use “Parear pelo Wi-Fi”.")
                    .setPositiveButton("Entendi", null)
                    .show();
            return;
        }
        if (!bt.available()) {
            toast("Este celular não tem Bluetooth.");
            return;
        }
        if (!hasBtPermissions()) {
            requestPermissions(btPermissions(), REQ_BT_PERMISSIONS);
            return;
        }
        if (!bt.enabled()) {
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_BT_ENABLE);
            } catch (RuntimeException e) {
                toast("Ligue o Bluetooth do celular e toque de novo.");
            }
            return;
        }
        // visível por 5 minutos: assim a TV, na tela de procurar controles, também acha o celular
        try {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300), REQ_BT_VISIBLE);
        } catch (RuntimeException e) {
            searchBluetooth();
        }
    }

    private void searchBluetooth() {
        btWantsSearch = true;
        bt.start(true);
        showBtPicker();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_BT_PERMISSIONS) return;
        if (hasBtPermissions()) startBluetoothPairing();
        else toast("Sem a permissão de Bluetooth o celular não consegue ser o controle. Dá para liberar em Ajustes › Apps › Controle Aiwa.");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_BT_ENABLE) {
            if (bt != null && bt.enabled()) startBluetoothPairing();
            else toast("O Bluetooth continua desligado.");
        } else if (requestCode == REQ_BT_VISIBLE) {
            // mesmo recusando ficar visível, dá para procurar a TV daqui
            searchBluetooth();
        }
    }

    @SuppressLint("MissingPermission")
    private void showBtPicker() {
        if (btPicker != null && btPicker.isShowing()) return;
        btAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        LinearLayout box = vertical();
        TextView hint = text("Procurando… A TV aparece aqui quando está visível. Se não aparecer, abra na TV a tela de "
                + "procurar controles (ou ligue a TV sem controle pareado) com este app aberto: ela acha o celular sozinha.", 13, color(R.color.muted_text));
        hint.setPadding(dp(24), dp(4), dp(24), dp(8));
        box.addView(hint);
        android.widget.ListView list = new android.widget.ListView(this);
        list.setAdapter(btAdapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < btDevices.size()) bt.connectTo(btDevices.get(position));
        });
        box.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280)));
        btPicker = new AlertDialog.Builder(this, R.style.Dialog)
                .setTitle("Escolha a sua TV")
                .setView(box)
                .setNegativeButton("Fechar", null)
                .setOnDismissListener(d -> {
                    btWantsSearch = false;
                    if (bt != null && !bt.isConnected()) bt.stopSearching();
                })
                .create();
        btPicker.show();
        onDevicesFound(new ArrayList<>(btDevices));
    }

    @Override
    public void onBluetoothState(BluetoothRemote.State state, String text) {
        statusText.setText(text);
        boolean working = state == BluetoothRemote.State.REGISTERING || state == BluetoothRemote.State.PAIRING;
        busy.setVisibility(working ? View.VISIBLE : View.GONE);
        int dot = state == BluetoothRemote.State.CONNECTED ? color(R.color.ok_green) : working ? color(R.color.accent) : color(R.color.muted_text);
        statusDot.setBackground(round(dot, dp(5)));
        if (state == BluetoothRemote.State.CONNECTED) {
            lastKey = "";
            btButton.setVisibility(View.GONE);
            if (btPicker != null) btPicker.dismiss();
            toast(text);
        } else {
            btButton.setVisibility(View.VISIBLE);
            btButton.setText(working ? "Aguarde…" : "Parear por Bluetooth");
        }
        btButton.setEnabled(!working);
        renderScreen();
    }

    @SuppressLint("MissingPermission")
    @Override
    public void onDevicesFound(List<BluetoothDevice> devices) {
        btDevices.clear();
        btDevices.addAll(devices);
        if (btAdapter == null) return;
        btAdapter.clear();
        for (BluetoothDevice d : devices) {
            String name = BluetoothRemote.nameOf(d);
            boolean bonded = d.getBondState() == BluetoothDevice.BOND_BONDED;
            btAdapter.add(name + (BluetoothRemote.looksLikeTv(d) ? "  📺" : "") + (bonded ? "  (já pareado)" : ""));
        }
        btAdapter.notifyDataSetChanged();
    }

    // --- utilidades de tela ---------------------------------------------------------------------

    private View padded(View v) {
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(20), dp(8), dp(20), 0);
        f.addView(v);
        return f;
    }

    private Drawable keyBackground(int bg, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bg);
        shape.setCornerRadius(radius);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(70, 255, 255, 255)), shape, mask);
    }

    private GradientDrawable round(int c, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(c);
        g.setCornerRadius(radius);
        return g;
    }

    private TextView text(String s, int sp, int c) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(c);
        return t;
    }

    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout horizontal() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = horizontal();
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private static LinearLayout.LayoutParams fullWidth() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams marginTop(int width, int dpTop) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(dpTop);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        return lp;
    }

    private int color(int res) {
        return getColor(res);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
