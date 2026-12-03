package org.jevis.ecp;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpFormsTest {

    @Test
    void urlEncodedEscapesValues() {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("username", "demo user");
        f.put("password", "a&b=c+ä");
        assertEquals("username=demo+user&password=a%26b%3Dc%2B%C3%A4", HttpForms.urlEncoded(f));
    }

    @Test
    void multipartHasOneFilePart() {
        byte[] body = HttpForms.multipartFile("XYZ", "file", "data.csv", "text/csv",
                "01.12.2026 00:00;1,5\n".getBytes(StandardCharsets.UTF_8));
        assertEquals("--XYZ\r\n"
                        + "Content-Disposition: form-data; name=\"file\"; filename=\"data.csv\"\r\n"
                        + "Content-Type: text/csv\r\n\r\n"
                        + "01.12.2026 00:00;1,5\n"
                        + "\r\n--XYZ--\r\n",
                new String(body, StandardCharsets.UTF_8));
    }
}
