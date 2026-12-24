/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JEVis.
 * <p>
 * JEVis is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation in version 3.
 * <p>
 * JEVis is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with JEVis. If not, see
 * <http://www.gnu.org/licenses/>.
 */
package org.jevis.emaildatasource;

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** R08: files from mails are handled in arrival order and attachments in nested parts are found. */
class EMailOrderTest {

    static MimeBodyPart file(String name, String content) throws Exception {
        MimeBodyPart part = new MimeBodyPart();
        part.setText(content);
        part.setFileName(name);
        part.setDisposition(MimeBodyPart.ATTACHMENT);
        return part;
    }

    static MimeMessage mail(Session session, long sent, MimeMultipart content) throws Exception {
        MimeMessage message = new MimeMessage(session);
        message.setSentDate(new Date(sent));
        message.setContent(content);
        message.saveChanges();
        return message;
    }

    @Test
    void messagesInArrivalOrder() throws Exception {
        Session session = Session.getInstance(new Properties());
        MimeMessage late = mail(session, 3_000_000L, new MimeMultipart(file("b.txt", "b")));
        MimeMessage early = mail(session, 1_000_000L, new MimeMultipart(file("a.txt", "a")));
        List<Message> ordered = EMailManager.inArrivalOrder(Arrays.asList(late, early));
        assertEquals(early, ordered.get(0));
        assertEquals(late, ordered.get(1));
    }

    @Test
    void nestedAttachmentsByFileName() throws Exception {
        MimeMultipart inner = new MimeMultipart(file("day2.mscons", "2"), file("day1.mscons", "1"));
        MimeBodyPart wrapper = new MimeBodyPart();
        wrapper.setContent(inner);
        MimeBodyPart text = new MimeBodyPart();
        text.setText("see attachments");
        MimeMultipart outer = new MimeMultipart(text, wrapper, file("day0.mscons", "0"));
        MimeMessage message = mail(Session.getInstance(new Properties()), 1L, outer);
        MimeMessage read = new MimeMessage(Session.getInstance(new Properties()), toStream(message));
        List<String> names = EMailManager.attachmentParts((MimeMultipart) read.getContent()).stream()
                .map(p -> {
                    try {
                        return p.getFileName();
                    } catch (Exception e) {
                        return null;
                    }
                }).filter(n -> n != null).collect(Collectors.toList());
        assertEquals(Arrays.asList("day0.mscons", "day1.mscons", "day2.mscons"), names);
    }

    static java.io.InputStream toStream(MimeMessage message) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        message.writeTo(out);
        return new java.io.ByteArrayInputStream(out.toByteArray());
    }
}
