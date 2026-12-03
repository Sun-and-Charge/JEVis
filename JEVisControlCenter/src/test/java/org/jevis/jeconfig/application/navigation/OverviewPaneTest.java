package org.jevis.jeconfig.application.navigation;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * The overview shows few cards per section and few cards per page, so thousands of entries do not make it lag.
 */
public class OverviewPaneTest {

    @Test
    public void sectionShowsItsFirstEntries() {
        assertEquals(5, OverviewPane.shownCount(5, false, OverviewPane.CARD_BUDGET));
        assertEquals(OverviewPane.SECTION_LIMIT, OverviewPane.shownCount(400, false, OverviewPane.CARD_BUDGET));
    }

    @Test
    public void pageBudgetLimitsLaterSections() {
        assertEquals(10, OverviewPane.shownCount(400, false, 10));
        assertEquals(0, OverviewPane.shownCount(400, false, 0));
    }

    @Test
    public void openedSectionShowsEverything() {
        assertEquals(400, OverviewPane.shownCount(400, true, 0));
    }
}
