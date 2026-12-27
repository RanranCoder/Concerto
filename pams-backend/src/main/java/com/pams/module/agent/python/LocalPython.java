package com.pams.module.agent.python;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** One isolated interpreter per standalone operation. Inputs stay local and are sent only over stdin. */
public final class LocalPython implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SCRIPT = script("/agent/local_runtime.py");
    private static final String KNOWLEDGE = script("/agent/knowledge_core.py");
    private final Process process;
    private final BufferedReader output;
    private final BufferedWriter input;

    private static String script(String resourcePath) {
        try (var resource = LocalPython.class.getResourceAsStream(resourcePath)) {
            if (resource == null) throw new IllegalStateException("缺少 Python 编排模块");
            // Keep the Windows command line free of nested double quotes and newlines.
            // Only the packaged resource goes into -c. Request data always travels over stdin.
            return "exec(__import__('base64').b64decode('"
                    + java.util.Base64.getEncoder().encodeToString(resource.readAllBytes()) + "'))";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final String POLICY = script("/agent/inference_policy.py");

    // Only stateless policy calls share processes. Stateful turns always own their interpreter.
    private static final BlockingQueue<LocalPython> IDLE = new ArrayBlockingQueue<>(4);

    public static JsonNode decide(String operation, java.util.Map<String, ?> facts) {
        var request = new java.util.LinkedHashMap<String, Object>(facts);
        request.put("operation", operation);
        var runtime = IDLE.poll();
        if (runtime == null) runtime = new LocalPython(POLICY);
        boolean complete = false;
        try {
            var result = runtime.exchange(request);
            complete = true;
            return result;
        } finally {
            if (!complete || !IDLE.offer(runtime)) runtime.close();
        }
    }

    public LocalPython() {
        this(SCRIPT);
    }

    public static LocalPython knowledge() {
        return new LocalPython(KNOWLEDGE);
    }

    private LocalPython(String script) {
        var binary = System.getProperty("os.name").startsWith("Windows") ? "python" : "python3";
        var builder = new ProcessBuilder(System.getenv().getOrDefault("PAMS_AGENT_PYTHON_BIN", binary),
                "-I", "-S", "-X", "utf8", "-c", script);
        builder.environment().keySet().removeIf(key -> !key.equalsIgnoreCase("SystemRoot")
                && !key.equalsIgnoreCase("PATH"));
        try {
            process = builder.start();
            output = process.inputReader(StandardCharsets.UTF_8);
            input = process.outputWriter(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("无法启动 Python，请检查 PAMS_AGENT_PYTHON_BIN", e);
        }
    }

    public JsonNode exchange(Object value) {
        var response = new FutureTask<JsonNode>(() -> {
            input.write(JSON.writeValueAsString(value));
            input.newLine();
            input.flush();
            String line = output.readLine();
            if (line == null) throw new EOFException("Python 编排中断");
            return JSON.readTree(line);
        });
        Thread.startVirtualThread(response);
        try {
            return response.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Python 编排失败", e);
        }
    }

    @Override public void close() {
        process.destroyForcibly();
        try {
            input.close();
            output.close();
        } catch (IOException ignored) {
            // The child may already have closed its pipes.
        }
    }
}
