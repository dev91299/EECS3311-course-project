package com.eecs3311.codereview.eval;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class SecretMaskerRuleTest {

    @Test
    void masksSensitiveAssignmentsInDemoSourceWithoutLeakingTheLiteral() throws Exception {
        Path repository = Path.of("samples/demo-project");
        SecretMasker masker = SecretMasker.fromRepository(repository);
        String source = Files.readString(
                repository.resolve("src/com/acme/shop/LoginService.java"));

        String masked = masker.mask(source);

        assertFalse(masked.toLowerCase().contains("password = '"));
        assertFalse(masked.contains("sup3r"));
    }

    @Test
    void masksKumaSensitiveLabelValuesAndPreservesAlreadyRedactedValues() throws Exception {
        SecretMasker masker = SecretMasker.fromRepository(Path.of("samples/demo-project"));

        assertEquals("AND password = [REDACTED]",
                masker.mask("AND password = ?"));
        assertEquals("DB_PASSWORD = [REDACTED]",
                masker.mask("DB_PASSWORD = [REDACTED]"));
        assertEquals("ps.setString(2, password);",
                masker.mask("ps.setString(2, password);"));
    }
}
