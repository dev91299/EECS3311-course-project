package com.eecs3311.codereview;

import com.eecs3311.codereview.agent.AgentMemory;
import com.eecs3311.codereview.agent.CodeRetriever;
import com.eecs3311.codereview.model.ReviewItem;
import com.eecs3311.codereview.model.Severity;
import com.eecs3311.codereview.model.ReviewStatus;
import com.eecs3311.codereview.repo.RepoManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MemoryAndRetrievalTest {
    @Test
    void decisionPersistsAndCorruptMemoryIsIgnored(@TempDir Path repository) throws Exception {
        AgentMemory first = new AgentMemory();
        first.attachToRepository(repository);
        ReviewItem decision = new ReviewItem("src/Login.java", 8, Severity.MEDIUM,
                "Known test fixture", "description", "suggestion", "Security", "unit-test");
        decision.updateStatus(ReviewStatus.REJECTED, "Accepted as a project convention");
        first.recordDecision(decision);

        AgentMemory second = new AgentMemory();
        second.attachToRepository(repository);
        assertEquals(1, second.size());
        assertEquals("Rejected", second.recall("login", "src/Login.java", 5)
                .get(0).getDecision());

        Files.writeString(repository.resolve(".agent-memory/memory.json"), "{broken");
        assertDoesNotThrow(() -> new AgentMemory().attachToRepository(repository));
    }

    @Test
    void passwordSearchRanksLoginServiceAndEmptyQueryHasNoMatches() throws Exception {
        RepoManager repository = new RepoManager();
        repository.loadFiles(Path.of("samples/demo-project").toString());
        CodeRetriever retriever = new CodeRetriever(repository);
        retriever.buildIndex(100);
        assertTrue(retriever.retrieve("password", 5, 10).get(0).getFilePath()
                .endsWith("LoginService.java"));
        assertTrue(retriever.retrieve("  ", 5, 10).isEmpty());
    }
}
