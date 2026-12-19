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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@link ClaudeProgram} with a shell script in the program's place, which is never the real one. */
class ClaudeProgramTest {
    private static final Duration LONG = Duration.ofSeconds(60);
    private static final String ANSWER = "{\"rules\":[],\"once\":[],\"notes\":\"Nothing to suggest.\"}";

    @TempDir
    Path folder;

    /** A program that does this, with {@code $here} the folder it is in. */
    private String program(String script) throws IOException {
        Path file = folder.resolve("stand-in");
        Files.writeString(file, "#!/bin/sh\nhere=\"$(dirname \"$0\")\"\n" + script + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwx------"));
        return file.toString();
    }

    private String kept(String name) throws IOException {
        return Files.readString(folder.resolve(name));
    }

    /** What each run here is made with, which is not what the program is for a run that chooses nothing. */
    private static final Assistant.With WITH = new Assistant.With("a-model", "an-effort", LONG, 100);

    private static ClaudeProgram claude(String program) {
        return new ClaudeProgram(program, new Assistant.With("another-model", "another-effort", LONG, 100));
    }

    @Test
    void theProgramGetsTheFlagsThePromptOnStandardInputAndAnEmptyFolderThatIsRemoved() throws Exception {
        String program = program("""
                for a in "$@"; do printf '%s\\n' "$a"; done > "$here/args"
                cat > "$here/stdin"
                pwd > "$here/cwd"
                ls -A > "$here/listing"
                printf '%s' "$HOME" > "$here/home"
                printf '%s' '{"type": "result", "is_error": false, "result": "", "structured_output": ANSWER}'
                """.replace("ANSWER", ANSWER));

        String answer = claude(program).ask("the system prompt", "the prompt\nof two lines\n",
                "{\"type\":\"object\"}", WITH);

        assertEquals(ANSWER, answer);
        assertEquals(List.of("-p", "--output-format", "json", "--tools", "", "--strict-mcp-config",
                "--no-session-persistence", "--json-schema", "{\"type\":\"object\"}", "--system-prompt",
                "the system prompt", "--model", "a-model", "--effort", "an-effort"), kept("args").lines().toList());
        assertEquals("the prompt\nof two lines\n", kept("stdin"));
        assertEquals("", kept("listing"));
        assertEquals(System.getenv("HOME"), kept("home"));
        Path worked = Path.of(kept("cwd").strip());
        assertFalse(Files.exists(worked.getParent()), "nothing of the run is left");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            echo '{"is_error": true, "subtype": "error_during_execution", "result": "Not signed in"}' \
            | The program says it failed: error_during_execution: Not signed in. | Not signed in
            echo '{"is_error": true}'      | The program says it failed.                         | is_error
            echo words; echo boom >&2; exit 3 | The program ended with an error (exit status 3). | boom
            echo 'not json' | The program printed something that is not the JSON object asked for. | not json
            echo '[1]'      | The program printed something that is not the JSON object asked for. | [1]
            echo '{"result": "Hello"}'     | The program answered without a structured_output.   | Hello
            echo '{"structured_output": "x"}' | The program answered without a structured_output. | "x"
            """)
    void aRunThatGivesNoAnswerFailsWithWhyAndWithWhatWasPrinted(String script, String why, String printed)
            throws IOException {
        ClaudeProgram claude = claude(program(script));
        AssistFailed failed = assertThrows(AssistFailed.class, () -> claude.ask("s", "p", "{}", WITH));
        assertEquals(why, failed.getMessage());
        assertTrue(failed.detail().startsWith("exit status: " + (script.contains("exit 3") ? 3 : 0) + "\n"),
                failed.detail());
        assertTrue(failed.detail().contains(printed), failed.detail());
    }

    @Test
    void aProgramThatIsNotThereCannotBeStarted() {
        String missing = folder.resolve("no-such-program").toString();
        AssistFailed failed = assertThrows(AssistFailed.class,
                () -> claude(missing).ask("s", "p", "{}", WITH));
        assertEquals("The program " + missing + " could not be started.", failed.getMessage());
        assertInstanceOf(IOException.class, failed.getCause());
    }

    /** A program that starts another, says in the pipe {@code ready} who they are and where, and waits. */
    private String waiting() throws IOException, InterruptedException {
        assertEquals(0, new ProcessBuilder("mkfifo", folder.resolve("ready").toString()).start().waitFor());
        return program("""
                sleep 600 &
                echo "$$ $! $(pwd)" > "$here/ready"
                wait
                """);
    }

    /** The program, the one it started and the folder it ran in, once it says so. */
    private String[] started() throws IOException {
        return Files.readString(folder.resolve("ready")).strip().split(" ", 3);
    }

    private static void assertStopped(String[] started) {
        for (String pid : List.of(started[0], started[1])) {
            assertFalse(ProcessHandle.of(Long.parseLong(pid)).map(ProcessHandle::isAlive).orElse(false), pid);
        }
        assertFalse(Files.exists(Path.of(started[2]).getParent()), "nothing of the run is left");
    }

    @Test
    void interruptingTheAskingStopsTheProgramAndWhatItStarted() throws Exception {
        ClaudeProgram claude = claude(waiting());
        AtomicReference<Exception> thrown = new AtomicReference<>();
        Thread asking = Thread.ofPlatform().start(() -> {
            try {
                claude.ask("s", "p", "{}", WITH);
            } catch (AssistFailed | InterruptedException e) {
                thrown.set(e);
            }
        });
        String[] started = started();

        asking.interrupt();
        asking.join();

        assertInstanceOf(InterruptedException.class, thrown.get());
        assertStopped(started);
    }

    @Test
    void aProgramThatOutlivesTheTimeLimitOfItsRunIsStoppedWithWhatItStarted() throws Exception {
        // The limit is the run's own, not the one of a run that chooses nothing, and the failure names it.
        ClaudeProgram claude = claude(waiting());
        Assistant.With briefly = new Assistant.With(WITH.model(), WITH.effort(), Duration.ofSeconds(1), WITH.most());
        AtomicReference<String[]> started = new AtomicReference<>();
        Thread reading = Thread.ofPlatform().daemon().start(() -> {
            try {
                started.set(started());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });

        AssistFailed failed = assertThrows(AssistFailed.class, () -> claude.ask("s", "p", "{}", briefly));
        assertTrue(reading.join(LONG), "the program was stopped before it could say that it had started");

        assertEquals("The program did not answer within the time limit of 1 second and was stopped.",
                failed.getMessage());
        assertTrue(failed.detail().startsWith("exit status: none: it was stopped\n"), failed.detail());
        assertStopped(started.get());
    }
}
