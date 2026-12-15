package com.eecs3311.codereview;

import com.eecs3311.codereview.eval.EvalSession;
import com.eecs3311.codereview.eval.SecretMasker;
import com.eecs3311.codereview.json.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvalSessionTest {

    @Test
    void processesJsonLinesInOneAnswerSessionAndSkipsBlankLines() throws Exception {
        String requests = "\n"
                + "{\"id\":\"1\",\"input\":\"first\",\"otlp\":{}}\n"
                + "{\"id\":\"2\",\"input\":\"second\",\"otlp\":{}}\n";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        AtomicInteger questions = new AtomicInteger();

        int exitCode = EvalSession.processLines(
                new ByteArrayInputStream(requests.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(bytes, true, StandardCharsets.UTF_8),
                (question, request) -> new EvalSession.AnswerResult(
                        questions.incrementAndGet() + ":" + question, false));

        assertEquals(0, exitCode);
        assertEquals(2, questions.get());
        List<String> lines = bytes.toString(StandardCharsets.UTF_8).lines().toList();
        assertEquals(2, lines.size());
        Map<String, Object> first = Json.parseObject(lines.get(0));
        Map<String, Object> second = Json.parseObject(lines.get(1));
        assertEquals("1", first.get("id"));
        assertEquals("1:first", first.get("output"));
        assertEquals("2", second.get("id"));
        assertEquals("2:second", second.get("output"));
        assertEquals(Boolean.FALSE, first.get("telemetry_export_ok"));
    }

    @Test
    void masksLearnedLiteralsAndCredentialAssignments(@TempDir Path repository)
            throws Exception {
        Files.writeString(repository.resolve("Sample.java"),
                "class Sample { String DB_PASSWORD = \"learned-demo-literal\"; }");
        SecretMasker masker = SecretMasker.fromRepository(repository);

        String result = masker.mask("learned-demo-literal; PASSWORD = \"another-value\"; "
                + "API_TOKEN: 'another-token'; ordinary = 'visible'");

        assertFalse(result.contains("learned-demo-literal"));
        assertFalse(result.contains("another-value"));
        assertFalse(result.contains("another-token"));
        assertTrue(result.contains("PASSWORD = [REDACTED]"));
        assertTrue(result.contains("API_TOKEN: [REDACTED]"));
        assertTrue(result.contains("ordinary = 'visible'"));
    }
}
