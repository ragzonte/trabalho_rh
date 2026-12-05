package com.controleaiwa.app;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.controleaiwa.tv.PairingSession;
import com.controleaiwa.tv.RemoteSession;
import com.controleaiwa.tv.TvConnector;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Liga a tela à TV: procura, pareia, conecta, reconecta e envia as teclas. Todo o trabalho de rede
 * roda numa thread só (em ordem); a tela recebe as novidades na thread principal pelo {@link Ui}.
 */
final class TvController {
    enum State { NOT_PAIRED, SEARCHING, PAIRING, CONNECTING, CONNECTED, DISCONNECTED }

    /** O que a tela precisa fazer ou mostrar. Sempre chamado na thread principal. */
    interface Ui {
        void onState(State state, String text);

        /** Mais de uma TV na rede: a pessoa escolhe (ou cancela com null). */
        void chooseTv(List<TvFinder.Found> tvs, Answer<TvFinder.Found> answer);

        /** Nenhuma TV encontrada: a pessoa pode digitar o endereço (ou cancelar com null). */
        void askAddress(String why, Answer<String> answer);

        /** A TV está mostrando o código: a pessoa digita (ou cancela com null). `error` vem quando o anterior não serviu. */
        void askCode(String tvName, String error, Answer<String> answer);

        void onVolume(int level, int max, boolean muted);

        void onPower(boolean on);

        void toast(String text);
    }

    interface Answer<T> {
        void give(T value);
    }

    private final Context context;
    private final TvStore store;
    private final TvConnector connector;
    private final TvFinder finder;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicReference<TvConnector.Remote> remote = new AtomicReference<>();
    private Ui ui;
    private volatile State state = State.NOT_PAIRED;
    private volatile boolean closed;
    /** Responde "cancelar" à pergunta que estiver aberta (a tela fechou). */
    private volatile Runnable cancelPending;

    TvController(Context context) {
        this.context = context.getApplicationContext();
        this.store = new TvStore(context);
        String name = clientName();
        this.connector = new TvConnector(new AndroidIdentity(), name);
        this.finder = new TvFinder(context);
    }

    static String clientName() {
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        return model.isEmpty() ? "Controle Aiwa" : "Controle Aiwa (" + model + ")";
    }

    void attach(Ui ui) {
        this.ui = ui;
        post(state, store.hasTv() ? "Pareado com " + store.name() : "Toque em “Parear com a TV”");
    }

    State state() {
        return state;
    }

    boolean hasPairedTv() {
        return store.hasTv();
    }

    String tvName() {
        return store.name();
    }

    /** Ao abrir o app: se já há TV pareada, conecta sem perguntar nada. */
    void autoConnect() {
        if (!store.hasTv() || state == State.CONNECTED || state == State.CONNECTING) return;
        worker.execute(() -> connectSaved(false));
    }

    /** O botão “Parear com a TV”: faz tudo o que falta até o controle funcionar. */
    void pairButton(boolean forceNewTv) {
        if (state == State.SEARCHING || state == State.PAIRING || state == State.CONNECTING) return;
        worker.execute(() -> {
            if (!forceNewTv && store.hasTv() && connectSaved(true)) return;
            searchAndPair();
        });
    }

    /** Conecta na TV guardada. true se conectou. `interactive`: veio de um toque (mostra o andamento). */
    private boolean connectSaved(boolean interactive) {
        post(State.CONNECTING, "Conectando a " + store.name() + "…");
        try {
            connect(store.host(), store.fingerprint());
            return true;
        } catch (TvConnector.TvException e) {
            if (e.kind == TvConnector.TvException.Kind.UNREACHABLE) {
                // o roteador pode ter dado outro endereço à TV: procura a mesma TV (mesmo certificado)
                post(State.SEARCHING, "A TV não respondeu no endereço de antes. Procurando…");
                for (TvFinder.Found f : finder.find(4000, text -> post(State.SEARCHING, text))) {
                    if (f.host.equals(store.host())) continue;
                    try {
                        connect(f.host, store.fingerprint());
                        store.updateHost(f.host);
                        return true;
                    } catch (IOException ignored) {
                        // outra TV ou ainda não respondeu
                    }
                }
                post(State.DISCONNECTED, "Não achei " + store.name() + ". Ela está ligada e no mesmo Wi-Fi?");
                return false;
            }
            if (e.kind == TvConnector.TvException.Kind.NOT_PAIRED || e.kind == TvConnector.TvException.Kind.TV_CHANGED) {
                post(State.NOT_PAIRED, e.kind == TvConnector.TvException.Kind.TV_CHANGED
                        ? "A TV foi reiniciada ou trocada: é preciso parear de novo."
                        : "A TV esqueceu este celular: é preciso parear de novo.");
                return false;
            }
            post(State.DISCONNECTED, e.getMessage());
            return false;
        } catch (IOException e) {
            post(State.DISCONNECTED, "Não deu para conectar: " + e.getMessage());
            return false;
        }
    }

    private void searchAndPair() {
        post(State.SEARCHING, "Procurando a TV na rede Wi-Fi…");
        List<TvFinder.Found> tvs = finder.find(6000, text -> post(State.SEARCHING, text));
        TvFinder.Found chosen;
        if (tvs.size() == 1) {
            chosen = tvs.get(0);
        } else if (tvs.isEmpty()) {
            String host = ask((answer) -> ui.askAddress("Não encontrei a TV automaticamente. Confira se a TV está ligada e no mesmo Wi-Fi do celular, ou digite o endereço IP dela (na TV: Configurações › Rede e Internet › sua rede).", answer));
            if (host == null) {
                post(store.hasTv() ? State.DISCONNECTED : State.NOT_PAIRED, "Pareamento cancelado.");
                return;
            }
            chosen = new TvFinder.Found("TV em " + host, host.trim());
        } else {
            chosen = ask((answer) -> ui.chooseTv(tvs, answer));
            if (chosen == null) {
                post(store.hasTv() ? State.DISCONNECTED : State.NOT_PAIRED, "Pareamento cancelado.");
                return;
            }
        }
        pair(chosen);
    }

    private void pair(TvFinder.Found tv) {
        post(State.PAIRING, "Pedindo o pareamento a " + tv.name + "…");
        TvConnector.Pairing pairing;
        try {
            pairing = connector.startPairing(tv.host, TvConnector.PAIRING_PORT);
        } catch (IOException e) {
            post(store.hasTv() ? State.DISCONNECTED : State.NOT_PAIRED, pairingFailure(e));
            return;
        }
        String name = !pairing.tvName().isEmpty() && tv.name.startsWith("TV em ") ? pairing.tvName() : tv.name;
        post(State.PAIRING, "Digite o código que apareceu na TV");
        String error = null;
        try {
            while (true) {
                final String err = error;
                String code = ask((answer) -> ui.askCode(name, err, answer));
                if (code == null) {
                    post(store.hasTv() ? State.DISCONNECTED : State.NOT_PAIRED, "Pareamento cancelado.");
                    return;
                }
                if (PairingSession.normalizeCode(code) == null) {
                    error = "O código tem 6 caracteres, de 0 a 9 e de A a F.";
                    continue;
                }
                try {
                    post(State.PAIRING, "Confirmando o código…");
                    String fingerprint = pairing.finish(code);
                    store.save(tv.host, name, fingerprint);
                    break;
                } catch (PairingSession.PairingException e) {
                    // código que não confere: dá para tentar de novo na mesma conexão só se ele nem foi enviado
                    if (e.kind == PairingSession.PairingException.Kind.BAD_CODE && e.getMessage().startsWith("Esse código não confere")) {
                        error = e.getMessage();
                        continue;
                    }
                    post(store.hasTv() ? State.DISCONNECTED : State.NOT_PAIRED, e.getMessage());
                    return;
                } catch (IOException e) {
                    post(store.hasTv() ? State.DISCONNECTED : State.NOT_PAIRED, "A conexão com a TV caiu durante o pareamento. Tente de novo.");
                    return;
                }
            }
        } finally {
            pairing.close();
        }
        toast("Pareado com " + name + "!");
        connectSaved(true);
    }

    private static String pairingFailure(IOException e) {
        if (e instanceof TvConnector.TvException && ((TvConnector.TvException) e).kind == TvConnector.TvException.Kind.UNREACHABLE) {
            return "A TV não respondeu. Confira se ela está ligada e no mesmo Wi-Fi do celular.";
        }
        if (e instanceof PairingSession.PairingException) return e.getMessage();
        return "Não deu para parear: " + e.getMessage();
    }

    private void connect(String host, String fingerprint) throws IOException {
        TvConnector.Remote r = connector.openRemote(host, TvConnector.REMOTE_PORT, fingerprint, new RemoteSession.Listener() {
            @Override
            public void onReady(String vendor, String model) {}

            @Override
            public void onPower(boolean on) {
                main.post(() -> {
                    if (ui != null) ui.onPower(on);
                });
            }

            @Override
            public void onVolume(int level, int max, boolean muted) {
                main.post(() -> {
                    if (ui != null) ui.onVolume(level, max, muted);
                });
            }
        }, why -> onConnectionLost());
        TvConnector.Remote old = remote.getAndSet(r);
        if (old != null) old.close();
        post(State.CONNECTED, "Conectado a " + store.name());
    }

    private void onConnectionLost() {
        remote.set(null);
        if (closed) return;
        post(State.DISCONNECTED, "A conexão com a TV caiu. Reconectando…");
        worker.execute(() -> {
            if (remote.get() == null && !closed) connectSaved(false);
        });
    }

    /** Envia uma tecla (de qualquer thread). */
    void press(int key, int direction) {
        TvConnector.Remote r = remote.get();
        if (r == null) return;
        worker.execute(() -> {
            try {
                r.sendKey(key, direction);
            } catch (IOException e) {
                r.close();
            }
        });
    }

    void launchApp(String link) {
        TvConnector.Remote r = remote.get();
        if (r == null) return;
        worker.execute(() -> {
            try {
                r.launchApp(link);
            } catch (IOException e) {
                r.close();
            }
        });
    }

    boolean isConnected() {
        return remote.get() != null && state == State.CONNECTED;
    }

    void forget() {
        TvConnector.Remote r = remote.getAndSet(null);
        worker.execute(() -> {
            if (r != null) r.close();
            store.forget();
            post(State.NOT_PAIRED, "TV esquecida. Toque em “Parear com a TV” para parear de novo.");
        });
    }

    void close() {
        closed = true;
        Runnable cancel = cancelPending;
        if (cancel != null) cancel.run();
        TvConnector.Remote r = remote.getAndSet(null);
        if (r != null) worker.execute(r::close);
        worker.shutdown();
        ui = null;
    }

    /** Pergunta algo na tela e espera a resposta (estamos na thread de rede). */
    private <T> T ask(Answer<Answer<T>> question) {
        final Object lock = new Object();
        final Object[] box = new Object[1];
        final boolean[] answered = {false};
        final Answer<T> reply = value -> {
            synchronized (lock) {
                if (answered[0]) return;
                box[0] = value;
                answered[0] = true;
                lock.notifyAll();
            }
        };
        cancelPending = () -> reply.give(null);
        if (closed) reply.give(null);
        main.post(() -> {
            if (ui == null) reply.give(null);
            else question.give(reply);
        });
        synchronized (lock) {
            while (!answered[0]) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        cancelPending = null;
        @SuppressWarnings("unchecked")
        T value = (T) box[0];
        return value;
    }

    private void post(State s, String text) {
        state = s;
        main.post(() -> {
            if (ui != null) ui.onState(s, text);
        });
    }

    private void toast(String text) {
        main.post(() -> {
            if (ui != null) ui.toast(text);
        });
    }
}
