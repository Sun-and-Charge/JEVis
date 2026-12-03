package org.jevis.commons.cli;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ServiceObjectsTest {

    private static final List<Long> COLLECTORS = Arrays.asList(18352L, 8624L);

    @Test
    public void configuredObjectIsUsedWhenReadable() {
        assertEquals(Long.valueOf(18352), ServiceObjects.chooseId(COLLECTORS, Collections.singletonList(18352L)));
        assertEquals(Long.valueOf(8624), ServiceObjects.chooseId(COLLECTORS, Collections.singletonList(8624L)));
    }

    @Test
    public void sharedConfigurationListsOneObjectPerClass() {
        /* one jevis.xml for the collector (18352) and the processor (18360) of a host */
        List<Long> configured = Arrays.asList(18360L, 18352L);
        assertEquals(Long.valueOf(18352), ServiceObjects.chooseId(COLLECTORS, configured));
        assertEquals(Long.valueOf(18360), ServiceObjects.chooseId(Arrays.asList(9000L, 18360L), configured));
    }

    @Test
    public void withoutConfigurationTheLowestIdIsUsedWhateverTheOrder() {
        assertEquals(Long.valueOf(8624), ServiceObjects.chooseId(COLLECTORS, Collections.emptyList()));
        assertEquals(Long.valueOf(8624), ServiceObjects.chooseId(Arrays.asList(8624L, 18352L), null));
    }

    @Test
    public void unknownConfiguredIdFallsBackToTheLowest() {
        assertEquals(Long.valueOf(8624), ServiceObjects.chooseId(COLLECTORS, Collections.singletonList(999L)));
    }

    @Test
    public void noObjects() {
        assertNull(ServiceObjects.chooseId(Collections.emptyList(), Collections.singletonList(5L)));
        assertNull(ServiceObjects.chooseId(null, null));
    }

    @Test
    public void parsesTheConfiguredValue() {
        assertEquals(Collections.singletonList(18352L), ServiceObjects.parseIds(" 18352 "));
        assertEquals(Arrays.asList(18352L, 18360L), ServiceObjects.parseIds("18352, 18360"));
        assertEquals(Arrays.asList(18352L, 18360L), ServiceObjects.parseIds("18352;abc 18360"));
        assertTrue(ServiceObjects.parseIds("").isEmpty());
        assertTrue(ServiceObjects.parseIds(null).isEmpty());
    }
}
