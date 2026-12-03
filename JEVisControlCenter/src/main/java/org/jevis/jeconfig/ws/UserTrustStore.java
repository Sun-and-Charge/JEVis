/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVisControlCenter.
 * <p>
 * JEVisControlCenter is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JEVisControlCenter is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEVisControlCenter. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEVisControlCenter is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jeconfig.ws;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Server certificates the user accepted in the Control Center.
 * <p>
 * They are stored in {@code <user home>/.jevis/truststore.jks}, never in the cacerts file of the Java installation
 * (that needs administrator rights under "C:\Program Files"). The file holds only the accepted certificates; the
 * Control Center trusts the certificates of the running Java installation <b>and</b> these. So a newer Java runtime
 * brings its current root certificates, also for users who accepted a certificate earlier.
 * <p>
 * Older versions stored a full copy of the Java cacerts plus the accepted certificates in the same file. Such a copy
 * would keep the root certificates of an old Java runtime; on the next start it is reduced to the accepted
 * certificates (aliases "&lt;host&gt;-yyyyMMdd" that are not part of the Java installation).
 */
public class UserTrustStore {

    private static final Logger logger = LogManager.getLogger(UserTrustStore.class);
    private static final String PASSWORD = "changeit";
    /** alias of a certificate accepted in the Control Center, see {@link LoadCerts} */
    private static final Pattern ACCEPTED_ALIAS = Pattern.compile(".+-\\d{8}");

    private UserTrustStore() {
    }

    public static File getFile() {
        return new File(System.getProperty("user.home") + File.separator + ".jevis", "truststore.jks");
    }

    /**
     * The cacerts (or jssecacerts) file of the running Java installation.
     */
    public static File getJavaTrustStore() {
        File dir = new File(System.getProperty("java.home") + File.separator + "lib" + File.separator + "security");
        File jssecacerts = new File(dir, "jssecacerts");
        return jssecacerts.isFile() ? jssecacerts : new File(dir, "cacerts");
    }

    /**
     * Trusts the certificates the user accepted earlier, in addition to the ones of the Java installation, for the
     * HTTPS connections of this program. Called at the start of the program, before the first connection to the
     * server. Without accepted certificates nothing changes.
     */
    public static void install() {
        File file = getFile();
        if (!file.isFile()) {
            return;
        }
        try {
            KeyStore accepted = reduceToAccepted(load(file), file);
            if (accepted.size() == 0) {
                return;
            }
            apply(accepted);
            logger.info("Trusting {} accepted certificate(s) from {}", accepted.size(), file);
        } catch (Exception ex) {
            logger.error("Could not use the accepted certificates of the user {}", file, ex);
        }
    }

    /**
     * @return the certificates accepted by the user (empty if there are none)
     */
    public static KeyStore loadAccepted() throws Exception {
        File file = getFile();
        if (file.isFile()) {
            return load(file);
        }
        KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
        keyStore.load(null, PASSWORD.toCharArray());
        return keyStore;
    }

    /**
     * @return the certificates of the Java installation plus the ones the user accepted, in memory; used to check
     * whether a server is already trusted
     */
    public static KeyStore loadCurrent() throws Exception {
        KeyStore merged = load(getJavaTrustStore());
        KeyStore accepted = loadAccepted();
        for (String alias : Collections.list(accepted.aliases())) {
            Certificate certificate = accepted.getCertificate(alias);
            if (certificate != null) {
                merged.setCertificateEntry("user-" + alias, certificate);
            }
        }
        return merged;
    }

    /**
     * Adds an accepted certificate to the user's file and trusts it right away, so no restart and no administrator
     * rights are needed.
     */
    public static void addCertificate(String alias, X509Certificate certificate) throws Exception {
        KeyStore accepted = loadAccepted();
        accepted.setCertificateEntry(alias, certificate);
        save(accepted, getFile());
        apply(accepted);
        logger.info("Certificate {} added to the accepted certificates of the user {}", alias, getFile());
    }

    /**
     * Removes what is not an accepted certificate from a trust store of an older version (a copy of the Java cacerts
     * with the accepted certificates) and saves the file if something was removed.
     */
    static KeyStore reduceToAccepted(KeyStore keyStore, File file) throws Exception {
        Set<Certificate> java = new HashSet<>();
        try {
            KeyStore javaStore = load(getJavaTrustStore());
            for (String alias : Collections.list(javaStore.aliases())) {
                java.add(javaStore.getCertificate(alias));
            }
        } catch (Exception ex) {
            logger.warn("Could not read the trust store of the Java installation", ex);
        }
        int removed = 0;
        for (String alias : Collections.list(keyStore.aliases())) {
            Certificate certificate = keyStore.getCertificate(alias);
            if (!ACCEPTED_ALIAS.matcher(alias).matches() || certificate == null || java.contains(certificate)) {
                keyStore.deleteEntry(alias);
                removed++;
            }
        }
        if (removed > 0) {
            save(keyStore, file);
            logger.info("Removed {} certificates of an old Java installation from {}, {} accepted certificate(s) kept",
                    removed, file, keyStore.size());
        }
        return keyStore;
    }

    static KeyStore load(File file) throws Exception {
        KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
        try (InputStream in = new FileInputStream(file)) {
            keyStore.load(in, PASSWORD.toCharArray());
        }
        return keyStore;
    }

    static void save(KeyStore keyStore, File file) throws Exception {
        File dir = file.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Could not create " + dir);
        }
        File temp = new File(dir, file.getName() + ".tmp");
        try (OutputStream out = new FileOutputStream(temp)) {
            keyStore.store(out, PASSWORD.toCharArray());
        }
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    static X509TrustManager trustManager(KeyStore keyStore) throws Exception {
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(keyStore);
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509TrustManager) {
                return (X509TrustManager) tm;
            }
        }
        throw new IllegalStateException("No X509 trust manager");
    }

    /**
     * @return a trust manager that accepts what the Java installation trusts, otherwise what the user accepted
     */
    static X509TrustManager combined(X509TrustManager java, X509TrustManager accepted) {
        return new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                java.checkClientTrusted(chain, authType);
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                try {
                    java.checkServerTrusted(chain, authType);
                } catch (CertificateException notTrustedByJava) {
                    try {
                        accepted.checkServerTrusted(chain, authType);
                    } catch (CertificateException notAccepted) {
                        throw notTrustedByJava;
                    }
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                List<X509Certificate> all = new ArrayList<>(Arrays.asList(java.getAcceptedIssuers()));
                all.addAll(Arrays.asList(accepted.getAcceptedIssuers()));
                return all.toArray(new X509Certificate[0]);
            }
        };
    }

    private static void apply(KeyStore accepted) throws Exception {
        X509TrustManager tm = combined(trustManager(load(getJavaTrustStore())), trustManager(accepted));
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{tm}, null);
        SSLContext.setDefault(context);
        HttpsURLConnection.setDefaultSSLSocketFactory(context.getSocketFactory());
    }
}
