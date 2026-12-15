package com.eecs3311.codereview;

import com.eecs3311.codereview.llm.decorator.UsageStats;
import com.eecs3311.codereview.model.FileNode;
import com.eecs3311.codereview.model.ReviewReport;
import com.eecs3311.codereview.model.Severity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EmptyTotalsTest {
    @Test
    void emptyReportHasZeroTotalStatusAndSeverityCounts() {
        ReviewReport report = new ReviewReport();
        assertEquals(0, report.getTotalIssues());
        assertEquals(0, report.aggregateItems().get("total"));
        assertEquals(0, report.aggregateItems().get("pending"));
        assertEquals(0, report.aggregateItems().get("accepted"));
        assertEquals(0, report.aggregateItems().get("rejected"));
        for (Severity severity : Severity.values())
            assertEquals(0, report.aggregateItems().get(severity.getLabel()));
    }

    @Test
    void emptyUsageAndDirectoryHaveZeroSafeTotals() {
        UsageStats usage = new UsageStats();
        assertEquals(0, usage.getAverageLatencyMillis());
        assertEquals(0.0, usage.estimateCostUsd(2.0, 3.0));
        FileNode directory = FileNode.directory("empty", "/empty");
        assertEquals(0, directory.getTotalFiles());
        assertEquals(1, directory.getTotalDirectories());
        assertEquals(0, directory.getTotalSizeBytes());
    }
}
