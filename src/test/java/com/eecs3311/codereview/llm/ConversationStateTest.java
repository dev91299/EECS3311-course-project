package com.eecs3311.codereview.llm;

import com.eecs3311.codereview.app.AgentController;
import com.eecs3311.codereview.model.ChatMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ConversationStateTest {
    @AfterEach
    void resetProvider() {
        LLMClient.getInstance().reloadConfiguration();
    }

    @Test
    void chatCarriesSuccessfulTurnsAndRollsBackFailedTurn() throws Exception {
        List<LLMRequest> requests = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        LLMClient.getInstance().setProviderForTesting(new LLMProvider() {
            @Override public LLMResponse complete(LLMRequest request) throws LLMException {
                requests.add(request);
                int call = calls.incrementAndGet();
                if (call == 3) throw new LLMException("temporary", false, 500);
                return new LLMResponse(call == 1 ? "first answer" : "second answer",
                        "stub", 1, 1, 1L, false, false);
            }
            @Override public String name() { return "test-stub"; }
        });

        AgentController controller = new AgentController();
        controller.handleImport(Path.of("samples/demo-project").toString(), false);
        controller.submitChat("first question", null);
        controller.submitChat("second question", null);
        assertTrue(requests.get(1).getMessages().stream()
                .anyMatch(message -> message.getContent().contains("first question")));
        assertTrue(requests.get(1).getMessages().stream()
                .anyMatch(message -> message.getContent().contains("first answer")));

        assertThrows(LLMException.class, () -> controller.submitChat("unanswered question", null));
        assertFalse(controller.getAgent().getConversation().stream()
                .anyMatch(message -> message.getContent().contains("unanswered question")));
    }
}
