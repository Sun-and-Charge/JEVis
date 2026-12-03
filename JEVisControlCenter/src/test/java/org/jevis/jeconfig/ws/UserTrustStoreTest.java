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

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.net.ssl.SSLContext;
import javax.net.ssl.X509TrustManager;
import java.io.File;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Accepted certificates go into the user's file, never into the Java installation; the Java certificates stay the
 * ones of the running Java.
 */
public class UserTrustStoreTest {

    private String userHome;
    private File tempHome;
    private SSLContext defaultContext;
    private KeyStore java;
    private List<String> javaAliases;

    @Before
    public void setUp() throws Exception {
        userHome = System.getProperty("user.home");
        tempHome = Files.createTempDirectory("jevis-truststore").toFile();
        System.setProperty("user.home", tempHome.getAbsolutePath());
        defaultContext = SSLContext.getDefault();
        java = UserTrustStore.load(UserTrustStore.getJavaTrustStore());
        javaAliases = Collections.list(java.aliases());
    }

    @After
    public void tearDown() {
        System.setProperty("user.home", userHome);
        SSLContext.setDefault(defaultContext);
    }

    private X509Certificate javaCertificate(int i) throws Exception {
        return (X509Certificate) java.getCertificate(javaAliases.get(i));
    }

    @Test
    public void onlyAcceptedCertificatesAreStored() throws Exception {
        File javaStore = UserTrustStore.getJavaTrustStore();
        long javaStoreModified = javaStore.lastModified();

        assertFalse(UserTrustStore.getFile().exists());
        UserTrustStore.addCertificate("jevis.example.org-20261104", javaCertificate(0));

        File userStore = UserTrustStore.getFile();
        assertTrue(userStore.getAbsolutePath().startsWith(tempHome.getAbsolutePath()));
        KeyStore saved = UserTrustStore.load(userStore);
        assertEquals(1, saved.size());
        assertTrue(saved.containsAlias("jevis.example.org-20261104"));
        assertEquals(javaStoreModified, javaStore.lastModified());
        assertNull("the Java certificates are not replaced", System.getProperty("javax.net.ssl.trustStore"));
        assertNotSame(defaultContext, SSLContext.getDefault());

        UserTrustStore.addCertificate("second-20261104", javaCertificate(1));
        assertEquals(2, UserTrustStore.load(userStore).size());
        assertEquals("check store: Java plus accepted", java.size() + 2, UserTrustStore.loadCurrent().size());
    }

    @Test
    public void oldSnapshotIsReducedToTheAcceptedCertificates() throws Exception {
        /* old versions: a copy of the Java cacerts plus the accepted certificates */
        X509Certificate own = selfSigned();
        KeyStore old = UserTrustStore.load(UserTrustStore.getJavaTrustStore());
        old.setCertificateEntry("jevis.example.org-20250101", own);
        old.setCertificateEntry("copy-of-a-root-20250101", javaCertificate(1));
        UserTrustStore.save(old, UserTrustStore.getFile());

        UserTrustStore.install();
        KeyStore reduced = UserTrustStore.load(UserTrustStore.getFile());
        assertEquals(Collections.singletonList("jevis.example.org-20250101"), Collections.list(reduced.aliases()));
        assertEquals(own, reduced.getCertificate("jevis.example.org-20250101"));
        assertNotSame("the accepted certificate is trusted", defaultContext, SSLContext.getDefault());
    }

    /** a self-signed certificate made with the keytool of the running Java */
    private X509Certificate selfSigned() throws Exception {
        File store = new File(tempHome, "self.p12");
        String keytool = System.getProperty("java.home") + File.separator + "bin" + File.separator + "keytool";
        Process p = new ProcessBuilder(keytool, "-genkeypair", "-alias", "self", "-keyalg", "EC", "-dname",
                "CN=jevis.example.org", "-validity", "30", "-keystore", store.getAbsolutePath(), "-storetype", "PKCS12",
                "-storepass", "changeit").redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assertEquals(0, p.waitFor());
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (java.io.InputStream in = Files.newInputStream(store.toPath())) {
            ks.load(in, "changeit".toCharArray());
        }
        return (X509Certificate) ks.getCertificate("self");
    }

    @Test
    public void installWithoutUserStoreChangesNothing() throws Exception {
        UserTrustStore.install();
        assertNull(System.getProperty("javax.net.ssl.trustStore"));
        assertSame(defaultContext, SSLContext.getDefault());
    }

    @Test
    public void combinedTrustsJavaOrAccepted() throws Exception {
        X509Certificate[] chain = {javaCertificate(0)};
        X509TrustManager yes = manager(true);
        X509TrustManager no = manager(false);
        UserTrustStore.combined(yes, no).checkServerTrusted(chain, "RSA");
        UserTrustStore.combined(no, yes).checkServerTrusted(chain, "RSA");
        try {
            UserTrustStore.combined(no, no).checkServerTrusted(chain, "RSA");
            fail("trusted by neither");
        } catch (CertificateException expected) {
            assertEquals("java", expected.getMessage());
        }
    }

    private static X509TrustManager manager(boolean trusts) {
        return new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (!trusts) throw new CertificateException("java");
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
    }
}
