package com.controleaiwa.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import com.controleaiwa.tv.TvConnector;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Procura TVs Android/Google TV na rede Wi-Fi do celular.
 *
 * 1. Pelo anúncio da própria TV (mDNS, serviço "_androidtvremote2._tcp"), que traz o nome dela.
 * 2. Se ninguém se anunciar (roteadores que bloqueiam multicast são comuns), testa os endereços da
 *    rede do celular procurando a porta do controle remoto (6466).
 *
 * Os métodos bloqueiam: chame fora da thread principal.
 */
final class TvFinder {
    static final String SERVICE = "_androidtvremote2._tcp";

    /** Uma TV encontrada. */
    static final class Found {
        final String name;
        final String host;

        Found(String name, String host) {
            this.name = name;
            this.host = host;
        }

        /** As Aiwa vêm primeiro na lista. */
        boolean looksAiwa() {
            return name.toLowerCase(Locale.ROOT).contains("aiwa");
        }
    }

    private final Context context;

    TvFinder(Context context) {
        this.context = context.getApplicationContext();
    }

    /** Anúncios e, se preciso, varredura. A lista vem com as Aiwa primeiro. */
    List<Found> find(long mdnsMs, ProgressListener progress) {
        progress.onProgress("Procurando a TV na rede Wi-Fi…");
        List<Found> found = discover(mdnsMs);
        if (found.isEmpty()) {
            progress.onProgress("Procurando a TV endereço por endereço…");
            found = scanSubnet();
        }
        List<Found> sorted = new ArrayList<>(found);
        Collections.sort(sorted, (a, b) -> Boolean.compare(b.looksAiwa(), a.looksAiwa()));
        return sorted;
    }

    interface ProgressListener {
        void onProgress(String text);
    }

    /** Escuta os anúncios por `ms` milissegundos e resolve o endereço de cada TV, uma por vez. */
    @SuppressWarnings("deprecation") // resolveService/getHost: os substitutos só existem no Android 14
    List<Found> discover(long ms) {
        NsdManager nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return Collections.emptyList();
        final Map<String, Found> results = new LinkedHashMap<>();
        final ArrayDeque<NsdServiceInfo> pending = new ArrayDeque<>();
        final boolean[] resolving = {false};
        final Object lock = new Object();

        final Runnable[] resolveNext = new Runnable[1];
        resolveNext[0] = () -> {
            NsdServiceInfo next;
            synchronized (lock) {
                if (resolving[0] || pending.isEmpty()) return;
                resolving[0] = true;
                next = pending.poll();
            }
            try {
                nsd.resolveService(next, new NsdManager.ResolveListener() {
                    @Override
                    public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                        synchronized (lock) {
                            resolving[0] = false;
                        }
                        resolveNext[0].run();
                    }

                    @Override
                    public void onServiceResolved(NsdServiceInfo info) {
                        InetAddress host = info.getHost();
                        synchronized (lock) {
                            if (host != null) results.put(host.getHostAddress(), new Found(info.getServiceName(), host.getHostAddress()));
                            resolving[0] = false;
                            lock.notifyAll();
                        }
                        resolveNext[0].run();
                    }
                });
            } catch (RuntimeException e) {
                synchronized (lock) {
                    resolving[0] = false;
                }
            }
        };

        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                synchronized (lock) {
                    lock.notifyAll();
                }
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {}

            @Override
            public void onDiscoveryStarted(String serviceType) {}

            @Override
            public void onDiscoveryStopped(String serviceType) {}

            @Override
            public void onServiceFound(NsdServiceInfo info) {
                synchronized (lock) {
                    pending.add(info);
                }
                resolveNext[0].run();
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {}
        };

        try {
            nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (RuntimeException e) {
            return Collections.emptyList();
        }
        long deadline = System.currentTimeMillis() + ms;
        synchronized (lock) {
            // espera o tempo todo (pode haver mais de uma TV), mas sai antes se já achou e nada mais está pendente
            while (true) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                if (!results.isEmpty() && pending.isEmpty() && !resolving[0] && left < ms - 2500) break;
                try {
                    lock.wait(Math.min(left, 250));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        try {
            nsd.stopServiceDiscovery(listener);
        } catch (RuntimeException ignored) {
            // já parado
        }
        synchronized (lock) {
            return new ArrayList<>(results.values());
        }
    }

    /** Testa a porta do controle em todos os endereços da rede do celular (até 1024). */
    List<Found> scanSubnet() {
        Inet4Address own = null;
        int prefix = 24;
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null) {
            Network net = cm.getActiveNetwork();
            LinkProperties lp = net == null ? null : cm.getLinkProperties(net);
            if (lp != null) {
                for (LinkAddress la : lp.getLinkAddresses()) {
                    if (la.getAddress() instanceof Inet4Address && !la.getAddress().isLoopbackAddress()) {
                        own = (Inet4Address) la.getAddress();
                        prefix = la.getPrefixLength();
                        break;
                    }
                }
            }
        }
        if (own == null) return Collections.emptyList();
        List<String> hosts = hostsOf(own.getAddress(), prefix);
        ExecutorService pool = Executors.newFixedThreadPool(48);
        List<Future<Found>> jobs = new ArrayList<>();
        for (String host : hosts) {
            jobs.add(pool.submit(() -> portOpen(host, TvConnector.REMOTE_PORT, 400) ? new Found("TV em " + host, host) : null));
        }
        List<Found> out = new ArrayList<>();
        for (Future<Found> job : jobs) {
            try {
                Found f = job.get(30, TimeUnit.SECONDS);
                if (f != null) out.add(f);
            } catch (Exception ignored) {
                // endereço que não respondeu
            }
        }
        pool.shutdownNow();
        return out;
    }

    /** Endereços da rede (sem o da rede e o de broadcast, e sem o próprio). Redes maiores que /22 viram a /24 do celular. */
    static List<String> hostsOf(byte[] own, int prefix) {
        if (prefix < 22 || prefix > 30) prefix = 24;
        int ip = ((own[0] & 0xff) << 24) | ((own[1] & 0xff) << 16) | ((own[2] & 0xff) << 8) | (own[3] & 0xff);
        int mask = prefix == 0 ? 0 : -1 << (32 - prefix);
        int network = ip & mask;
        int count = 1 << (32 - prefix);
        List<String> out = new ArrayList<>();
        for (int i = 1; i < count - 1; i++) {
            int h = network + i;
            if (h == ip) continue;
            out.add(String.format(Locale.ROOT, "%d.%d.%d.%d", (h >>> 24) & 0xff, (h >>> 16) & 0xff, (h >>> 8) & 0xff, h & 0xff));
        }
        return out;
    }

    static boolean portOpen(String host, int port, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
