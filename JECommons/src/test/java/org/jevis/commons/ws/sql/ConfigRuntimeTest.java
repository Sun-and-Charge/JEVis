package org.jevis.commons.ws.sql;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ConfigRuntimeTest {

    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    private File file(String name, long modified) throws IOException {
        File f = dir.newFile(name);
        f.setLastModified(modified);
        return f;
    }

    @Test
    public void java25BeatsANewerJava8() throws IOException {
        File j8 = file("zulu8.86.0.25-ca-fx-jre8.0.452-win_x64.zip", 2_000_000_000_000L);
        File j25 = file("zulu25.30.17-ca-fx-jre25.0.1-win_x64.zip", 1_000_000_000_000L);
        assertEquals(j25, Config.latestRuntime(new File[]{j8, j25}));
    }

    @Test
    public void newestOfTheSameVersionWins() throws IOException {
        File older = file("zulu25.28.85-ca-fx-jre25.0.0-win_x64.zip", 1_000_000_000_000L);
        File newer = file("zulu25.30.17-ca-fx-jre25.0.1-win_x64.zip", 1_500_000_000_000L);
        assertEquals(newer, Config.latestRuntime(new File[]{older, newer}));
    }

    @Test
    public void onlyJava8StaysAsBefore() throws IOException {
        File j8 = file("zulu8.86.0.25-ca-fx-jre8.0.452-win_x64.zip", 1_000_000_000_000L);
        File other = file("readme.txt", 2_000_000_000_000L);
        assertEquals(j8, Config.latestRuntime(new File[]{other, j8}));
    }

    @Test
    public void noRuntime() throws IOException {
        assertNull(Config.latestRuntime(new File[]{file("readme.txt", 1_000_000_000_000L)}));
    }
}
