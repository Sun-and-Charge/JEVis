/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEAlarm.
 * <p>
 * JEAlarm is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JEAlarm is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JEAlarm. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JEAlarm is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.jealarm;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisDataSource;
import org.jevis.api.JEVisException;
import org.jevis.api.JEVisObject;
import org.jevis.api.JEVisSample;
import org.jevis.commons.classes.JC;
import org.jevis.commons.mail.MailRecipients;
import org.jevis.jeapi.ws.JEVisDataSourceWS;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Push messages of alarm mails to the app (R10, docs/PUSH.md): the users and groups of the notification ("Recipient
 * Users", "Recipient Groups") get a push of the mail's kind through {@code POST /web/push/send}. Never throws.
 */
final class AlarmPush {

    private static final Logger logger = LogManager.getLogger(AlarmPush.class);

    private AlarmPush() {
    }

    /**
     * @return the devices reached, 0 if push is off, there are no recipient users/groups or the request failed
     */
    static int push(JEVisDataSource ds, JEVisObject notification, String kind, long id, Map<String, String> params) {
        try {
            if (!(ds instanceof JEVisDataSourceWS) || notification == null) return 0;
            List<Long> to = recipients(notification);
            if (to.isEmpty()) return 0;
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("to", to);
            body.put("kind", kind);
            body.put("id", id);
            body.put("params", params);
            JsonNode answer = ((JEVisDataSourceWS) ds).postJson("web/push/send", body);
            int sent = answer.path("sent").asInt(0);
            if (sent > 0) logger.info("Push {} of alarm configuration {} sent to {} device(s)", kind, id, sent);
            return sent;
        } catch (JEVisException e) {
            if (e.getCode() != 404 && e.getCode() != 503) logger.warn("Push {} of alarm configuration {} failed: {}", kind, id, e.getMessage());
            return 0;
        } catch (Exception e) {
            logger.warn("Push {} of alarm configuration {} failed: {}", kind, id, e.getMessage());
            return 0;
        }
    }

    /**
     * @return the ids of "Recipient Users" and "Recipient Groups" of the notification
     */
    static List<Long> recipients(JEVisObject notification) throws JEVisException {
        List<Long> ids = new ArrayList<>();
        for (String name : new String[]{JC.Notification.EMailNotification.a_RecipientUsers,
                JC.Notification.EMailNotification.a_RecipientGroups}) {
            JEVisAttribute attribute = notification.getAttribute(name);
            if (attribute == null || !attribute.hasSample()) continue;
            JEVisSample sample = attribute.getLatestSample();
            if (sample == null) continue;
            for (Long id : MailRecipients.parseIds(sample.getValueAsString())) {
                if (!ids.contains(id)) ids.add(id);
            }
        }
        return ids;
    }
}
