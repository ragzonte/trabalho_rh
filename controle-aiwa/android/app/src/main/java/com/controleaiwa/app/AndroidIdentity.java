package com.controleaiwa.app;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import com.controleaiwa.tv.TvConnector;

import java.io.IOException;
import java.math.BigInteger;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.Calendar;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.security.auth.x500.X500Principal;

/**
 * O certificado com que o celular se apresenta à TV. A chave é criada uma vez no AndroidKeyStore
 * (não sai do aparelho) e o Android faz o certificado auto-assinado junto. A TV guarda este
 * certificado no pareamento; trocar a chave obriga a parear de novo.
 */
final class AndroidIdentity implements TvConnector.Identity {
    static final String ALIAS = "controle_aiwa_cliente";
    private static final String STORE = "AndroidKeyStore";

    private KeyStore keyStore;

    private synchronized KeyStore store() throws GeneralSecurityException, IOException {
        if (keyStore == null) {
            KeyStore ks = KeyStore.getInstance(STORE);
            ks.load(null);
            if (!ks.containsAlias(ALIAS)) create();
            keyStore = ks;
        }
        return keyStore;
    }

    private static void create() throws GeneralSecurityException {
        Calendar start = Calendar.getInstance();
        start.add(Calendar.DAY_OF_YEAR, -1);
        Calendar end = Calendar.getInstance();
        end.add(Calendar.YEAR, 20);
        KeyPairGenerator gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, STORE);
        gen.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_DECRYPT)
                .setAlgorithmParameterSpec(new RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
                .setCertificateSubject(new X500Principal("CN=atvremote"))
                .setCertificateSerialNumber(BigInteger.valueOf(System.currentTimeMillis()))
                .setCertificateNotBefore(start.getTime())
                .setCertificateNotAfter(end.getTime())
                // o TLS assina com estes (1.2 usa PKCS#1, 1.3 usa PSS)
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_SHA256,
                        KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE, KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
                .setUserAuthenticationRequired(false)
                .build());
        gen.generateKeyPair();
    }

    @Override
    public KeyManager[] keyManagers() throws GeneralSecurityException, IOException {
        KeyStore ks = store();
        PrivateKey key = (PrivateKey) ks.getKey(ALIAS, null);
        Certificate cert = ks.getCertificate(ALIAS);
        X509Certificate[] chain = {(X509Certificate) cert};
        return new KeyManager[] {new X509ExtendedKeyManager() {
            @Override
            public String chooseClientAlias(String[] keyType, Principal[] issuers, Socket socket) {
                return ALIAS;
            }

            @Override
            public String chooseEngineClientAlias(String[] keyType, Principal[] issuers, SSLEngine engine) {
                return ALIAS;
            }

            @Override
            public X509Certificate[] getCertificateChain(String alias) {
                return chain;
            }

            @Override
            public PrivateKey getPrivateKey(String alias) {
                return key;
            }

            @Override
            public String[] getClientAliases(String keyType, Principal[] issuers) {
                return new String[] {ALIAS};
            }

            @Override
            public String[] getServerAliases(String keyType, Principal[] issuers) {
                return null;
            }

            @Override
            public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) {
                return null;
            }
        }};
    }

    @Override
    public RSAPublicKey publicKey() throws GeneralSecurityException, IOException {
        return (RSAPublicKey) store().getCertificate(ALIAS).getPublicKey();
    }
}
