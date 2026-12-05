package com.controleaiwa.app;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import android.annotation.TargetApi;

import com.controleaiwa.tv.HidKeys;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * O celular como controle remoto Bluetooth da TV (perfil HID: a TV vê um teclado com teclas de
 * mídia, como um controle Bluetooth comum). Não precisa de Wi-Fi nem do controle original.
 *
 * Pareamento: o app se registra como teclado, fica visível e procura a TV; a pessoa escolhe a TV
 * na lista e o app pede o pareamento e conecta. Também aceita quando é a TV que procura o
 * controle (Configurações › Controles e acessórios › Adicionar acessório).
 *
 * Só existe no Android 9 ou mais novo (é quando o Android passou a deixar o celular ser um
 * aparelho HID). As permissões já devem ter sido dadas por quem chama.
 */
@TargetApi(28)
@SuppressLint("MissingPermission") // a tela confere as permissões antes de usar esta classe
final class BluetoothRemote {
    enum State { OFF, REGISTERING, READY, PAIRING, CONNECTED }

    /** Novidades para a tela, sempre na thread principal. */
    interface Listener {
        void onBluetoothState(State state, String text);

        /** A lista de aparelhos achados mudou (TVs primeiro). */
        void onDevicesFound(List<BluetoothDevice> devices);
    }

    private static final String PREFS = "bluetooth";
    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Executor onMain = main::post;
    private final BluetoothAdapter adapter;
    private final SharedPreferences prefs;
    private final Map<String, BluetoothDevice> found = new LinkedHashMap<>();
    private BluetoothHidDevice hid;
    private BluetoothDevice host;
    private BluetoothDevice wanted;
    private boolean registered;
    private boolean receiverOn;
    private State state = State.OFF;

    BluetoothRemote(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        this.adapter = bm == null ? null : bm.getAdapter();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    boolean available() {
        return adapter != null;
    }

    boolean enabled() {
        return adapter != null && adapter.isEnabled();
    }

    boolean isConnected() {
        return state == State.CONNECTED && host != null && hid != null;
    }

    State state() {
        return state;
    }

    /** A TV pareada da última vez (para reconectar sozinho), ou null. */
    String savedTv() {
        return prefs.getString("address", null);
    }

    String savedName() {
        return prefs.getString("name", "TV");
    }

    /** Registra o app como controle Bluetooth. `search`: também procura aparelhos para parear. */
    void start(boolean search) {
        if (adapter == null || !adapter.isEnabled()) {
            set(State.OFF, "Bluetooth desligado.");
            return;
        }
        if (hid != null && registered) {
            afterRegistered(search);
            return;
        }
        set(State.REGISTERING, "Preparando o celular para ser o controle…");
        final boolean doSearch = search;
        boolean ok = adapter.getProfileProxy(context, new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                hid = (BluetoothHidDevice) proxy;
                register(doSearch);
            }

            @Override
            public void onServiceDisconnected(int profile) {
                hid = null;
                registered = false;
                host = null;
                set(State.OFF, "O Bluetooth do celular parou.");
            }
        }, BluetoothProfile.HID_DEVICE);
        if (!ok) set(State.OFF, "Este celular não deixa o app ser um controle Bluetooth.");
    }

    private void register(boolean search) {
        BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                "Controle Aiwa", "Controle remoto", "Controle Aiwa", BluetoothHidDevice.SUBCLASS1_COMBO, HidKeys.DESCRIPTOR);
        boolean ok = hid.registerApp(sdp, null, null, onMain, new BluetoothHidDevice.Callback() {
            @Override
            public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean isRegistered) {
                registered = isRegistered;
                if (!isRegistered) {
                    host = null;
                    set(State.OFF, "O controle Bluetooth foi desligado.");
                    return;
                }
                afterRegistered(search);
                if (pluggedDevice != null && host == null) hid.connect(pluggedDevice);
            }

            @Override
            public void onConnectionStateChanged(BluetoothDevice device, int newState) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    host = device;
                    stopSearch();
                    String name = nameOf(device);
                    prefs.edit().putString("address", device.getAddress()).putString("name", name).apply();
                    set(State.CONNECTED, "Conectado por Bluetooth a " + name);
                } else if (newState == BluetoothProfile.STATE_CONNECTING) {
                    set(State.PAIRING, "Conectando a " + nameOf(device) + "…");
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED && device.equals(host)) {
                    host = null;
                    set(State.READY, "A TV desconectou o Bluetooth. Toque em “Parear por Bluetooth” para reconectar.");
                }
            }
        });
        if (!ok) set(State.OFF, "Não deu para registrar o controle Bluetooth (outro app pode estar usando).");
    }

    private void afterRegistered(boolean search) {
        if (host != null) return;
        String saved = savedTv();
        if (!search && saved != null && BluetoothAdapter.checkBluetoothAddress(saved)) {
            BluetoothDevice tv = adapter.getRemoteDevice(saved);
            set(State.PAIRING, "Reconectando a " + savedName() + "…");
            if (!hid.connect(tv)) set(State.READY, "Toque em “Parear por Bluetooth”.");
            return;
        }
        set(State.READY, search ? "Procurando a TV por Bluetooth…" : "Toque em “Parear por Bluetooth”.");
        if (search) startSearch();
    }

    /** A pessoa escolheu a TV na lista: pareia (se preciso) e conecta. */
    void connectTo(BluetoothDevice device) {
        if (hid == null) return;
        wanted = device;
        adapter.cancelDiscovery();
        if (device.getBondState() == BluetoothDevice.BOND_BONDED) {
            set(State.PAIRING, "Conectando a " + nameOf(device) + "…");
            hid.connect(device);
        } else {
            set(State.PAIRING, "Pareando com " + nameOf(device) + "… Se a TV pedir confirmação, aceite.");
            if (!device.createBond()) set(State.READY, "A TV não aceitou o pareamento. Tente de novo.");
        }
    }

    /** Aperta e solta uma tecla. */
    boolean send(int key) {
        HidKeys.Usage u = HidKeys.of(key);
        if (u == null || !isConnected()) return false;
        boolean ok = hid.sendReport(host, u.report, u.press());
        hid.sendReport(host, u.report, u.release());
        return ok;
    }

    private void startSearch() {
        found.clear();
        // aparelhos já pareados com o celular entram na lista na hora
        for (BluetoothDevice d : adapter.getBondedDevices()) if (looksLikeTv(d)) found.put(d.getAddress(), d);
        publish();
        if (!receiverOn) {
            IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_FOUND);
            f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
            f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            context.registerReceiver(receiver, f);
            receiverOn = true;
        }
        adapter.startDiscovery();
    }

    private void stopSearch() {
        if (adapter != null) adapter.cancelDiscovery();
        if (receiverOn) {
            try {
                context.unregisterReceiver(receiver);
            } catch (IllegalArgumentException ignored) {
                // já desligado
            }
            receiverOn = false;
        }
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
            String action = intent.getAction();
            BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (BluetoothDevice.ACTION_FOUND.equals(action) && d != null) {
                if (!found.containsKey(d.getAddress())) {
                    found.put(d.getAddress(), d);
                    publish();
                }
            } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(action) && d != null && d.equals(wanted)) {
                int bond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);
                if (bond == BluetoothDevice.BOND_BONDED && hid != null) {
                    set(State.PAIRING, "Pareado. Conectando…");
                    hid.connect(d);
                } else if (bond == BluetoothDevice.BOND_NONE) {
                    set(State.READY, "O pareamento com " + nameOf(d) + " não foi concluído. Tente de novo.");
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action) && state == State.READY && host == null) {
                adapter.startDiscovery(); // continua procurando enquanto a lista estiver aberta
            }
        }
    };

    private void publish() {
        List<BluetoothDevice> list = new ArrayList<>(found.values());
        list.sort((a, b) -> Integer.compare(rank(a), rank(b)));
        listener.onDevicesFound(list);
    }

    /** TVs (e Aiwa) primeiro, depois aparelhos com nome, depois os sem nome. */
    int rank(BluetoothDevice d) {
        String n = d.getName() == null ? "" : d.getName().toLowerCase(Locale.ROOT);
        if (n.contains("aiwa")) return 0;
        if (looksLikeTv(d)) return 1;
        return n.isEmpty() ? 3 : 2;
    }

    static boolean looksLikeTv(BluetoothDevice d) {
        String n = d.getName() == null ? "" : d.getName().toLowerCase(Locale.ROOT);
        BluetoothClass c = d.getBluetoothClass();
        boolean av = c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO;
        return av || n.contains("tv") || n.contains("aiwa") || n.contains("android");
    }

    static String nameOf(BluetoothDevice d) {
        String n = d.getName();
        return n == null || n.trim().isEmpty() ? d.getAddress() : n;
    }

    void stopSearching() {
        stopSearch();
        if (state == State.READY) set(State.READY, "Toque em “Parear por Bluetooth”.");
    }

    void forget() {
        prefs.edit().clear().apply();
        if (hid != null && host != null) hid.disconnect(host);
        host = null;
    }

    void close() {
        stopSearch();
        if (hid != null) {
            if (registered) hid.unregisterApp();
            adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid);
        }
        hid = null;
        registered = false;
        host = null;
    }

    private void set(State s, String text) {
        state = s;
        main.post(() -> listener.onBluetoothState(s, text));
    }
}
