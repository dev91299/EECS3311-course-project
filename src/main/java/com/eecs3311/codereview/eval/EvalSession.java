package com.eecs3311.codereview.eval;

import com.eecs3311.codereview.app.AgentController;
import com.eecs3311.codereview.app.AppConfig;
import com.eecs3311.codereview.json.Json;
import com.eecs3311.codereview.llm.LLMClient;
import com.eecs3311.codereview.llm.LLMException;
import com.eecs3311.codereview.telemetry.AgentTelemetryHook;
import com.eecs3311.codereview.telemetry.TelemetryHooks;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Persistent JSON-lines entry point used by the KUMA Java runner. */
public final class EvalSession {

    private static final long ANSWER_TIMEOUT_SECONDS = 100;

    private EvalSession() {
    }

    /** Starts one controller and repository session, then serves inputs until EOF. */
    public static int run(PrintStream protocolOut) {
        setDefaultModelTimeout();
        String repository = chooseRepository();
        try {
            SecretMasker masker = SecretMasker.fromRepository(Paths.get(repository));
            AgentController controller = new AgentController();
            controller.handleImport(repository, false);

            String provider = LLMClient.getInstance().describeProvider();
            System.err.println("KUMA eval session: repository="
                    + Paths.get(repository).toAbsolutePath().normalize()
                    + ", model chain=" + provider);

            if (controller.isOfflineMode()
                    && !"mock".equals(AppConfig.get(AppConfig.KEY_PROVIDER, "groq"))) {
                System.err.println("KUMA evaluation stopped: the configured model is unavailable; "
                        + "offline analysis is disabled. Configure a model, or set "
                        + "LLM_PROVIDER=mock for an explicit mock run.");
                return 3;
            }

            return processLines(System.in, protocolOut,
                    (question, request) -> answerInput(controller, request, masker), masker::mask);
        } catch (Exception error) {
            System.err.println("KUMA evaluation session could not start: " + error.getMessage());
            return 1;
        }
    }

    /**
     * Handles one UTF-8 JSON request per nonblank line using one worker for the whole Case.
     * This overload is suitable for tests that do not need repository-based masking.
     */
    public static int processLines(InputStream input, PrintStream output, Answerer answerer) {
        return processLines(input, output, answerer, answer -> answer);
    }

    /** Testable protocol loop; the masker is applied to every answer before serialization. */
    public static int processLines(InputStream input, PrintStream output, Answerer answerer,
                                   java.util.function.UnaryOperator<String> masker) {
        ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "kuma-agent-worker");
            thread.setDaemon(false);
            return thread;
        });
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }

                Map<String, Object> request;
                try {
                    Object parsed = Json.parseStrict(line);
                    if (!(parsed instanceof Map)) {
                        throw new IllegalArgumentException("JSON line must be an object");
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> object = (Map<String, Object>) parsed;
                    if (!object.containsKey("id") || object.get("id") == null) {
                        throw new IllegalArgumentException("JSON object has no id");
                    }
                    if (!(object.get("input") instanceof String)) {
                        throw new IllegalArgumentException("JSON object input must be a string");
                    }
                    request = object;
                } catch (RuntimeException invalid) {
                    System.err.println("Invalid evaluation input: " + invalid.getMessage());
                    return 1;
                }

                String question = (String) request.get("input");
                String answer;
                Future<AnswerResult> pending = worker.submit(() -> answerer.answer(question, request));
                AnswerResult result;
                try {
                    result = pending.get(ANSWER_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    answer = result.output();
                } catch (TimeoutException timeout) {
                    pending.cancel(true);
                    answer = "The model service did not respond in time.";
                    result = AnswerResult.notExported(answer);
                } catch (ExecutionException failed) {
                    Throwable cause = failed.getCause();
                    if (cause instanceof LLMException) {
                        answer = "The model service could not answer this question: "
                                + ((LLMException) cause).getUserMessage();
                        result = AnswerResult.notExported(answer);
                    } else if (cause instanceof Error) {
                        cause.printStackTrace(System.err);
                        return 1;
                    } else {
                        if (cause != null) {
                            cause.printStackTrace(System.err);
                        } else {
                            failed.printStackTrace(System.err);
                        }
                        return 1;
                    }
                } catch (InterruptedException interrupted) {
                    pending.cancel(true);
                    Thread.currentThread().interrupt();
                    System.err.println("KUMA evaluation session was interrupted.");
                    return 1;
                } catch (CancellationException cancelled) {
                    answer = "The model service did not respond in time.";
                    result = AnswerResult.notExported(answer);
                }

                Map<String, Object> response = new LinkedHashMap<>();
                response.put("id", request.get("id"));
                response.put("output", masker.apply(answer));
                response.put("telemetry_export_ok", result.telemetryExportOk());
                output.println(Json.stringify(response));
                output.flush();
                if (output.checkError()) {
                    System.err.println("KUMA response pipe closed.");
                    return 1;
                }
            }
            return 0;
        } catch (IOException inputError) {
            System.err.println("Could not read KUMA input: " + inputError.getMessage());
            return 1;
        } finally {
            worker.shutdownNow();
            try {
                if (!worker.awaitTermination(2, TimeUnit.SECONDS)) {
                    System.err.println("KUMA worker did not stop promptly after session end.");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static AnswerResult answerInput(AgentController controller,
                                            Map<String, Object> request,
                                            SecretMasker masker) throws LLMException {
        EvalTrace trace = null;
        try {
            Object rawSettings = request.get("otlp");
            if (rawSettings instanceof Map && !((Map<?, ?>) rawSettings).isEmpty()) {
                trace = EvalTrace.fromSettings(new JSONObject((Map<?, ?>) rawSettings));
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Invalid or unavailable trace settings must not prevent the real answer.
            trace = null;
        }

        TelemetryHooks.install(trace == null
                ? AgentTelemetryHook.NOOP
                : new OpenTelemetryAgentHook(trace.tracer(), masker));
        try {
            String answer;
            try {
                answer = controller.submitChat((String) request.get("input"), null);
            } catch (LLMException modelFailure) {
                answer = "The model service could not answer this question: "
                        + modelFailure.getUserMessage();
            }

            boolean exported = false;
            if (trace != null) {
                try {
                    trace.requireDelivered();
                    exported = true;
                } catch (RuntimeException | LinkageError ignored) {
                    // Keep the actual answer; report incomplete export to KUMA.
                }
            }
            return new AnswerResult(answer, exported);
        } finally {
            TelemetryHooks.clear();
            if (trace != null) {
                try {
                    trace.close();
                } catch (RuntimeException | LinkageError ignored) {
                    // Resource cleanup failure must not replace the answer.
                }
            }
        }
    }

    private static void setDefaultModelTimeout() {
        String property = System.getProperty(AppConfig.KEY_TIMEOUT);
        String environment = System.getenv(AppConfig.KEY_TIMEOUT);
        if ((property == null || property.isBlank())
                && (environment == null || environment.isBlank())) {
            System.setProperty(AppConfig.KEY_TIMEOUT, "40");
        }
    }

    private static String chooseRepository() {
        String configured = System.getenv("EVAL_REPO");
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        if (Files.isDirectory(Paths.get("demo-project"))) {
            return "demo-project";
        }
        return "samples/demo-project";
    }

    @FunctionalInterface
    public interface Answerer {
        AnswerResult answer(String question, Map<String, Object> request) throws Exception;
    }

    public static final class AnswerResult {
        private final String output;
        private final boolean telemetryExportOk;

        public AnswerResult(String output, boolean telemetryExportOk) {
            this.output = output == null ? "" : output;
            this.telemetryExportOk = telemetryExportOk;
        }

        public String output() {
            return output;
        }

        public boolean telemetryExportOk() {
            return telemetryExportOk;
        }

        public static AnswerResult notExported(String output) {
            return new AnswerResult(output, false);
        }
    }
}
