package com.eecs3311.codereview.eval;

import com.eecs3311.codereview.agent.CodeRetriever;
import com.eecs3311.codereview.llm.LLMResponse;
import com.eecs3311.codereview.model.ChatMessage;
import com.eecs3311.codereview.telemetry.AgentTelemetryHook;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/** OpenTelemetry implementation of the core's optional evaluation hook. */
final class OpenTelemetryAgentHook implements AgentTelemetryHook {

    private final Tracer tracer;
    private final SecretMasker secretMasker;

    OpenTelemetryAgentHook(Tracer tracer, SecretMasker secretMasker) {
        this.tracer = tracer;
        this.secretMasker = secretMasker;
    }

    @Override
    public Operation startAgent() {
        Span span = tracer.spanBuilder("invoke_agent code-review-assistant").startSpan();
        span.setAttribute("gen_ai.operation.name", "invoke_agent");
        return new SpanOperation(span);
    }

    @Override
    public Operation startSearch(String query, int maxSnippets, int linesOfContext) {
        Span span = tracer.spanBuilder("execute_tool search_code").startSpan();
        span.setAttribute("gen_ai.operation.name", "execute_tool");
        span.setAttribute("gen_ai.tool.name", "search_code");
        span.setAttribute("gen_ai.tool.call.arguments", new JSONObject()
                .put("query", redact(query))
                .put("max_snippets", maxSnippets)
                .put("lines_of_context", linesOfContext).toString());
        return new SpanOperation(span) {
            @Override
            public void recordSearchResults(List<CodeRetriever.Snippet> snippets) {
                JSONArray result = new JSONArray();
                for (CodeRetriever.Snippet snippet : snippets) {
                    result.put(new JSONObject()
                            .put("file", redact(snippet.getFilePath()))
                            .put("start_line", snippet.getStartLine())
                            .put("score", snippet.getScore())
                            .put("text", redact(snippet.getText())));
                }
                span.setAttribute("gen_ai.tool.call.result", result.toString());
            }
        };
    }

    @Override
    public Operation startModel(String provider, String model, List<ChatMessage> messages) {
        Span span = tracer.spanBuilder("chat " + model).startSpan();
        span.setAttribute("gen_ai.operation.name", "chat");
        span.setAttribute("gen_ai.provider.name", redact(provider.toLowerCase(Locale.ROOT)));
        span.setAttribute("gen_ai.request.model", redact(model));

        JSONArray input = new JSONArray();
        for (ChatMessage message : messages) {
            input.put(new JSONObject()
                    .put("role", message.getRole().getWireName())
                    .put("content", redact(message.getContent())));
        }
        span.setAttribute("gen_ai.input.messages", input.toString());
        return new SpanOperation(span) {
            @Override
            public void recordModelResponse(LLMResponse response) {
                JSONArray output = new JSONArray().put(new JSONObject()
                        .put("role", "assistant")
                        .put("content", redact(response.getContent())));
                span.setAttribute("gen_ai.output.messages", output.toString());
                if (response.getPromptTokens() > 0) {
                    span.setAttribute("gen_ai.usage.input_tokens", response.getPromptTokens());
                }
                if (response.getCompletionTokens() > 0) {
                    span.setAttribute("gen_ai.usage.output_tokens", response.getCompletionTokens());
                }
            }
        };
    }

    private String redact(String value) {
        return secretMasker == null ? value : secretMasker.mask(value);
    }

    private static class SpanOperation implements Operation {
        private final Span span;
        private final Scope scope;
        private boolean closed;

        SpanOperation(Span span) {
            this.span = span;
            this.scope = span.makeCurrent();
        }

        @Override
        public void succeed() {
            span.setStatus(StatusCode.OK);
        }

        @Override
        public void fail() {
            span.setStatus(StatusCode.ERROR);
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                scope.close();
            } finally {
                span.end();
            }
        }
    }
}
