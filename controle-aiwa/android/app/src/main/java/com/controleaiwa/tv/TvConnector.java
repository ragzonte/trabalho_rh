package com.controleaiwa.tv;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.Locale;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Conexões TLS com a TV: a de pareamento (6467) e a do controle (6466).
 *
 * A TV se apresenta com um certificado feito por ela mesma (não há autoridade que o assine), então
 * no pareamento o app aceita o certificado que vier e guarda a impressão digital dele; nas conexões
 * seguintes só aceita a TV com aquela impressão digital (se a TV for resetada, o app pede para parear
 * de novo). O celular, por sua vez, se identifica com o próprio certificado ({@link Identity}): é ele
 * que a TV passa a reconhecer depois do código.
 */
public final class TvConnector {
    public static final int PAIRING_PORT = 6467;
    public static final int REMOTE_PORT = 6466;

    /** O certificado do celular (no Android, guardado no AndroidKeyStore). */
    public interface Identity {
        KeyManager[] keyManagers() throws GeneralSecurityException, IOException;

        RSAPublicKey publicKey() throws GeneralSecurityException, IOException;
    }

    /** Por que não deu para falar com a TV; a tela escolhe o texto e a ação por aqui. */
    public static final class TvException extends IOException {
        public enum Kind {
            /** Ninguém respondeu no endereço: TV desligada da tomada, outra rede, endereço errado. */
            UNREACHABLE,
            /** A TV respondeu mas não aceita este celular: precisa parear (de novo). */
            NOT_PAIRED,
            /** O certificado da TV mudou desde o pareamento (TV resetada ou outro aparelho no endereço). */
            TV_CHANGED,
            /** Qualquer outra falha. */
            OTHER
        }

        public final Kind kind;

        public TvException(Kind kind, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
        }
    }

    private final Identity identity;
    private final String clientName;
    private final int connectTimeoutMs;
    private final int replyTimeoutMs;

    public TvConnector(Identity identity, String clientName) {
        this(identity, clientName, 5000, 10000);
    }

    public TvConnector(Identity identity, String clientName, int connectTimeoutMs, int replyTimeoutMs) {
        this.identity = identity;
        this.clientName = clientName;
        this.connectTimeoutMs = connectTimeoutMs;
        this.replyTimeoutMs = replyTimeoutMs;
    }

    /** Um pareamento em andamento: a TV já mostra o código; {@link #finish} manda o código digitado. */
    public final class Pairing implements Closeable {
        private final SSLSocket socket;
        private final PairingSession session;
        private final String fingerprint;
        private final String tvName;

        Pairing(SSLSocket socket, PairingSession session, String fingerprint, String tvName) {
            this.socket = socket;
            this.session = session;
            this.fingerprint = fingerprint;
            this.tvName = tvName;
        }

        /** Nome que a TV põe no próprio certificado (às vezes vazio). */
        public String tvName() {
            return tvName;
        }

        /** Envia o código; devolve a impressão digital da TV, para guardar. */
        public String finish(String code) throws IOException {
            session.finish(code);
            close();
            return fingerprint;
        }

        @Override
        public void close() {
            closeQuietly(socket);
        }
    }

    /** O controle conectado. */
    public static final class Remote implements Closeable {
        private final SSLSocket socket;
        final RemoteSession session;

        Remote(SSLSocket socket, RemoteSession session) {
            this.socket = socket;
            this.session = session;
        }

        public void sendKey(int keyCode, int direction) throws IOException {
            session.sendKey(keyCode, direction);
        }

        public void launchApp(String link) throws IOException {
            session.launchApp(link);
        }

        public boolean isReady() {
            return session.isReady();
        }

        @Override
        public void close() {
            closeQuietly(socket);
        }
    }

    /** Conecta na porta de pareamento e pede o código. Quando volta, o código está na tela da TV. */
    public Pairing startPairing(String host, int port) throws IOException {
        CapturingTrust trust = new CapturingTrust(null);
        SSLSocket socket = open(host, port, trust);
        try {
            X509Certificate server = trust.seen;
            if (server == null || !(server.getPublicKey() instanceof RSAPublicKey)) {
                throw new TvException(TvException.Kind.OTHER, "A TV usa um tipo de chave que o app não conhece.", null);
            }
            PairingSession session = new PairingSession(socket.getInputStream(), socket.getOutputStream(), identity.publicKey(), (RSAPublicKey) server.getPublicKey(), clientName);
            session.start();
            socket.setSoTimeout(replyTimeoutMs);
            return new Pairing(socket, session, fingerprint(server), nameFromCertificate(server));
        } catch (GeneralSecurityException e) {
            closeQuietly(socket);
            throw new TvException(TvException.Kind.OTHER, "Não deu para preparar a identidade do celular.", e);
        } catch (IOException e) {
            closeQuietly(socket);
            throw e;
        }
    }

    /**
     * Conecta o controle e espera a TV aceitar (até o tempo de resposta). Depois disso a leitura
     * segue numa thread própria; quando a conexão cair, {@code onClosed} recebe o motivo.
     */
    public Remote openRemote(String host, int port, String pinnedFingerprint, RemoteSession.Listener listener, Callback<IOException> onClosed) throws IOException {
        CapturingTrust trust = new CapturingTrust(pinnedFingerprint);
        SSLSocket socket = open(host, port, trust);
        final Object lock = new Object();
        final boolean[] ready = {false};
        final IOException[] failure = {null};
        RemoteSession session;
        try {
            session = new RemoteSession(socket.getInputStream(), socket.getOutputStream(), clientName, new RemoteSession.Listener() {
                @Override
                public void onReady(String vendor, String model) {
                    synchronized (lock) {
                        ready[0] = true;
                        lock.notifyAll();
                    }
                    listener.onReady(vendor, model);
                }

                @Override
                public void onPower(boolean on) {
                    listener.onPower(on);
                }

                @Override
                public void onVolume(int level, int max, boolean muted) {
                    listener.onVolume(level, max, muted);
                }
            });
        } catch (IOException e) {
            closeQuietly(socket);
            throw e;
        }
        final RemoteSession s = session;
        Thread reader = new Thread(() -> {
            IOException why;
            try {
                socket.setSoTimeout(0);
                s.run();
                why = new EOFException();
            } catch (IOException e) {
                why = e;
            }
            boolean wasReady;
            synchronized (lock) {
                wasReady = ready[0];
                failure[0] = why;
                lock.notifyAll();
            }
            closeQuietly(socket);
            if (wasReady && onClosed != null) onClosed.call(why);
        }, "controle-tv");
        reader.setDaemon(true);
        reader.start();

        long deadline = System.currentTimeMillis() + replyTimeoutMs;
        synchronized (lock) {
            while (!ready[0] && failure[0] == null) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                try {
                    lock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (ready[0]) return new Remote(socket, session);
        }
        closeQuietly(socket);
        IOException why = failure[0];
        // A TV fecha a conexão logo depois do TLS quando não conhece o certificado do celular.
        if (why == null || why instanceof EOFException || why instanceof SSLException) {
            throw new TvException(TvException.Kind.NOT_PAIRED, "A TV não reconheceu este celular.", why);
        }
        throw new TvException(TvException.Kind.OTHER, "A TV não respondeu ao controle.", why);
    }

    /** Recebe um valor de outra thread. */
    public interface Callback<T> {
        void call(T value);
    }

    private SSLSocket open(String host, int port, CapturingTrust trust) throws IOException {
        Socket plain = new Socket();
        try {
            plain.connect(new InetSocketAddress(host, port), connectTimeoutMs);
        } catch (ConnectException | NoRouteToHostException | SocketTimeoutException e) {
            closeQuietly(plain);
            throw new TvException(TvException.Kind.UNREACHABLE, "A TV não respondeu em " + host + ".", e);
        } catch (IOException e) {
            closeQuietly(plain);
            throw new TvException(TvException.Kind.UNREACHABLE, "Não deu para chegar à TV em " + host + ".", e);
        }
        SSLSocket socket;
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(identity.keyManagers(), new TrustManager[] {trust}, null);
            plain.setSoTimeout(replyTimeoutMs);
            plain.setTcpNoDelay(true);
            socket = (SSLSocket) ctx.getSocketFactory().createSocket(plain, host, port, true);
        } catch (GeneralSecurityException e) {
            closeQuietly(plain);
            throw new TvException(TvException.Kind.OTHER, "Não deu para preparar a conexão segura.", e);
        }
        try {
            socket.startHandshake();
        } catch (IOException e) {
            closeQuietly(socket);
            if (trust.pinMismatch) throw new TvException(TvException.Kind.TV_CHANGED, "A TV neste endereço não é a que foi pareada.", e);
            // sem o certificado certo do celular algumas TVs recusam já no TLS
            throw new TvException(port == PAIRING_PORT ? TvException.Kind.OTHER : TvException.Kind.NOT_PAIRED, "A TV recusou a conexão segura.", e);
        }
        if (trust.seen == null) {
            closeQuietly(socket);
            throw new TvException(TvException.Kind.OTHER, "A TV não apresentou certificado.", null);
        }
        return socket;
    }

    /** Impressão digital (SHA-256 do certificado), em hexadecimal. */
    public static String fingerprint(X509Certificate cert) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * O nome do aparelho no certificado da TV, quando dá para tirar. Ex.:
     * "CN=atvremote/darcy/darcy/SHIELD Android TV/XX:XX..." -> "SHIELD Android TV".
     */
    static String nameFromCertificate(X509Certificate cert) {
        String dn = cert.getSubjectX500Principal().getName();
        for (String part : dn.split(",")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq < 0) continue;
            String[] pieces = p.substring(eq + 1).split("/");
            if (pieces.length >= 4 && "atvremote".equals(pieces[0])) return pieces[3];
            if (pieces.length >= 3 && p.startsWith("2.5.4.46=")) return pieces[2];
        }
        return "";
    }

    private static void closeQuietly(Closeable c) {
        try {
            if (c != null) c.close();
        } catch (IOException ignored) {
            // já fechado
        }
    }

    /** Aceita o certificado da TV (no pareamento) ou só o da impressão digital guardada; guarda o que viu. */
    static final class CapturingTrust implements X509TrustManager {
        private final String pinned;
        volatile X509Certificate seen;
        volatile boolean pinMismatch;

        CapturingTrust(String pinned) {
            this.pinned = pinned;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("o app não é servidor");
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            if (chain == null || chain.length == 0) throw new CertificateException("sem certificado");
            X509Certificate cert = chain[0];
            if (pinned != null && !pinned.isEmpty() && !pinned.equalsIgnoreCase(fingerprint(cert))) {
                pinMismatch = true;
                throw new CertificateException("certificado da TV diferente do pareado");
            }
            seen = cert;
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
