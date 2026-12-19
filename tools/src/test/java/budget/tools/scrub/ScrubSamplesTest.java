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

package budget.tools.scrub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScrubSamplesTest {
    /** File names that carry an invented account number and person, as real export names may. */
    private static final String BOFA = "Morgan-Example-chk-55120934.csv";
    private static final String CITI = "Casey_Example_Card_4417.csv";
    private static final String APPLE = "Apple Card Statement Quillfeather.csv";
    private static final String ROBINHOOD = "robinhood-Thistledown-770312.csv";
    private static final List<String> PRIVATE = List.of("Morgan", "55120934", "Casey", "4417", "Quillfeather",
            "Thistledown", "770312", ".csv");

    @TempDir
    Path folder;

    @TempDir
    Path work;

    private String run(String... args) {
        return run(UnaryOperator.identity(), args);
    }

    private String run(UnaryOperator<Mapping> wrapper, String... args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int status = new ScrubSamples(AllowList.standard(), new SecureRandom(), new PrintStream(bytes, true,
                StandardCharsets.UTF_8), wrapper).run(args);
        return status + "\n" + bytes.toString(StandardCharsets.UTF_8);
    }

    private Path samples() {
        return work.resolve("samples");
    }

    private List<String> written() throws IOException {
        if (!Files.exists(samples())) {
            return List.of();
        }
        try (Stream<Path> s = Files.walk(samples())) {
            return s.filter(Files::isRegularFile).map(p -> samples().relativize(p).toString().replace('\\', '/'))
                    .sorted().toList();
        }
    }

    private void write(String name, String text) throws IOException {
        Files.writeString(folder.resolve(name), text, StandardCharsets.UTF_8);
    }

    private void assertNoPrivateName(String output) {
        output = output.replace("-early.csv", "-early").replace("-late.csv", "-late");
        for (String p : PRIVATE) {
            assertFalse(output.contains(p), p + " in:\n" + output);
        }
        assertFalse(output.contains(folder.toString()), output);
    }

    private void writeAll() throws IOException {
        write(BOFA, Fixtures.BOFA);
        write(CITI, Fixtures.CITI);
        write(APPLE, Fixtures.APPLE);
        write(ROBINHOOD, Fixtures.ROBINHOOD);
    }

    @Test
    void checkLabelsFilesBySizeAndPasses() throws IOException {
        writeAll();
        Files.createDirectory(folder.resolve("Morgan-subfolder"));
        write(".DS_Store", "Morgan 55120934");
        String out = run("check", folder.toString());
        assertNoPrivateName(out);
        List<String> lines = out.lines().toList();
        assertEquals("0", lines.get(0), out);
        assertEquals("file-1  citi-card-csv  rows 5  identity: byte-exact", lines.get(1));
        assertEquals("file-2  apple-card-csv  rows 5  identity: byte-exact", lines.get(2));
        assertEquals("file-3  bofa-checking-csv  rows 6  identity: byte-exact", lines.get(3));
        assertEquals("file-4  robinhood-card-csv  rows 7  identity: byte-exact", lines.get(4));
        assertEquals("keyed run over 4 of 4 files: self check passed", lines.get(5));
        assertEquals(6, lines.size());
    }

    @Test
    void aStopNamesTheLabelNeverTheFile() throws IOException {
        writeAll();
        write(CITI, Fixtures.CITI.replace("Cleared,04/25/2026", "Frozen,04/25/2026"));
        String out = run("check", folder.toString());
        assertNoPrivateName(out);
        assertFalse(out.contains("Frozen"));
        assertTrue(out.startsWith("1\n"), out);
        assertTrue(out.contains("file-1  citi-card-csv  rows 5  identity: stopped: file-1, line 4, column Status: "
                + "value not in the format's list\n"), out);
        assertTrue(out.contains("keyed run over 3 of 4 files: self check passed"), out);
    }

    @Test
    void unreadableFileIsNamedByLabel() throws IOException {
        write(BOFA, "Payee,Amount\nZorvex Mart,12.00\n");
        String out = run("check", folder.toString());
        assertNoPrivateName(out);
        assertTrue(out.contains("file-1  no layout  rows -  identity: stopped: file-1, line 1: no layout claims the file"),
                out);
        assertTrue(out.contains("keyed run: not run"), out);
    }

    @Test
    void censusNamesLabelsOnly() throws IOException {
        writeAll();
        String out = run("census", folder.toString());
        assertNoPrivateName(out);
        assertTrue(out.startsWith("0\nfile-1  citi-card-csv  rows 5  dates 2026-04 to 2026-04  line ends LF  BOM no"
                + "  final newline yes\n"), out);
        assertTrue(out.contains("\nbofa-checking-csv: "), out);
    }

    @Test
    void missingFolderIsAClearError() {
        String out = run("census", folder.resolve("absent").toString());
        assertTrue(out.startsWith("2\nscrub-samples: no folder at "), out);
    }

    @Test
    void emptyFolderAndBadUsage() {
        assertTrue(run("check", folder.toString()).startsWith("1\nscrub-samples: the folder holds no files"));
        assertTrue(run("scrub", folder.toString()).startsWith("2\nusage:"));
        assertTrue(run("check").startsWith("2\nusage:"));
    }

    @Test
    void nothingIsWritten() throws IOException {
        writeAll();
        run("check", folder.toString());
        run("census", folder.toString());
        try (var s = Files.list(folder)) {
            assertEquals(4, s.count());
        }
    }

    @Test
    void writeWritesTwoCutsPerFileAndSaysWhat() throws IOException {
        writeAll();
        String out = run("write", folder.toString(), samples().toString());
        assertNoPrivateName(out);
        assertTrue(out.startsWith("0\n"), out);
        List<String> expected = new java.util.ArrayList<>();
        for (Layout l : Layout.ALL) {
            expected.add(l.name() + "/1-early.csv");
            expected.add(l.name() + "/1-late.csv");
        }
        assertEquals(expected.stream().sorted().toList(), written());
        assertTrue(out.contains("\nrows per layout (every row is kept):\n  bofa-checking-csv: 6\n  citi-card-csv: 5\n"
                + "  robinhood-card-csv: 7\n  apple-card-csv: 5\n"), out);
        assertTrue(out.contains("\ncensus shapes: "), out);
        assertTrue(out.matches("(?s).*\n  samples/apple-card-csv/1-late\\.csv  rows \\d+  \\d{4}-\\d{2} to \\d{4}-\\d{2}\n.*"),
                out);
        assertTrue(out.endsWith("wrote 8 files\n"), out);
        for (String w : written()) {
            byte[] bytes = Files.readAllBytes(samples().resolve(w));
            ExportFile f = new ExportFile(w, bytes);
            assertTrue(java.util.Arrays.equals(bytes,
                    Fixtures.scrubber().identity(List.of(f)).get(0).bytes()), w);
        }
    }

    @Test
    void writeRefusesANonEmptySamplesFolder() throws IOException {
        writeAll();
        Files.createDirectories(samples());
        Files.writeString(samples().resolve("note.txt"), "kept");
        String out = run("write", folder.toString(), samples().toString());
        assertTrue(out.startsWith("1\nscrub-samples: the samples folder is not empty; give --replace to replace it"), out);
        assertEquals(List.of("note.txt"), written());
    }

    @Test
    void writeIntoAnEmptySamplesFolder() throws IOException {
        writeAll();
        Files.createDirectories(samples());
        assertTrue(run("write", folder.toString(), samples().toString()).startsWith("0\n"));
        assertEquals(8, written().size());
    }

    @Test
    void replaceClearsTheOldSamples() throws IOException {
        writeAll();
        Files.createDirectories(samples().resolve("old"));
        Files.writeString(samples().resolve("old/1-early.csv"), "stale");
        String out = run("write", folder.toString(), samples().toString(), "--replace");
        assertTrue(out.startsWith("0\n"), out);
        assertEquals(8, written().size());
        assertFalse(written().contains("old/1-early.csv"));
    }

    @Test
    void nothingIsWrittenWhenVerificationFails() throws IOException {
        writeAll();
        String out = run(SamplesTest::lettersKept, "write", folder.toString(), samples().toString());
        assertNoPrivateName(out);
        assertTrue(out.startsWith("1\nscrub-samples: stopped, nothing written: "), out);
        assertTrue(out.contains("self check"), out);
        assertFalse(Files.exists(samples()));
    }

    @Test
    void writeUsage() {
        assertTrue(run("write", folder.toString()).startsWith("2\nusage:"));
        assertTrue(run("write", folder.toString(), samples().toString(), "--force").startsWith("2\nusage:"));
    }
}
