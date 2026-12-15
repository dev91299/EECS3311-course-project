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
    private static final Pattern JAVA_ASSIGNMENT = Pattern.compile(
            "\\b[A-Za-z_$][A-Za-z0-9_$]*" + SECRET_NAME
                    + "[A-Za-z0-9_$]*\\s*=\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern KUMA_CREDENTIAL = Pattern.compile(
            "(?<![\\w])((?:[A-Za-z][A-Za-z0-9_.-]*[_.-])?"
                    + "(?:api[_-]?key|(?:access|auth|refresh|session)[_-]?token|token|"
                    + "client[_-]secret|secret[_-]access[_-]key|private[_-]key|"
                    + "credentials?|password|passwd|secret|auth(?:orization)?|"
                    + "(?:set[_-]?)?cookie)[\"']?\\s*+[:=]\\s*+(?:\\*\\*\\s*+)?)"
                    + "((?:<[^<>\\r\\n]{1,128}>|\"(?:\\\\.|[^\"\\\\\\r\\n])*+\"|"
                    + "'(?:\\\\.|[^'\\\\\\r\\n])*+'|\\$\\{[^\\s,;]*+|[^\\s,;}])++)",
            Pattern.CASE_INSENSITIVE);
    private static final int FLEXIBLE_CASE_FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String DASHES = "-\u2010\u2011\u2012\u2013\u2014\u2015\u2212\ufe63\uff0d";
    private static final String ZERO_WIDTH = "\u200b\u200c\u200d\u2060\ufeff";

    private final List<Pattern> learnedPatterns;

    private SecretMasker(List<String> learnedValues) {
        this.learnedPatterns = compileLearnedPatterns(learnedValues);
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
        String learnedMasked = answer;
        boolean learnedGlobally = true;
        try {
            for (Pattern learnedPattern : learnedPatterns) {
                learnedMasked = learnedPattern.matcher(learnedMasked).replaceAll("[REDACTED]");
            }
        } catch (StackOverflowError | RuntimeException unsafeText) {
            learnedMasked = answer;
            learnedGlobally = false;
        }

        StringBuffer result = new StringBuffer();
        int start = 0;
        while (start < learnedMasked.length()) {
            int newline = learnedMasked.indexOf('\n', start);
            int end = newline < 0 ? learnedMasked.length() : newline;
            String line = learnedMasked.substring(start, end);
            try {
                if (!learnedGlobally) {
                    for (Pattern learnedPattern : learnedPatterns) {
                        line = learnedPattern.matcher(line).replaceAll("[REDACTED]");
                    }
                }
                result.append(maskCredentialAssignments(line));
            } catch (StackOverflowError | RuntimeException unsafeLine) {
                result.append("[REDACTED]");
            }
            if (newline >= 0) {
                result.append('\n');
                start = newline + 1;
            } else {
                start = answer.length();
            }
        }
        return result.toString();
    }

    private String maskCredentialAssignments(String line) {
        Matcher matcher = KUMA_CREDENTIAL.matcher(line);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            String value = matcher.group(2);
            String replacement = isAlreadyRedacted(value) ? value : "[REDACTED]";
            matcher.appendReplacement(result, Matcher.quoteReplacement(
                    matcher.group(1) + replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static List<Pattern> compileLearnedPatterns(List<String> learnedValues) {
        List<String> values = new ArrayList<>(learnedValues);
        values.sort(Comparator.comparingInt(String::length).reversed());
        List<Pattern> patterns = new ArrayList<>();
        for (String value : values) {
            patterns.add(Pattern.compile(flexibleLiteral(value), FLEXIBLE_CASE_FLAGS));
        }

        List<String> segments = new ArrayList<>();
        for (String value : values) {
            StringBuilder normalized = new StringBuilder(value.length());
            value.codePoints().forEach(codePoint -> normalized.appendCodePoint(
                    isDash(codePoint) ? '-' : codePoint));
            for (String segment : normalized.toString().split("[-_.]+")) {
                int length = segment.codePointCount(0, segment.length());
                if (length >= 6 && segment.codePoints().allMatch(Character::isLetterOrDigit)
                        && !segments.contains(segment)) {
                    segments.add(segment);
                }
            }
        }
        segments.sort(Comparator.comparingInt(String::length).reversed());
        for (String segment : segments) {
            String regex = "(?<![\\p{L}\\p{N}])" + flexibleLiteral(segment)
                    + "(?![\\p{L}\\p{N}])";
            patterns.add(Pattern.compile(regex, FLEXIBLE_CASE_FLAGS));
        }
        return List.copyOf(patterns);
    }

    private static String flexibleLiteral(String value) {
        StringBuilder regex = new StringBuilder();
        int[] characters = value.codePoints().toArray();
        for (int i = 0; i < characters.length; i++) {
            int codePoint = characters[i];
            if (isDash(codePoint)) {
                regex.append("[\\-");
                for (int dash : DASHES.codePoints().toArray()) {
                    if (dash != '-') {
                        regex.append("\\u").append(String.format("%04X", dash));
                    }
                }
                regex.append(']');
            } else {
                regex.append(Pattern.quote(new String(Character.toChars(codePoint))));
            }
            if (i + 1 < characters.length) {
                regex.append("[\\u200B\\u200C\\u200D\\u2060\\uFEFF]*");
            }
        }
        return regex.toString();
    }

    private static boolean isDash(int codePoint) {
        return DASHES.codePoints().anyMatch(dash -> dash == codePoint);
    }

    private static boolean isAlreadyRedacted(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isSurroundingMarker(value.charAt(start))) {
            start++;
        }
        while (end > start && isSurroundingMarker(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end).trim().equals("[REDACTED]");
    }

    private static boolean isSurroundingMarker(char character) {
        return character == '\'' || character == '"' || character == '`' || character == '*';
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
