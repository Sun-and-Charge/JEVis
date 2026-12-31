/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEWebService.
 * <p>
 * JEWebService is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEWebService is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEWebService. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEWebService is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.rest.web;

import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;

/**
 * Tender point 14: waiting JENotifier polls run the full claim only for PENDING commands they have not looked at,
 * answer once, and answer with nothing when their time is up.
 */
public class NotifierPollsTest {

    @Test
    public void claimsOnlyForNewPendingCommandsAndAnswersOnce() throws Exception {
        Set<Long> pending = new HashSet<>();
        List<Long> checks = new ArrayList<>();
        Map<Long, List<Map<String, Object>>> claimable = new HashMap<>();
        NotifierPolls polls = new NotifierPolls(() -> new HashSet<>(pending), w -> {
            checks.add(w.serviceId);
            List<Map<String, Object>> list = claimable.remove(w.serviceId);
            return list != null ? list : new ArrayList<>();
        }, () -> {
        }, Runnable::run);
        List<List<Map<String, Object>>> answers = new ArrayList<>();
        NotifierPolls.Waiter waiter = new NotifierPolls.Waiter(50, 7, 10_000, Collections.singleton(1L), answers::add);
        polls.await(waiter);

        polls.tick(1000);
        assertTrue("nothing pending: no claim", checks.isEmpty());
        pending.add(1L);
        polls.tick(2000);
        assertTrue("command 1 was seen already (another instance's)", checks.isEmpty());

        pending.add(2L);
        polls.tick(3000);
        assertEquals("a new command: one claim, nothing for this instance", 1, checks.size());
        polls.tick(4000);
        assertEquals("not again for the same commands", 1, checks.size());

        pending.add(3L);
        Map<String, Object> command = new HashMap<>();
        command.put("id", 3L);
        claimable.put(50L, Collections.singletonList(command));
        polls.tick(5000);
        assertEquals(1, answers.size());
        assertEquals(3L, answers.get(0).get(0).get("id"));
        assertEquals(0, polls.waiting());
        polls.finish(waiter, new ArrayList<>());
        assertEquals("answered once", 1, answers.size());
    }

    @Test
    public void expiredPollsAnswerEmpty() throws Exception {
        NotifierPolls polls = new NotifierPolls(() -> Collections.singleton(1L), w -> {
            throw new AssertionError("no claim after the deadline");
        }, () -> {
        }, Runnable::run);
        List<List<Map<String, Object>>> answers = new ArrayList<>();
        polls.await(new NotifierPolls.Waiter(50, 7, 1000, null, answers::add));
        polls.tick(1000);
        assertEquals(1, answers.size());
        assertTrue(answers.get(0).isEmpty());
        assertEquals(0, polls.waiting());
    }
}
