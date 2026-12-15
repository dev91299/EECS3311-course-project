package com.eecs3311.codereview.eval;

import com.eecs3311.codereview.json.Json;
import com.eecs3311.codereview.llm.LLMException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class EvalSessionProtocolIntegrationTest {
    @Test
    void emitsOneOrderedJsonLinePerRequestAndContinuesAfterModelFailure() {
        String input = "\n{\"id\":\"a\",\"input\":\"one\"}\n"
                + "{\"id\":\"b\",\"input\":\"two\"}\n";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        AtomicInteger calls = new AtomicInteger();
        int code = EvalSession.processLines(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(bytes, true, StandardCharsets.UTF_8), (question, request) -> {
                    if (calls.incrementAndGet() == 1) throw new LLMException("stub unavailable", false, 503);
                    return new EvalSession.AnswerResult("answer " + question, false);
                });
        assertEquals(0, code);
        String[] lines = bytes.toString(StandardCharsets.UTF_8).strip().split("\\R");
        assertEquals(2, lines.length);
        Map<String, Object> first = Json.parseObject(lines[0]);
        Map<String, Object> second = Json.parseObject(lines[1]);
        assertEquals("a", first.get("id"));
        assertTrue(((String) first.get("output")).contains("model service could not answer"));
        assertEquals("b", second.get("id"));
        assertEquals("answer two", second.get("output"));
    }

    @Test
    void malformedInputReturnsOneAndEofReturnsZero() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertEquals(1, EvalSession.processLines(bytes("not-json"), new PrintStream(output),
                (question, request) -> new EvalSession.AnswerResult("ok", false)));
        assertEquals(0, EvalSession.processLines(bytes(""), new PrintStream(new ByteArrayOutputStream()),
                (question, request) -> new EvalSession.AnswerResult("unused", false)));
    }

    @Test
    void workerErrorIsLoggedAndStopsWithoutWritingAMisalignedResponse() {
        String request = "{\"id\":\"one\",\"input\":\"trigger\"}\n";
        ByteArrayOutputStream protocol = new ByteArrayOutputStream();
        ByteArrayOutputStream diagnostic = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        int code;
        try {
            System.setErr(new PrintStream(diagnostic, true, StandardCharsets.UTF_8));
            code = EvalSession.processLines(bytes(request),
                    new PrintStream(protocol, true, StandardCharsets.UTF_8),
                    (question, fields) -> { throw new StackOverflowError("stub error"); });
        } finally {
            System.setErr(originalErr);
        }
        assertEquals(1, code);
        assertEquals("", protocol.toString(StandardCharsets.UTF_8));
        assertTrue(diagnostic.toString(StandardCharsets.UTF_8).contains("StackOverflowError"));
    }

    private ByteArrayInputStream bytes(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }
}
