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

package budget.core.rpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.ConfigApplyService;
import budget.core.classify.Category;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Screen;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * Export and apply through the dispatcher, as a client goes: the form, the screen of what a file would change,
 * and its Apply. On the small fixture, which each test builds for itself.
 */
class ConfigScreensTest {
    @TempDir
    Path home;

    ScreensFixture f;

    @BeforeEach
    void build() {
        f = ScreensFixture.small(home);
    }

    @AfterEach
    void close() {
        f.close();
    }

    private long count(String table) {
        return f.db.read(sql -> sql.one("SELECT COUNT(*) AS n FROM " + table, r -> r.lng("n")).orElseThrow());
    }

    private List<String> backups() throws IOException {
        Path folder = home.resolve("backups");
        if (!Files.exists(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private List<String> categoryNames() {
        return f.categories.all().stream().map(Category::name).toList();
    }

    @Test
    void exportAnswersTheFileAsADownloadNamedForTheMinute() {
        Screen home = f.rpc.ask("ui.home").screen();
        assertEquals("config.export", home.call("export").get("method").stringValue());
        long changes = count("change_log");

        Shown exported = f.rpc.follow(home.call("export"));

        assertEquals(new Shown.Download("budget-config-20260309-1204.yaml", "application/yaml", f.export.export()),
                exported.download());
        assertEquals(changes, count("change_log"));
    }

    @Test
    void aFileIsShownFirstAndAppliedOnlyFromWhatWasShown() throws IOException {
        String edited = ScreenCases.editedExport(f);
        Screen home = f.rpc.ask("ui.home").screen();
        Form form = f.rpc.follow(home.call("apply")).form();
        assertEquals("file", form.field("file").get("type").stringValue());
        long changes = count("change_log");

        Shown shown = f.rpc.submit(form.submit(), ScreenCases.file("edited.yaml", edited));

        assertEquals("push", shown.nav());
        Screen screen = shown.screen();
        assertEquals("edited.yaml", screen.subtitle());
        assertEquals(screen, f.rpc.follow(screen.source()).screen());
        assertNull(screen.params().get("sha256"));
        assertEquals(List.of("1 changed, 1 removed", "2 added", "1 added", "1 added", "1 added"),
                screen.list().column("changes"));
        JsonNode apply = screen.action("apply");
        assertEquals("destructive", apply.get("role").stringValue());
        assertEquals(ConfigApplyService.sha256(edited.getBytes(StandardCharsets.UTF_8)),
                apply.get("call").get("params").get("sha256").stringValue());
        assertEquals(changes, count("change_log"), "showing a file writes nothing");
        assertEquals(List.of(), backups());
        assertFalse(Files.exists(this.home.resolve("applied")));
        assertTrue(categoryNames().contains("Clothing") && categoryNames().contains("Dining Out"));

        Shown applied = f.rpc.follow(apply.get("call"));

        assertEquals("pop", applied.nav());
        assertEquals("Applied 7 changes; 3 transactions changed. A snapshot was taken first.",
                applied.message().get("text").stringValue());
        assertFalse(categoryNames().contains("Dining Out"));
        assertTrue(categoryNames().contains("Restaurants"));
        assertTrue(f.categories.all().stream().anyMatch(c -> c.name().equals("Clothing") && c.archived()));
        assertEquals(2, f.rules.all().size());
        assertEquals(1, count("change_log WHERE kind = 'apply'"));
        assertEquals(1, backups().size());
        assertTrue(backups().getFirst().endsWith("-apply.sqlite3"), backups()::toString);
        assertEquals(edited, Files.readString(this.home.resolve("applied").resolve(
                apply.get("call").get("params").get("sha256").stringValue() + ".yaml")));

        // The screen that showed the changes, loaded again, now has nothing to apply; and Apply sent again
        // from a screen that was not reloaded changes nothing.
        Screen again = f.rpc.follow(screen.source()).screen();
        assertEquals(0, again.actionIds().size());
        assertEquals("Nothing to apply.", again.status());
        Shown twice = f.rpc.follow(apply.get("call"));
        assertEquals("Nothing changed.", twice.message().get("text").stringValue());
        assertEquals(1, count("change_log WHERE kind = 'apply'"));
        assertEquals(1, backups().size());
    }

    @Test
    void aFileThatRemovesNothingIsAppliedByAPrimaryAction() {
        String more = f.export.export().replace("decisions: []\n", "decisions:\n  - key: \""
                + ScreenCases.smallKey(f, "posted") + "\"\n    note: \"Once a year\"\n");
        Screen screen = f.rpc.ask("config.apply", ScreenCases.file("more.yaml", more)).screen();
        assertEquals("primary", screen.action("apply").get("role").stringValue());
        assertEquals("y", screen.action("apply").get("key").stringValue());
        assertEquals("Not applied yet. Applying changes no transactions, after a snapshot is taken.", screen.status());
    }

    @Test
    void whatIsWrongIsListedWithItsPlaceAndThereIsNothingToApply() {
        Screen screen = f.rpc.ask("config.apply", ScreenCases.file("wrong.yaml", ScreenCases.WRONG_FILE)).screen();
        assertEquals(0, screen.actionIds().size());
        JsonNode lines = screen.blocks().get(1).get("lines");
        assertEquals(11, lines.size());
        assertEquals("plan[0].total: A total cannot be less than zero.", lines.get(8).stringValue());
        assertTrue(lines.get(4).stringValue().startsWith("rules[0].conditions[0].op: There is no operator "),
                lines::toString);
        assertNotNull(f.rpc.follow(screen.source()).node().get("screen"));
    }

    @Test
    void anotherFileThanTheOneShownAndAHashWithoutAFileAreRefused() throws IOException {
        String edited = ScreenCases.editedExport(f);
        long changes = count("change_log");

        JsonNode other = f.rpc.error("config.apply", ScreenCases.file("edited.yaml", edited)
                .with("sha256", ConfigApplyService.sha256(f.export.export().getBytes(StandardCharsets.UTF_8))));
        assertEquals("This is not the file whose changes were shown. Nothing was applied.",
                other.get("message").stringValue());
        assertEquals(-32602, f.rpc.error("config.apply", Params.of("sha256", "00")).get("code").intValue());
        assertEquals(-32602, f.rpc.error("config.apply",
                Params.of("file", Params.of("name", "x.yaml", "data_b64", "not base64!"))).get("code").intValue());

        // A file that is refused when it is applied says so, and nothing is applied.
        String wrong = ScreenCases.WRONG_FILE;
        JsonNode refused = f.rpc.error("config.apply", ScreenCases.file("wrong.yaml", wrong)
                .with("sha256", ConfigApplyService.sha256(wrong.getBytes(StandardCharsets.UTF_8))));
        assertTrue(refused.get("message").stringValue().startsWith("The file cannot be applied: 11 "
                + "things are wrong with it. The first: colour: "), refused::toString);
        assertEquals(changes, count("change_log"));
        assertEquals(List.of(), backups());
    }

    @Test
    void withoutAFileTheFormComesBackAndSaysSo() {
        Form first = f.rpc.ask("config.apply").form();
        assertNull(first.field("file").get("error"));
        Form empty = f.rpc.ask("config.apply", Params.of("values", Params.of())).form();
        assertEquals("Choose a file to apply.", empty.field("file").get("error").stringValue());
        assertEquals(f.rpc.ask("config.apply.form").form(), first);
    }
}
