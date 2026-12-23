/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of MQTT-Driver.
 * <p>
 * MQTT-Driver is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * MQTT-Driver is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * MQTT-Driver. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * MQTT-Driver is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.mqtt;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PEM certificates and PKCS#8 keys for TLS: trust manager of a CA file, key manager of a client certificate and key.
 * Error messages never contain the key.
 */
public final class Pem {

    private Pem() {
    }

    private static final Pattern PRIVATE_KEY = Pattern.compile("-----BEGIN PRIVATE KEY-----([A-Za-z0-9+/=\\s]+)-----END PRIVATE KEY-----");

    /** the X.509 certificates of a PEM (or DER) file */
    public static List<X509Certificate> certificates(byte[] pem, String what) throws GeneralSecurityException {
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        Collection<? extends Certificate> certs;
        try {
            certs = factory.generateCertificates(new ByteArrayInputStream(pem));
        } catch (Exception e) {
            throw new GeneralSecurityException(what + ": no PEM certificate could be read");
        }
        List<X509Certificate> list = new ArrayList<>();
        for (Certificate c : certs) {
            if (c instanceof X509Certificate) list.add((X509Certificate) c);
        }
        if (list.isEmpty()) throw new GeneralSecurityException(what + ": the file has no certificate");
        return list;
    }

    /** the private key of a PKCS#8 PEM file ({@code BEGIN PRIVATE KEY}; RSA, EC, Ed25519 or Ed448) */
    public static PrivateKey privateKey(byte[] pem) throws GeneralSecurityException {
        String text = new String(pem, StandardCharsets.US_ASCII);
        if (text.contains("BEGIN ENCRYPTED PRIVATE KEY")) {
            throw new GeneralSecurityException("Client key: encrypted keys are not supported (openssl pkcs8 -topk8 -nocrypt)");
        }
        if (text.contains("BEGIN RSA PRIVATE KEY") || text.contains("BEGIN EC PRIVATE KEY")) {
            throw new GeneralSecurityException("Client key: PKCS#8 is needed (BEGIN PRIVATE KEY), convert with openssl pkcs8 -topk8 -nocrypt");
        }
        Matcher m = PRIVATE_KEY.matcher(text);
        if (!m.find()) throw new GeneralSecurityException("Client key: no PEM private key (BEGIN PRIVATE KEY) found");
        byte[] der;
        try {
            der = Base64.getMimeDecoder().decode(m.group(1).replaceAll("\\s", ""));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Client key: the PEM block is not valid base64");
        }
        PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(der);
        for (String algorithm : new String[]{"RSA", "EC", "Ed25519", "Ed448", "EdDSA"}) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(spec);
            } catch (Exception e) {
                /* next algorithm */
            }
        }
        throw new GeneralSecurityException("Client key: unsupported key type (RSA, EC or Ed25519 expected)");
    }

    /** a trust manager factory that trusts the certificates of the PEM file */
    public static TrustManagerFactory trustManagerFactory(byte[] caPem) throws Exception {
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        int i = 0;
        for (X509Certificate cert : certificates(caPem, "CA certificate")) {
            store.setCertificateEntry("ca-" + (i++), cert);
        }
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        return factory;
    }

    /** a key manager factory with the client certificate (chain) and its key */
    public static KeyManagerFactory keyManagerFactory(byte[] certificatePem, byte[] keyPem) throws Exception {
        List<X509Certificate> chain = certificates(certificatePem, "Client certificate");
        PrivateKey key = privateKey(keyPem);
        char[] password = new char[0];
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        store.setKeyEntry("client", key, password, chain.toArray(new Certificate[0]));
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(store, password);
        return factory;
    }
}
