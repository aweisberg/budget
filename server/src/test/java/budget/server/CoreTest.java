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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.classify.DefaultCategories;
import budget.core.store.Accounts;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.Stores;
import budget.core.view.Formatters;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The core is closed before the HTTP client: the JDK server's stop waits out its whole grace period when a client
 * closes a kept-alive connection just before it.
 */
class CoreTest {
    private static final String SAMPLE = "apple-card-csv/1-early.csv";

    @TempDir
    static Path tmp;

    @TempDir
    Path home;

    private static TestPki pki;
    private final Clock clock = Clock.fixed(Instant.now().truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
    private final LogCapture logs = new LogCapture();

    @BeforeAll
    static void issue() throws Exception {
        pki = new TestPki(tmp);
    }

    @BeforeEach
    void configure() throws Exception {
        TestHome.writeConfig(home);
    }

    @AfterEach
    void unhook() {
        logs.close();
    }

    private Core start(Clock at) throws Exception {
        return Core.start(home, pki.source(), at);
    }

    private static URI uri(Core core) {
        return URI.create("https://127.0.0.1:" + core.address().getPort() + RpcServer.PATH);
    }

    private static byte[] sample() throws Exception {
        return Files.readAllBytes(Path.of(System.getProperty("budget.repo.root", "."), "samples", SAMPLE));
    }

    private static String dashboard(HttpClient http, Core core) throws Exception {
        HttpResponse<String> home = TestPki.post(http, uri(core),
                TestPki.call("ui.home", "{\"client\":" + TestPki.CLIENT + "}"));
        assertEquals(200, home.statusCode());
        return home.body();
    }

    private static String upload(byte[] bytes) {
        return upload(bytes, "invented-upload.csv");
    }

    private static String upload(byte[] bytes, String name) {
        return TestPki.call("import.upload", "{\"values\":{\"files\":[{\"name\":\"" + name + "\",\"data_b64\":\""
                + Base64.getEncoder().encodeToString(bytes) + "\"}]},\"client\":" + TestPki.CLIENT + "}");
    }

    private long currentTxns() {
        return count("txn_current");
    }

    private long count(String table) {
        try (Db db = new Db(home.resolve(Core.DATABASE))) {
            return db.read(sql -> sql.one("SELECT COUNT(*) AS n FROM " + table, r -> r.lng("n")).orElseThrow());
        }
    }

    @Test
    void aClientCallsHelloHomeAndUploadsASample() throws Exception {
        try (HttpClient http = TestPki.http(pki.client()); Core core = start(clock)) {
            HttpResponse<String> hello = TestPki.post(http, uri(core), TestPki.call("system.hello", "{}"));
            assertEquals(200, hello.statusCode());
            assertTrue(hello.body().contains("\"core_version\":\"" + Core.VERSION + "\""), hello.body());

            String home = dashboard(http, core);
            assertTrue(home.contains("\"result\""), home);
            assertTrue(home.contains("Robinhood Gold Card"), home);
            assertFalse(home.contains("certificate"), home);

            HttpResponse<String> uploaded = TestPki.post(http, uri(core), upload(sample()));
            assertEquals(200, uploaded.statusCode());
            assertTrue(uploaded.body().contains("\"result\""), uploaded.body());
            assertFalse(core.certificate().soon(clock));
        }
        assertTrue(currentTxns() > 0);
        assertTrue(Files.exists(home.resolve(Core.DATABASE)));
    }

    @Test
    void logsOfAnUploadCarryNoNameDescriptionAmountOrFileContent() throws Exception {
        byte[] bytes = sample();
        String name = "Zqx-Invented-Statement-7731.csv";
        try (HttpClient http = TestPki.http(pki.client()); Core core = start(clock)) {
            assertEquals(200, TestPki.post(http, uri(core), upload(bytes, name)).statusCode());
            assertEquals(200, TestPki.post(http, uri(core), upload(bytes, name)).statusCode());
        }
        String text = String.join("\n", logs.lines());
        assertTrue(text.contains("method=import.upload status=200"), text);
        assertTrue(text.contains("cn=tui-laptop"), text);
        assertTrue(text.contains("archived sha256 "), text);
        assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("zqx"), "a log line carries the file name");
        assertCarriesNothingOf(bytes, text);
        assertFalse(text.contains(Base64.getEncoder().encodeToString(bytes).substring(0, 40)));
    }

    /** No field of the file's rows that is long enough to tell, but for its dates, is in {@code text}. */
    private static void assertCarriesNothingOf(byte[] bytes, String text) {
        String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\r?\n");
        List<String> fields = new ArrayList<>();
        for (String line : Arrays.copyOfRange(lines, 1, lines.length)) {
            for (String field : line.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)")) {
                String value = field.replace("\"", "").strip();
                if (value.length() >= 4 && !value.matches("\\d\\d/\\d\\d/\\d{4}")) {
                    fields.add(value);
                }
            }
        }
        assertTrue(fields.size() > 10, fields::toString);
        for (String value : fields) {
            assertFalse(text.contains(value), "a log line carries a value of the file");
        }
    }

    /** The home of a core that ran with the usual umask before the modes were set: 0755 and 0644 throughout. */
    @Test
    void aHomeLeftOpenToOtherAccountsIsClosedAtStart() throws Exception {
        try (HttpClient http = TestPki.http(pki.client()); Core core = start(clock)) {
            assertEquals(200, TestPki.post(http, uri(core), upload(sample())).statusCode());
        }
        Files.createDirectory(home.resolve("logs"));
        for (String path : TestHome.modes(home).keySet()) {
            Files.setPosixFilePermissions(home.resolve(path),
                    PosixFilePermissions.fromString(path.endsWith("/") ? "rwxr-xr-x" : "rw-r--r--"));
        }
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwxr-xr-x"));

        try (Core core = start(clock)) {
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(home)));
            Map<String, String> modes = TestHome.modes(home);
            assertEquals("rw-r--r--", modes.remove("core.yaml"), "the home's own mode closes what is not the core's");
            assertEquals(Set.of("logs/", Core.DATABASE, Core.DATABASE + "-wal", Core.DATABASE + "-shm"),
                    modes.keySet().stream().filter(path -> !path.startsWith("archive/")).collect(Collectors.toSet()));
            assertEquals(4, modes.size() - 4, "archive/, the month's folder, the file and its sidecar");
            modes.forEach((path, mode) -> assertEquals(path.endsWith("/") ? "rwx------"
                    : path.startsWith("archive/") ? "r--------" : "rw-------", mode));
        }
        try (Core core = start(clock)) {
            assertTrue(core.address().getPort() > 0);
        }
        assertEquals(List.of("closed to other accounts: 4 folders, 3 files"), logs.lines("closed to"));
    }

    /** Its own folders are always the core's to change, so the failure here is one it cannot look into. */
    @Test
    void aHomeThatCannotBeClosedToOtherAccountsStopsTheStartAndSaysWhatCouldNotBeChanged() throws Exception {
        Path month = Files.createDirectories(home.resolve("archive/2026-11"));
        Files.setPosixFilePermissions(month, PosixFilePermissions.fromString("---------"));
        try {
            StartupException e = assertThrows(StartupException.class, () -> start(clock));
            assertEquals("the home folder " + home + " cannot be closed to other accounts (java.nio.file."
                    + "AccessDeniedException: " + month + "): every file and folder in it must belong to the account "
                    + "the core runs as", e.getMessage());
            assertInstanceOf(AccessDeniedException.class, e.getCause());
            assertFalse(Files.exists(home.resolve(Core.DATABASE)));
        } finally {
            Files.setPosixFilePermissions(month, PosixFilePermissions.fromString("rwx------"));
        }
    }

    private static String confirmed(String method) {
        return TestPki.call(method, "{\"values\":{},\"client\":" + TestPki.CLIENT + "}");
    }

    /**
     * The history is the core's own: the accounts of its configuration, the categories it seeded, and an
     * upload. The next start finds nothing to sync or to seed.
     */
    @Test
    void aReparseRunsInTheCore() throws Exception {
        byte[] bytes = sample();
        long changes;
        long txns;
        try (HttpClient http = TestPki.http(pki.client()); Core core = start(clock)) {
            assertEquals(200, TestPki.post(http, uri(core), upload(bytes)).statusCode());
            String reparsed = TestPki.post(http, uri(core), confirmed("import.reparse")).body();
            assertTrue(reparsed.contains("Reparsed 1 file. Nothing changed."), reparsed);
            changes = count("change_log");
            txns = currentTxns();

            String again = TestPki.post(http, uri(core), upload(bytes)).body();
            assertTrue(again.contains("This file was imported before"), again);
            assertEquals(changes + 1, count("change_log"));
        }
        try (Stream<Path> snapshots = Files.list(home.resolve("backups"))) {
            List<String> names = snapshots.map(f -> f.getFileName().toString()).toList();
            assertEquals(1, names.size(), names::toString);
            assertTrue(names.getFirst().contains("-reparse"), names::toString);
        }
        try (Core core = start(clock)) {
            assertEquals(changes + 1, count("change_log"));
            assertEquals(txns, currentTxns());
        }

        // The log says what was done in ids and counts.
        String text = String.join("\n", logs.lines());
        assertTrue(text.contains("reparse read 1 files, 0 differ"), text);
        assertCarriesNothingOf(bytes, text);
    }

    @Test
    void anAccountWithTransactionsCannotLeaveTheFileButOneWithoutIsDeactivated() throws Exception {
        try (HttpClient http = TestPki.http(pki.client()); Core core = start(clock)) {
            assertEquals(200, TestPki.post(http, uri(core), upload(sample())).statusCode());
        }
        String withoutApple = ConfigLoaderTest.EXAMPLE.replaceAll("(?m)^.*id: apple-card.*\n", "");
        TestHome.writeConfig(home, withoutApple);
        StartupException e = assertThrows(StartupException.class, () -> start(clock));
        assertTrue(e.getMessage().contains("no longer lists account apple-card, which has transactions"),
                e.getMessage());

        TestHome.writeConfig(home, ConfigLoaderTest.EXAMPLE.replaceAll("(?m)^.*id: robinhood-card.*\n", ""));
        try (Core core = start(clock)) {
            assertTrue(core.address().getPort() > 0);
        }
        try (Db db = new Db(home.resolve(Core.DATABASE))) {
            Accounts accounts = Stores.over(new ChangeLog(clock)).accounts();
            assertFalse(db.read(sql -> accounts.byId(sql, "robinhood-card")).orElseThrow().active());
            assertTrue(db.read(sql -> accounts.byId(sql, "apple-card")).orElseThrow().active());
        }
    }

    /** A what-if mark (03 §4.4) is in the running core's memory: it writes nothing, and the next start has none. */
    @Test
    void aWhatIfMarkWritesNothingAndIsGoneAfterARestart() throws Exception {
        String ref;
        long changes;
        try (HttpClient http = TestPki.http(pki.client()); Core core = start(clock)) {
            assertEquals(200, TestPki.post(http, uri(core), upload(sample())).statusCode());
            try (Db db = new Db(home.resolve(Core.DATABASE))) {
                ref = "{\"ref\":{\"txn\":\"" + db.read(sql -> sql.one("SELECT t.key FROM txn_current t "
                        + "JOIN txn_class c ON c.txn_key = t.key WHERE c.source = 'none' AND t.amount_cents < 0 "
                        + "ORDER BY t.key LIMIT 1", r -> r.str("key"))).orElseThrow() + "\"},\"client\":"
                        + TestPki.CLIENT + "}";
            }
            changes = count("change_log");
            String marked = TestPki.post(http, uri(core), TestPki.call("txn.whatif", ref)).body();
            assertTrue(marked.contains("Marked as a what-if."), marked);
            String shown = TestPki.post(http, uri(core), TestPki.call("screen.transaction", ref)).body();
            assertTrue(shown.contains("Spend, what if"), shown);
        }
        try (HttpClient http = TestPki.http(pki.client()); Core core = start(clock)) {
            String shown = TestPki.post(http, uri(core), TestPki.call("screen.transaction", ref)).body();
            assertTrue(shown.contains("\"Spend\"") && !shown.contains("Spend, what if"), shown);
        }
        assertEquals(changes, count("change_log"));
    }

    @Test
    void startupSeedsTheCategoriesOnceAndBringsTheClassificationUpToDate() throws Exception {
        try (HttpClient http = TestPki.http(pki.client()); Core core = start(clock)) {
            assertEquals(200, TestPki.post(http, uri(core), upload(sample())).statusCode());
        }
        assertEquals(DefaultCategories.list().size(), count("category"));
        assertEquals(currentTxns(), count("txn_class"));

        try (Db db = new Db(home.resolve(Core.DATABASE))) {
            db.write(sql -> sql.update("DELETE FROM txn_class"));
            db.write(sql -> sql.update("UPDATE category SET archived = 1"));
        }
        try (Core core = start(clock)) {
            assertTrue(core.address().getPort() > 0);
        }
        assertEquals(DefaultCategories.list().size(), count("category"));
        assertEquals(currentTxns(), count("txn_class"));
    }

    @Test
    void anEndingServerCertificateIsWarnedAboutInTheLogAndLeadsTheDashboard() throws Exception {
        Instant end = pki.source().serverCertificate().getNotAfter().toInstant();
        Clock soon = Clock.fixed(end.minus(Duration.ofDays(59)), ZoneOffset.UTC);
        try (HttpClient http = TestPki.http(pki.client()); Core core = start(soon)) {
            assertEquals(59, core.certificate().daysLeft(soon));
            String line = "Server certificate ends in 59 days ("
                    + Formatters.date(LocalDate.ofInstant(end, ZoneOffset.UTC)) + "). Guide, \\\"Renewing the "
                    + "server's certificate\\\": scripts/pki issue-server on the core's Mac.";
            String home = dashboard(http, core);
            assertTrue(home.contains("\"blocks\":[{\"type\":\"text\",\"lines\":[{\"text\":\"" + line
                    + "\",\"style\":\"warn\"}]}"), home);
        }
        assertEquals(1, logs.lines("the server certificate ends " + end + ", 59 days from now").size(),
                () -> logs.lines().toString());
    }
}
