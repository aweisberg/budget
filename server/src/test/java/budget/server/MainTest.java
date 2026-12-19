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

package budget.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class MainTest {
    private static final Path USER = Path.of("/invented/user");

    @Test
    void homeComesFromTheFlagThenTheEnvironmentThenTheDefault() throws Exception {
        Map<String, String> env = Map.of("BUDGET_HOME", "/invented/env-home");
        assertEquals(new Main.Options(Path.of("/invented/flag"), null),
                Main.parse(List.of("--home", "/invented/flag"), env, USER));
        assertEquals(new Main.Options(Path.of("/invented/env-home"), Path.of("/invented/pki")),
                Main.parse(List.of("--pki-dir", "/invented/pki"), env, USER));
        assertEquals(new Main.Options(USER.resolve("Budget"), null), Main.parse(List.of(), Map.of(), USER));
    }

    @Test
    void anUnknownOrIncompleteArgumentIsAUsageError() {
        for (List<String> args : List.of(List.of("--port", "1"), List.of("--home"), List.of("extra"),
                List.of("--version", "--home", "/invented/flag"))) {
            StartupException e = assertThrows(StartupException.class, () -> Main.parse(args, Map.of(), USER));
            assertEquals(Main.USAGE, e.getMessage());
        }
    }

    @Test
    void aRefusalIsSaidInItsSentenceWithItsCauseAndAnUnexpectedFailureAsItsWholeTrace() {
        IOException cause = new IOException("/invented/home/archive/2026-11: not permitted");

        assertEquals(List.of("budget-core: usage"), printed(new StartupException("usage"), 2));
        List<String> refused = printed(new StartupException("the home cannot be used", cause), 2);
        assertEquals(List.of("budget-core: the home cannot be used", cause.toString()), refused.subList(0, 2));
        assertTrue(refused.get(2).startsWith("\tat budget.server.MainTest."), refused.get(2));

        List<String> unexpected = printed(new IllegalStateException("cannot total 12.50", cause), 1);
        assertEquals("budget-core: java.lang.IllegalStateException: cannot total 12.50", unexpected.getFirst());
        assertTrue(unexpected.get(1).startsWith("\tat budget.server.MainTest."), unexpected.get(1));
        assertTrue(unexpected.contains("Caused by: " + cause), unexpected::toString);
    }

    /** What {@link Main#failed} prints, by line, once its exit code is the one expected. */
    private static List<String> printed(Exception e, int exit) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(exit, Main.failed(e, new PrintStream(out, true, StandardCharsets.UTF_8)));
        return out.toString(StandardCharsets.UTF_8).lines().toList();
    }

    @Test
    void timeoutsAreSetUnlessAlreadyGiven() {
        Properties props = new Properties();
        props.setProperty("sun.net.httpserver.maxRspTime", "5");
        Main.defaults(props);
        assertEquals("60", props.getProperty("sun.net.httpserver.maxReqTime"));
        assertEquals("5", props.getProperty("sun.net.httpserver.maxRspTime"));
    }
}
