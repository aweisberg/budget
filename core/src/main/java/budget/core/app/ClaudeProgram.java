/*
 * Copyright 2026 Ariel Weisberg
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package budget.core.app;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks Claude by running the {@code claude} program (06 §6): with no tools, no MCP servers and no session
 * kept, on the model and at the effort it is given, in an empty folder of its own, the prompt on standard
 * input and the core's environment. The folder
 * and what the program was given and printed, which are kept in files beside it while it runs, are removed
 * when it ends. The program and whatever it started are stopped when it runs longer than the time limit it
 * is given with each run, and when the asking thread is interrupted.
 */
public final class ClaudeProgram implements Assistant {
    private static final List<String> FLAGS = List.of("-p", "--output-format", "json", "--tools", "",
            "--strict-mcp-config", "--no-session-persistence");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String program;
    private final With standard;

    /** {@code standard} is what a job is made with while nothing else was chosen. */
    public ClaudeProgram(String program, With standard) {
        this.program = program;
        this.standard = standard;
    }

    @Override
    public With standard() {
        return standard;
    }

    @Override
    public String ask(String system, String prompt, String schema, With with)
            throws AssistFailed, InterruptedException {
        Path folder;
        try {
            folder = Files.createTempDirectory("budget-claude-");
        } catch (IOException e) {
            throw new AssistFailed("A temporary folder for the program could not be made.", e.toString(), e);
        }
        try {
            return run(folder, system, prompt, schema, with);
        } finally {
            remove(folder);
        }
    }

    private String run(Path folder, String system, String prompt, String schema, With with)
            throws AssistFailed, InterruptedException {
        Path in = folder.resolve("in");
        Path out = folder.resolve("out");
        Path err = folder.resolve("err");
        List<String> command = new ArrayList<>();
        command.add(program);
        command.addAll(FLAGS);
        command.addAll(List.of("--json-schema", schema, "--system-prompt", system, "--model", with.model(),
                "--effort", with.effort()));
        Process process;
        try {
            Files.writeString(in, prompt, StandardCharsets.UTF_8);
            process = new ProcessBuilder(command).directory(Files.createDirectory(folder.resolve("empty")).toFile())
                    .redirectInput(in.toFile()).redirectOutput(out.toFile()).redirectError(err.toFile()).start();
        } catch (IOException e) {
            throw new AssistFailed("The program " + program + " could not be started.", e.toString(), e);
        }
        boolean ended;
        try {
            ended = process.waitFor(with.limit().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            stop(process);
            throw e;
        }
        if (!ended) {
            stop(process);
            long seconds = with.limit().toSeconds();
            throw new AssistFailed("The program did not answer within the time limit of " + seconds
                    + (seconds == 1 ? " second" : " seconds") + " and was stopped.",
                    printed("none: it was stopped", out, err));
        }
        String printed = printed(Integer.toString(process.exitValue()), out, err);
        if (process.exitValue() != 0) {
            throw new AssistFailed("The program ended with an error (exit status " + process.exitValue() + ").",
                    printed);
        }
        JsonNode result;
        try {
            result = JSON.readTree(read(out));
        } catch (JacksonException e) {
            throw new AssistFailed("The program printed something that is not the JSON object asked for.", printed);
        }
        if (result.path("is_error").asBoolean(false)) {
            List<String> said = Stream.of("subtype", "result").map(name -> result.path(name))
                    .filter(JsonNode::isString).map(JsonNode::stringValue).filter(word -> !word.isBlank()).toList();
            throw new AssistFailed("The program says it failed" + (said.isEmpty() ? "" : ": " + String.join(": ", said))
                    + ".", printed);
        }
        if (result.path("structured_output").isObject()) {
            return result.get("structured_output").toString();
        }
        throw new AssistFailed(result.isObject() ? "The program answered without a structured_output."
                : "The program printed something that is not the JSON object asked for.", printed);
    }

    /** Stops the program and everything it started, and waits until the program is gone. */
    private static void stop(Process process) {
        List<ProcessHandle> started = process.descendants().toList();
        process.destroyForcibly();
        started.forEach(ProcessHandle::destroyForcibly);
        boolean interrupted = Thread.interrupted();
        try {
            process.waitFor();
        } catch (InterruptedException e) {
            interrupted = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static String printed(String status, Path out, Path err) {
        return "exit status: " + status + "\n--- standard output ---\n" + read(out) + "\n--- standard error ---\n"
                + read(err);
    }

    private static String read(Path file) {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "(cannot be read: " + e + ")";
        }
    }

    private static void remove(Path folder) {
        try (Stream<Path> files = Files.walk(folder)) {
            files.sorted(Comparator.reverseOrder()).forEach(file -> {
                try {
                    Files.delete(file);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (IOException | UncheckedIOException e) {
            System.getLogger(ClaudeProgram.class.getName()).log(System.Logger.Level.WARNING,
                    "the temporary folder " + folder + " could not be removed", e);
        }
    }
}
