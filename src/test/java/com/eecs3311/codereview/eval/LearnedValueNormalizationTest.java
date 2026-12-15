package com.eecs3311.codereview.eval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LearnedValueNormalizationTest {

    private static final String LEARNED_VALUE = "m0ck-Alpha9-LongestSegment";

    @Test
    void masksDashVariantsCaseVariantsAndStandaloneLongSegments(@TempDir Path repository)
            throws Exception {
        Files.writeString(repository.resolve("Credentials.java"),
                "class Credentials { String API_TOKEN = \"" + LEARNED_VALUE + "\"; }");
        SecretMasker masker = SecretMasker.fromRepository(repository);

        assertEquals("[REDACTED]", masker.mask(LEARNED_VALUE.replace("-", "\u2011")));
        assertEquals("[REDACTED]", masker.mask(LEARNED_VALUE.replace("-", "\u2013")));
        assertEquals("[REDACTED]", masker.mask(LEARNED_VALUE.toUpperCase(Locale.ROOT)));
        assertEquals("Found [REDACTED] in the output.",
                masker.mask("Found LongestSegment in the output."));
        assertEquals("[REDACTED]",
                masker.mask("m0ck\u200B-Alpha9-LongestSegment"));
    }

    @Test
    void leavesOrdinaryWordsUnchanged(@TempDir Path repository) throws Exception {
        Files.writeString(repository.resolve("Credentials.java"),
                "class Credentials { String API_TOKEN = \"m0ck-Alpha9-LongestSegment\"; }");
        SecretMasker masker = SecretMasker.fromRepository(repository);

        assertEquals("admin password", masker.mask("admin password"));
    }
}
