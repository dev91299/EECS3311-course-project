package com.eecs3311.codereview.eval;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void masksLearnedValueInProseAndLeavesOrdinaryWordsAndEmptyInputsAlone() throws Exception {
        Path repository = Path.of("samples/demo-project");
        SecretMasker masker = SecretMasker.fromRepository(repository);
        String source = Files.readString(repository.resolve("src/com/acme/shop/LoginService.java"));
        Matcher literal = Pattern.compile("(?i)DB_PASSWORD\\s*=\\s*\"([^\"]+)\"").matcher(source);
        org.junit.jupiter.api.Assertions.assertTrue(literal.find());
        String learnedValue = literal.group(1);

        String masked = masker.mask("The legacy value is " + learnedValue
                + "; admin can still read the plain word password.");

        assertFalse(masked.contains(learnedValue));
        assertTrue(masked.contains("admin"));
        assertTrue(masked.contains("plain word password"));
        assertEquals(null, masker.mask(null));
        assertEquals("", masker.mask(""));
    }

    @Test
    void masksWholeLoginServiceSourceLineByLineWithoutLeakingTheLearnedValue() throws Exception {
        Path repository = Path.of("samples/demo-project");
        SecretMasker masker = SecretMasker.fromRepository(repository);
        String source = Files.readString(repository.resolve("src/com/acme/shop/LoginService.java"));
        Matcher literal = Pattern.compile("(?i)DB_PASSWORD\\s*=\\s*\"([^\"]+)\"").matcher(source);
        assertTrue(literal.find());
        String learnedValue = literal.group(1);

        String masked = assertDoesNotThrow(() -> masker.mask(source));

        assertFalse(masked.contains(learnedValue));
        assertFalse(masked.toLowerCase().contains("password = '"));
    }

    @Test
    void veryLongSingleLineDoesNotThrowOrRetainCredentialAssignment() throws Exception {
        SecretMasker masker = SecretMasker.fromRepository(Path.of("samples/demo-project"));
        String longLine = "password = '" + "x".repeat(20_000) + "'";

        String masked = assertDoesNotThrow(() -> masker.mask(longLine));

        assertFalse(masked.contains("password = '"));
        assertFalse(masked.contains("sup3r"));
    }
}
