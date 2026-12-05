package com.controleaiwa.app;

import android.content.Context;
import android.content.SharedPreferences;

/** A TV pareada: endereço, nome e impressão digital do certificado dela. */
final class TvStore {
    private static final String PREFS = "tv";
    private final SharedPreferences prefs;

    TvStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    boolean hasTv() {
        return host() != null && fingerprint() != null;
    }

    String host() {
        return prefs.getString("host", null);
    }

    String name() {
        return prefs.getString("name", "TV Aiwa");
    }

    String fingerprint() {
        return prefs.getString("fingerprint", null);
    }

    void save(String host, String name, String fingerprint) {
        prefs.edit().putString("host", host).putString("name", name).putString("fingerprint", fingerprint).apply();
    }

    /** A TV mudou de endereço (o roteador deu outro IP): mantém o resto. */
    void updateHost(String host) {
        prefs.edit().putString("host", host).apply();
    }

    void forget() {
        prefs.edit().clear().apply();
    }
}
