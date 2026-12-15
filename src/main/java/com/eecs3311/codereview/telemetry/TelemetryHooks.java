package com.eecs3311.codereview.telemetry;

import com.eecs3311.codereview.agent.CodeRetriever;
import com.eecs3311.codereview.llm.LLMResponse;
import com.eecs3311.codereview.model.ChatMessage;

import java.util.List;

/** Installs the current thread's optional hook; the default leaves GUI and CLI uninstrumented. */
public final class TelemetryHooks {

    private static final ThreadLocal<AgentTelemetryHook> CURRENT = new ThreadLocal<>();

    private TelemetryHooks() {
    }

    public static void install(AgentTelemetryHook hook) {
        if (hook == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(hook);
        }
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static AgentTelemetryHook.Operation startAgent() {
        return start(AgentTelemetryHook::startAgent);
    }

    public static AgentTelemetryHook.Operation startSearch(String query, int maxSnippets,
                                                           int linesOfContext) {
        return start(hook -> hook.startSearch(query, maxSnippets, linesOfContext));
    }

    public static AgentTelemetryHook.Operation startModel(String provider, String model,
                                                          List<ChatMessage> messages) {
        return start(hook -> hook.startModel(provider, model, messages));
    }

    private static AgentTelemetryHook.Operation start(
            java.util.function.Function<AgentTelemetryHook, AgentTelemetryHook.Operation> action) {
        AgentTelemetryHook hook = CURRENT.get();
        if (hook == null) {
            hook = AgentTelemetryHook.NOOP;
        }
        try {
            AgentTelemetryHook.Operation operation = action.apply(hook);
            return operation == null ? AgentTelemetryHook.Operation.NOOP
                    : new SafeOperation(operation);
        } catch (RuntimeException ignored) {
            return AgentTelemetryHook.Operation.NOOP;
        }
    }

    private static final class SafeOperation implements AgentTelemetryHook.Operation {
        private final AgentTelemetryHook.Operation delegate;

        private SafeOperation(AgentTelemetryHook.Operation delegate) {
            this.delegate = delegate;
        }

        @Override
        public void recordSearchResults(List<CodeRetriever.Snippet> snippets) {
            safely(() -> delegate.recordSearchResults(snippets));
        }

        @Override
        public void recordModelResponse(LLMResponse response) {
            safely(() -> delegate.recordModelResponse(response));
        }

        @Override
        public void succeed() {
            safely(delegate::succeed);
        }

        @Override
        public void fail() {
            safely(delegate::fail);
        }

        @Override
        public void close() {
            safely(delegate::close);
        }

        private void safely(Runnable operation) {
            try {
                operation.run();
            } catch (RuntimeException ignored) {
                // Optional tracing must never change the agent's answer or failure behavior.
            }
        }
    }
}
