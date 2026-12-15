package com.eecs3311.codereview.llm;

import com.eecs3311.codereview.app.AgentController;
import com.eecs3311.codereview.agent.CodeRetriever;
import com.eecs3311.codereview.telemetry.AgentTelemetryHook;
import com.eecs3311.codereview.telemetry.TelemetryHooks;
import com.eecs3311.codereview.model.ChatMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChatRetrievalContextTest {
    private final List<LLMRequest> requests = new ArrayList<>();
    private final List<String> tracedQueries = new ArrayList<>();
    private final List<CodeRetriever.Snippet> tracedResults = new ArrayList<>();

    @AfterEach
    void resetHooksAndProvider() {
        TelemetryHooks.clear();
        LLMClient.getInstance().reloadConfiguration();
    }

    @Test
    void namedFilesIncludeUsefulSourceAndFollowUpsCarryPreviousSearchTerms() throws Exception {
        LLMClient.getInstance().setProviderForTesting(new LLMProvider() {
            @Override public LLMResponse complete(LLMRequest request) {
                requests.add(request);
                return new LLMResponse("stub answer", "stub", 1, 1, 1L, false, false);
            }
            @Override public String name() { return "stub"; }
        });
        TelemetryHooks.install(new AgentTelemetryHook() {
            @Override public Operation startSearch(String query, int maxSnippets,
                                                   int linesOfContext) {
                tracedQueries.add(query);
                return new Operation() {
                    @Override public void recordSearchResults(List<CodeRetriever.Snippet> snippets) {
                        tracedResults.addAll(snippets);
                    }
                };
            }
        });

        AgentController controller = new AgentController();
        controller.handleImport(Path.of("samples/demo-project").toString(), false);
        controller.submitChat("What does OrderProcessor process do?", null);
        String firstContext = lastUserContent(requests.get(0));
        assertTrue(firstContext.contains("44:     public boolean process("), firstContext);

        controller.submitChat("Explain LoginService authenticate method", null);
        String loginContext = lastUserContent(requests.get(1));
        assertTrue(loginContext.contains("public boolean authenticate("), loginContext);

        controller.submitChat("How would you fix that method safely?", null);
        String followUpContext = lastUserContent(requests.get(2));
        assertTrue(followUpContext.contains("LoginService.java"), followUpContext);
        assertTrue(followUpContext.contains("public boolean authenticate("), followUpContext);
        assertTrue(tracedQueries.get(2).contains("loginservice"), tracedQueries.get(2));
        assertTrue(tracedResults.stream().anyMatch(snippet -> snippet.getText()
                .contains("public boolean authenticate(")));
    }

    @Test
    void returnedSearchContextIsBoundedToAtMostTwoHundredFiftyLines() throws Exception {
        com.eecs3311.codereview.repo.RepoManager repo = new com.eecs3311.codereview.repo.RepoManager();
        repo.loadFiles(Path.of("samples/demo-project").toString());
        CodeRetriever retriever = new CodeRetriever(repo);
        retriever.buildIndex(100);
        List<CodeRetriever.Snippet> snippets = retriever.retrieve(
                "LoginService OrderProcessor ReportArchive PriceCalculator", 4, 14, 250);
        int lines = snippets.stream().mapToInt(snippet -> numberedLines(snippet.getText())).sum();
        assertTrue(lines <= 250, "returned " + lines + " source lines");
    }

    private String lastUserContent(LLMRequest request) {
        return request.getMessages().stream()
                .filter(message -> message.getRole() == ChatMessage.Role.USER)
                .reduce((first, last) -> last)
                .orElseThrow().getContent();
    }

    private int numberedLines(String text) {
        return (int) text.lines().filter(line -> line.matches("\\d+:.*")).count();
    }
}
