# Codex collaboration log

## Part 4 - Reading the project

Context: this repository is my EECS3311 Stage 2 project, a Java "AI Code Review Agent" with a GUI and a CLI. For Stage 3 I must evaluate it with KUMA. The course's KUMA template is in course-demo/. First read course-demo/READ-ME-FIRST.txt, course-demo/java-example/README.md and the four .java files in course-demo/java-example/src/main/java/.

Do NOT change any files in this step. Never open, print or search any .env file or any file that may contain keys; I keep my keys outside this folder on purpose, and you can describe configuration from the code and .env.example. Read my project and explain, in plain language a beginner can follow:

1. The real entry point (main class) and how it chooses GUI or CLI.
2. Which class is "the agent" for text questions, and how one question flows through it. I believe the right path for KUMA's text inputs is the natural-language assistant, AgentController.submitChat(...) calling ReviewAgent.chat(...). Confirm or correct this, and say what must be loaded before it can answer.
3. Where conversation state is kept, and whether it survives across several questions in one Java process.
4. How the model provider is configured: which environment variables, where .env is read, and what happens when no API key is set.
5. The build commands (Maven and ./build.sh), where the JAR ends up, and whether java -jar works on it today.
6. Run "mvn test" and report exactly how many tests ran, passed, failed and errored. If any fail, explain the cause, but do not fix anything yet.

End with a short list of risks for running this agent under the KUMA runner, which starts one Java process per Case, sends one JSON line per input on stdin, expects exactly one JSON line back on stdout per input, and gives up after 120 seconds per input.

You approved codex to run mvn test this time
I read the four course-template Java files and both course README files. I did not open .env or any file containing keys, and made no source edits.

## 1. Entry point and GUI/CLI choice

The application’s entry point is com.eecs3311.codereview.app.Main, in Main.java. With no arguments it launches the GUI. --cli selects the interactive CLI; --command also selects CLI mode and runs one command. If the machine has no display, GUI mode falls back to the CLI.

Both interfaces use AgentController, so they share the same underlying operations.

## 2. Which class answers text questions

Your proposed path is correct: the natural-language assistant is Feature F10, and the call goes through AgentController.submitChat(...) to ReviewAgent.chat(...). ReviewAgent is the class that builds the assistant’s prompt and manages its conversation; LLMClient sends that conversation to the configured model.

For codebase questions, import a repository first. Importing calls ReviewAgent.onRepositoryImported(), which loads the repository’s rules, builds a search index, and attaches its saved review memory. Chat uses that index to retrieve relevant code snippets. Without an imported repository, chat can still send a question to the model, but it has no indexed repository context to retrieve.

The model configuration must also be available when the LLM client is first initialized. The provider is chosen then; changing configuration later requires the CLI’s reload command or a new process.

## 3. Conversation state

The conversation is an in-memory List<ChatMessage> held by each ReviewAgent. It starts with a system instruction; each chat adds the user’s question and the assistant’s answer. The list is trimmed to retain at most six exchanges plus the system instruction.

So, yes: if one AgentController and its ReviewAgent handle several questions in the same Java process, the assistant retains recent conversation context across those questions. That conversation is not persisted to disk. Repository review decisions have separate long-term memory under .agent-memory/memory.json; that is not the chat transcript.

## 4. Model configuration and missing keys

AppConfig.java reads .env from the process’s current working directory, then ~/.ai-code-review-agent.env, then config.local.json. For each setting, JVM system properties take precedence, then operating-system environment variables, then loaded files. .env.example documents the settings without containing a real key.

The main settings are LLM_PROVIDER, LLM_API_KEY, LLM_BASE_URL, LLM_MODEL, LLM_TIMEOUT_SECONDS, LLM_MAX_RETRIES, LLM_TEMPERATURE, LLM_MAX_TOKENS, LLM_CACHE_ENABLED, LLM_VERBOSE, LLM_REQUESTS_PER_MINUTE, LLM_TOKENS_PER_MINUTE, and AGENT_MAX_STEPS. The provider factory defaults to Groq. The example also mentions TEST_FRAMEWORK, but it is not among AppConfig’s named constants.

When a provider needs a key and none is configured, the factory selects the built-in offline MockProvider; the app can still start, but its answers use the offline analyzer rather than a hosted model. Ollama is configured as not requiring a key. An unknown provider without a usable base URL also falls back to offline mode.

## 5. Build commands and JAR

With Maven, run mvn clean package. The JAR is target/ai-code-review-agent.jar; the Maven manifest names Main as its entry point, and the project declares no runtime dependencies. java -jar target/ai-code-review-agent.jar works for launching the regular app, assuming it has been built.

./build.sh compiles classes into target/classes; it does not create a JAR. Its --check option also runs the project’s separate verification harness. The Maven JAR is executable, but its entry point launches the GUI or CLI, not the KUMA session protocol.

## 6. mvn test results

The first attempt could not create Maven’s cache outside the project directory. After allowing Maven to use its normal cache, the test suite ran:

- 103 tests run
- 102 passed
- 0 failed
- 1 errored

The error is ExporterAndDiffTest.exportingToAnImpossiblePathReportsAReadableError. It constructs a Path containing a NUL character; Java rejects that in Path.of(...) with InvalidPathException before the test reaches the exporter code it intends to exercise.

## KUMA runner risks

The course template expects a dedicated entry point such as java -jar my-agent.jar --eval-session: one Java process per Case, reading JSON lines until EOF and writing exactly one JSON response line per input.

- The current Main does not implement that protocol. It launches an interactive UI or CLI, so it will not reliably return one JSON line per input.
- KUMA’s multiple inputs in one Case need a shared agent instance. The project can retain chat state this way, but the current application has no KUMA input loop that keeps the controller alive across those inputs.
- CLI messages, status output, and prompts are not a JSON-only stdout protocol. A KUMA entry point must keep diagnostics off stdout.
- A full import and index build may add time before answering. Model calls use a 60-second default timeout and can retry; total time, including retries and retrieval, needs to fit KUMA’s 120-second per-input limit.
- The project currently has no KUMA-specific OTLP trace handling. The course template expects per-input trace settings and an accurate export-status response; the existing JAR does not provide that.

I checked the test count, the entry point and the conversation path against the code; all were correct.

## Part 5 - Bundled example

Now run the course's bundled calculator example to prove my Docker and Maven setup works, exactly as course-demo/READ-ME-FIRST.txt section 1 says for macOS/Linux Bash, working inside course-demo/. Two changes: create course-demo/results-preflight and mount it instead of results, so my official evaluation evidence stays separate later; and tag every image java-agent-eval:course (course-demo/java-example/README.md calls the same image java-agent-eval:auto, but my later steps expect :course). Do not modify any template file. Show me the final lines of the output and tell me whether it passed.

Then do what course-demo/java-example/README.md section 1 describes: open the saved step-0000.json under results-preflight/.kuma/runs/ and tell me the model span's instrumentation scope, whether model input and output are present, how many model and tool observations each step reported, and which capture notes and trace reasons appeared. Finally do its section 2: repeat the preflight once with -e EVAL_CAPTURE_TOOL_GAPS=1 added to the docker run command, and tell me what changed in the tool observations.

You approved codex to always run commands that start with mvn -f java-example/pom.xml
You approved codex to always run commands that start with docker build
You approved codex to always run commands that start with docker run --rm -e PREFLIGHT_MOCK_MODEL -e PREFLIGHT_EXPECTED --mount "type=b...
You approved codex to run export PREFLIGHT_MOCK_MODEL=1 ... this time
You approved codex to run export PREFLIGHT_MOCK_MODEL=1 ... this time
The calculator preflight passed: Preflight: execution PASS; 2 Inputs in one Java session.

I built and ran java-agent-eval:course from course-demo/, mounting output to results-preflight/. The Maven build and Docker image build succeeded. The first container attempt lacked the required local mock environment variables, so it failed before the preflight; rerunning with the course’s PREFLIGHT_MOCK_MODEL=1 and expected results completed successfully.

From the saved first run’s step-0000.json:

- Model instrumentation scope: io.opentelemetry.openai-java-1.1, version 2.34.0-alpha.
- Model input and output: both present.
- Each input reported 1 model observation and 0 tool observations.
- Capture notes: executed-tool arguments/result are missing; the evidence is also marked partial.
- Trace reason: trace_attribute_not_allowlisted.

With EVAL_CAPTURE_TOOL_GAPS=1, the second preflight also passed both inputs. Each input then reported 1 model and 1 tool observation. The tool span contains the multiplication arguments and result. The missing-tool capture note disappeared; the partial-evidence note and trace_attribute_not_allowlisted reason remained.

The two runs’ evidence is saved separately under course-demo/results-preflight/.kuma/runs/. No template files were edited.

I checked that it passed with 2 inputs, that the model span had input and output present, and that the tool gap run added one tool observation.
