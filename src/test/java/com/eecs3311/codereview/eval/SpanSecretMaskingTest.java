package com.eecs3311.codereview.eval;

import com.eecs3311.codereview.agent.CodeRetriever;
import com.eecs3311.codereview.llm.LLMResponse;
import com.eecs3311.codereview.model.ChatMessage;
import com.eecs3311.codereview.repo.RepoManager;
import com.eecs3311.codereview.telemetry.AgentTelemetryHook;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpanSecretMaskingTest {

    private static final Pattern PASSWORD_ASSIGNMENT = Pattern.compile(
            "(?i)[A-Za-z_$][A-Za-z0-9_$]*(?:password|passwd|secret|token|api.?key|credential)"
                    + "[A-Za-z0-9_$]*\\s*=\\s*\"((?:\\\\.|[^\"\\\\])*)\"");

    @Test
    void masksLearnedDemoPasswordInRecordedContentAttributes(@TempDir Path repository)
            throws Exception {
        Path demoRoot = Path.of("samples/demo-project");
        String sourceText = Files.readString(
                demoRoot.resolve("src/com/acme/shop/LoginService.java"));
        Matcher passwordAssignment = PASSWORD_ASSIGNMENT.matcher(sourceText);
        assertTrue(passwordAssignment.find(), "demo source should contain its password assignment");
        String demoPassword = passwordAssignment.group(1);
        SecretMasker masker = SecretMasker.fromRepository(demoRoot);

        Path indexedRepo = repository.resolve("repo");
        Files.createDirectory(indexedRepo);
        Files.writeString(indexedRepo.resolve("credential-" + demoPassword + ".java"),
                sourceText);

        RepoManager repoManager = new RepoManager();
        repoManager.loadFiles(indexedRepo.toString());
        CodeRetriever retriever = new CodeRetriever(repoManager);
        retriever.buildIndex(20);
        List<CodeRetriever.Snippet> snippets = retriever.retrieve("password", 4, 14);
        assertFalse(snippets.isEmpty());

        CapturingExporter exporter = new CapturingExporter();
        SdkTracerProvider provider = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build();
        try {
            OpenTelemetryAgentHook hook = new OpenTelemetryAgentHook(
                    provider.get("masking-test"), masker);

            AgentTelemetryHook.Operation search = hook.startSearch(
                    "DB_PASSWORD = \"" + demoPassword + "\"", 4, 14);
            search.recordSearchResults(snippets);
            search.succeed();
            search.close();

            AgentTelemetryHook.Operation model = hook.startModel("fixture", "fixture-model",
                    List.of(ChatMessage.user(sourceText)));
            model.recordModelResponse(new LLMResponse(sourceText, "fixture-model", 5, 7,
                    1, false, false));
            model.succeed();
            model.close();

            assertAttributeIsRedacted(exporter.spans, "execute_tool search_code",
                    "gen_ai.tool.call.arguments", demoPassword);
            assertAttributeIsRedacted(exporter.spans, "execute_tool search_code",
                    "gen_ai.tool.call.result", demoPassword);
            assertAttributeIsRedacted(exporter.spans, "chat fixture-model",
                    "gen_ai.input.messages", demoPassword);
            assertAttributeIsRedacted(exporter.spans, "chat fixture-model",
                    "gen_ai.output.messages", demoPassword);
        } finally {
            provider.close();
        }
    }

    private static void assertAttributeIsRedacted(List<SpanData> spans, String spanName,
                                                   String attributeName, String demoPassword) {
        SpanData span = spans.stream().filter(item -> item.getName().equals(spanName))
                .findFirst().orElse(null);
        assertNotNull(span);
        String value = span.getAttributes().get(AttributeKey.stringKey(attributeName));
        assertNotNull(value);
        assertTrue(value.contains("[REDACTED]"));
        assertFalse(value.contains(demoPassword));
        if (value.startsWith("[")) {
            new JSONArray(value);
        } else {
            new JSONObject(value);
        }
    }

    private static final class CapturingExporter implements SpanExporter {
        private final List<SpanData> spans = new ArrayList<>();

        @Override
        public CompletableResultCode export(Collection<SpanData> exported) {
            spans.addAll(exported);
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    }
}
