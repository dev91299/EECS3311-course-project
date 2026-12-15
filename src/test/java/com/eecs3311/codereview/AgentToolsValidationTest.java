package com.eecs3311.codereview;

import com.eecs3311.codereview.agent.CodeRetriever;
import com.eecs3311.codereview.agent.tools.*;
import com.eecs3311.codereview.repo.RepoManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AgentToolsValidationTest {
    private RepoManager repo;

    @BeforeEach
    void importSample() throws Exception {
        repo = new RepoManager();
        repo.loadFiles(Path.of("samples/demo-project").toString());
    }

    @Test
    void readToolReturnsReadableErrorsForMissingUnknownAndEscapingPaths() {
        ReadFileTool tool = new ReadFileTool(repo);
        assertTrue(tool.execute("").startsWith("ERROR:"));
        assertTrue(tool.execute("no-such-file.java").startsWith("ERROR:"));
        assertTrue(tool.execute("../outside.java").startsWith("ERROR:"));
        assertTrue(tool.execute(Path.of("/etc/passwd").toString()).startsWith("ERROR:"));
    }

    @Test
    void otherToolsReportMissingArgumentsWithoutThrowing() {
        CodeRetriever retriever = new CodeRetriever(repo);
        retriever.buildIndex(100);
        List<AgentTool> tools = List.of(
                new SearchCodeTool(retriever),
                new AnalyzeFileTool((file, strategy) -> List.of(), List.of("security")));
        for (AgentTool tool : tools) assertTrue(tool.execute("").startsWith("ERROR:"));
        assertFalse(new ListFilesTool(repo).execute("").startsWith("ERROR:")); // input is optional
        assertDoesNotThrow(() -> new GitHistoryTool(repo).execute("")); // input is optional
    }
}
