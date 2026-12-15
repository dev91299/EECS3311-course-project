package com.eecs3311.codereview;

import com.eecs3311.codereview.llm.*;
import com.eecs3311.codereview.llm.decorator.RetryingProvider;
import com.eecs3311.codereview.model.ChatMessage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RetryingProviderBoundaryTest {
    private LLMRequest request() {
        return new LLMRequest(List.of(ChatMessage.user("test")), 0, 50, "unit");
    }

    @Test
    void maxAttemptsThreeMakesExactlyThreeCalls() {
        AtomicInteger calls = new AtomicInteger();
        RetryingProvider provider = new RetryingProvider(stub(calls, true, 0), 3, 100,
                null);
        assertThrows(LLMException.class, () -> provider.complete(request()));
        assertEquals(3, calls.get());
    }

    @Test
    void nonRetryableFailureIsNotRetried() {
        AtomicInteger calls = new AtomicInteger();
        RetryingProvider provider = new RetryingProvider(stub(calls, false, 0), 3, 100,
                null);
        assertThrows(LLMException.class, () -> provider.complete(request()));
        assertEquals(1, calls.get());
    }

    @Test
    void honorsSmallRetryAfterHintAndThenSucceeds() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        StringBuilder progress = new StringBuilder();
        long start = System.nanoTime();
        RetryingProvider provider = new RetryingProvider(new LLMProvider() {
            @Override public LLMResponse complete(LLMRequest request) throws LLMException {
                if (calls.incrementAndGet() == 1)
                    throw new LLMException("brief rate limit", true, 429, 0.001);
                return new LLMResponse("ok", "stub", 1, 1, 1L, false, false);
            }
            @Override public String name() { return "stub"; }
        }, 2, 100, progress::append);
        assertEquals("ok", provider.complete(request()).getContent());
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
        assertEquals(2, calls.get());
        assertTrue(elapsedMillis >= 200, "the 1ms hint receives the retry safety padding");
        assertTrue(elapsedMillis < 1_000, "the tiny hint keeps this test short");
        assertTrue(progress.toString().contains("provider asked for"));
    }

    private LLMProvider stub(AtomicInteger calls, boolean retryable, int retryAfter) {
        return new LLMProvider() {
            @Override public LLMResponse complete(LLMRequest request) throws LLMException {
                calls.incrementAndGet();
                throw new LLMException("stub failure", retryable, retryable ? 503 : 400,
                        retryAfter);
            }
            @Override public String name() { return "stub"; }
        };
    }
}
