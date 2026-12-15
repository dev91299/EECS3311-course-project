package com.eecs3311.codereview.telemetry;

import com.eecs3311.codereview.agent.CodeRetriever;
import com.eecs3311.codereview.llm.LLMResponse;
import com.eecs3311.codereview.model.ChatMessage;

import java.util.List;

/** Optional instrumentation boundary used by the core without depending on a telemetry SDK. */
public interface AgentTelemetryHook {

    AgentTelemetryHook NOOP = new AgentTelemetryHook() { };

    default Operation startAgent() {
        return Operation.NOOP;
    }

    default Operation startSearch(String query, int maxSnippets, int linesOfContext) {
        return Operation.NOOP;
    }

    default Operation startModel(String provider, String model, List<ChatMessage> messages) {
        return Operation.NOOP;
    }

    interface Operation extends AutoCloseable {
        Operation NOOP = new Operation() { };

        default void recordSearchResults(List<CodeRetriever.Snippet> snippets) { }

        default void recordModelResponse(LLMResponse response) { }

        default void succeed() { }

        default void fail() { }

        @Override
        default void close() { }
    }
}
