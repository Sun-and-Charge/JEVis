package org.jevis.jeconfig.application.navigation;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A remembered site that no longer exists falls back to all sites, so the overviews do not stay empty.
 */
public class NavigationStoreTest {

    @Test
    public void knownSites() {
        List<Long> sites = Arrays.asList(8613L, 8614L);
        assertTrue(NavigationStore.isKnownSite(0, sites));
        assertTrue(NavigationStore.isKnownSite(8614, sites));
        assertFalse("deleted site", NavigationStore.isKnownSite(1048018, sites));
    }

    @Test
    public void withOneSiteOnlyAllSites() {
        assertTrue(NavigationStore.isKnownSite(0, Collections.singletonList(8613L)));
        assertFalse(NavigationStore.isKnownSite(8613, Collections.singletonList(8613L)));
        assertFalse(NavigationStore.isKnownSite(8613, Collections.emptyList()));
    }
}
