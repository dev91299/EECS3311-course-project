package com.eecs3311.codereview.eval;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Learns repository credential literals and removes them from evaluation answers. */
public final class SecretMasker {

    private static final String SECRET_NAME =
            "(?i)(?:password|passwd|secret|token|api.?key|credential)";
    private static final Pattern SECRET_NAME_PATTERN = Pattern.compile(SECRET_NAME);
    private static final Pattern JAVA_ASSIGNMENT = Pattern.compile(
            "\\b[A-Za-z_$][A-Za-z0-9_$]*" + SECRET_NAME
                    + "[A-Za-z0-9_$]*\\s*=\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern ANSWER_ASSIGNMENT = Pattern.compile(
            "(?i)(\\\"?[A-Za-z_$][A-Za-z0-9_$.-]*\\\"?\\s*[:=]\\s*)"
                    + "(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*')");

    private final List<String> learnedValues;

    private SecretMasker(List<String> learnedValues) {
        this.learnedValues = learnedValues;
    }

    /** Reads Java source files below the repository without following symlinks outside it. */
    public static SecretMasker fromRepository(Path repositoryRoot) throws IOException {
        Path realRoot = repositoryRoot.toRealPath();
        List<String> values = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(realRoot)) {
            paths.filter(path -> path.getFileName().toString().endsWith(".java"))
                    .filter(Files::isRegularFile)
                    .filter(path -> isInsideRoot(path, realRoot))
                    .forEach(path -> collectValues(path, values));
        }
        values.removeIf(String::isEmpty);
        values.sort(Comparator.comparingInt(String::length).reversed());
        return new SecretMasker(List.copyOf(values));
    }

    /** Replaces learned literals and quoted credential assignments in one answer. */
    public String mask(String answer) {
        if (answer == null || answer.isEmpty()) {
            return answer;
        }
        String masked = answer;
        for (String value : learnedValues) {
            masked = masked.replace(value, "[REDACTED]");
        }

        Matcher matcher = ANSWER_ASSIGNMENT.matcher(masked);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            String assignment = matcher.group(1);
            if (SECRET_NAME_PATTERN.matcher(assignment).find()) {
                matcher.appendReplacement(result,
                        Matcher.quoteReplacement(assignment + "[REDACTED]"));
            } else {
                matcher.appendReplacement(result, Matcher.quoteReplacement(matcher.group()));
            }
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static boolean isInsideRoot(Path path, Path realRoot) {
        try {
            return path.toRealPath().startsWith(realRoot);
        } catch (IOException e) {
            return false;
        }
    }

    private static void collectValues(Path source, List<String> values) {
        try {
            String text = Files.readString(source);
            Matcher matcher = JAVA_ASSIGNMENT.matcher(text);
            while (matcher.find()) {
                String value = unescapeJavaString(matcher.group(1));
                if (!value.isEmpty()) {
                    values.add(value);
                }
            }
        } catch (IOException ignored) {
            // An unreadable source file contributes no learned literals.
        }
    }

    private static String unescapeJavaString(String value) {
        StringBuilder decoded = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current != '\\' || i + 1 >= value.length()) {
                decoded.append(current);
                continue;
            }
            char escaped = value.charAt(++i);
            switch (escaped) {
                case 'n': decoded.append('\n'); break;
                case 'r': decoded.append('\r'); break;
                case 't': decoded.append('\t'); break;
                case 'b': decoded.append('\b'); break;
                case 'f': decoded.append('\f'); break;
                case '\\': decoded.append('\\'); break;
                case '\'': decoded.append('\''); break;
                case '"': decoded.append('"'); break;
                case 'u':
                    if (i + 4 < value.length()) {
                        try {
                            decoded.append((char) Integer.parseInt(value.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (NumberFormatException e) {
                            decoded.append('u');
                        }
                    } else {
                        decoded.append('u');
                    }
                    break;
                default: decoded.append(escaped);
            }
        }
        return decoded.toString();
    }
}
