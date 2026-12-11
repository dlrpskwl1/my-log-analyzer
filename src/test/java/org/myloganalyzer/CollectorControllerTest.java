package org.myloganalyzer;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class CollectorControllerTest {
    private final CollectorController controller = new CollectorController(null, JsonMapper.builder().build(), null, null);

    @Test void normalizesFluentBitJsonLinesAndMasksSecrets() {
        var batch = controller.decodeBatch("""
            {"date":1796980000,"log":"email user@example.org token=example-value","level":"warn"}
            {"message":"request error"}
            """);
        assertEquals(2, batch.size());
        assertEquals("WARN", batch.getFirst().get("severity"));
        assertEquals("email [email] token=[redacted]", batch.getFirst().get("message"));
        assertEquals("ERROR", batch.getLast().get("severity"));
    }

    @Test void rejectsIncompleteBatch() {
        assertThrows(ResponseStatusException.class, () -> controller.decodeBatch("[{\"message\":\"ok\"},{}]"));
    }

    @Test void escapesCsvAndNeutralizesFormulaCells() {
        assertEquals("\"'  =1+1\"", CollectorController.csvCell("  =1+1"));
        assertEquals("\"message \"\"quoted\"\"\"", CollectorController.csvCell("message \"quoted\""));
    }

    @Test void importsQuotedCsvAndSyslog() {
        var csv = controller.decodeUpload("message,severity\n\"request, completed\",warn\n", "csv");
        assertEquals("request, completed", csv.getFirst().get("message"));
        var syslog = controller.decodeUpload("<11>1 2026-01-01T00:00:00Z host app - - - failed", "syslog");
        assertEquals("ERROR", syslog.getFirst().get("severity"));
        assertEquals("2026-01-01T00:00Z", syslog.getFirst().get("timestamp"));
    }

    @Test void masksRequestAndRefererQueriesWithoutChangingPathsOrProtocol() {
        assertEquals(
            "client \"GET /find?[redacted] HTTP/1.1\" \"https://ref.example/path?[redacted]\""
                + " \"POST https://search.example/run?[redacted] HTTP/2\"",
            CollectorController.mask("client \"GET /find?q=synthetic&scope=all HTTP/1.1\" "
                + "\"https://ref.example/path?form=synthetic\" \"POST https://search.example/run?value=test HTTP/2\""));
    }

    @Test void preservesPlainQuestionMarksAndRequestsWithoutQueries() {
        String line = "What? status=ok \"GET /users/sign_in HTTP/1.1\"";
        assertEquals(line, CollectorController.mask(line));
    }
}
