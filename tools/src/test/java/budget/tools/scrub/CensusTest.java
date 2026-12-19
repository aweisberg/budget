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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CensusTest {
    private final Census census = new Census(AllowList.standard());

    private Census.FileReport report(String name, String text) {
        return census.file(Fixtures.file(name, text));
    }

    private static Map<String, Integer> shapeTexts(Census.FileReport r) {
        Map<String, Integer> m = new java.util.HashMap<>();
        r.shapes().forEach((s, n) -> m.merge(String.join(" | ", s.cells()) + (s.group() > 1 ? " | group " + s.group() : ""),
                n, Integer::sum));
        return m;
    }

    @Test
    void textShapeKeepsOnlyAllowListedWords() {
        assertEquals("_ DES _ ID _ INDN _ CO ID _ PPD",
                census.text("OSPREY TELECOM DES:billpay ID:#55120934 INDN:Morgan T Example CO ID:E800331122 PPD"));
        assertEquals("_", census.text("MARIGOLD GROCERS ASHBOURNE VT"));
        assertEquals("_ null XXXXXXXXXXXX _", census.text("Thistledown Books Fenwick PA null XXXXXXXXXXXX5521"));
        assertEquals("AUTOPAY _ RAUTOPAY AUTO _ PMT", census.text("AUTOPAY 993104558821904RAUTOPAY AUTO-PMT"));
        assertEquals("Check _", census.text("Check 2207"));
        assertEquals("_ +comma", census.text("GLIMMERWAY, LLC 8885550199 VT"));
        assertEquals("_ +comma +quote +nonascii +linebreak", census.text("Juniper’s \"Deli\",\nFenwick"));
        assertEquals("Payment", census.text("Payment"));
    }

    @Test
    void descriptionOfOnlyUnlistedWordsIsAGap() {
        String shape = census.text("Quillfeather Brindlewood Kestrel Osprey");
        assertEquals("_", shape);
        assertTrue(census.safe(shape, Layout.CITI));
    }

    @Test
    void citiFile() {
        Census.FileReport r = report("file-1", Fixtures.CITI);
        assertNull(r.problem());
        assertEquals(Layout.CITI, r.layout());
        assertEquals(5, r.rows());
        assertEquals(YearMonth.of(2026, 4), r.first());
        assertEquals(YearMonth.of(2026, 4), r.last());
        assertEquals(Map.of("Status", Map.of("Cleared", 5)), r.enumCounts());
        assertEquals(Map.of(2, 1), r.groupsBySize());
        assertEquals(Map.of("LF", 6), r.lineEnds());
        assertFalse(r.bom());
        assertTrue(r.finalNewline());
        Map<String, Integer> shapes = shapeTexts(r);
        assertEquals(2, shapes.get("Cleared | date | \"_\" | + | empty | group 2"));
        assertEquals(1, shapes.get("Cleared | date | \"_ null XXXXXXXXXXXX _\" | + | empty"));
        assertEquals(1, shapes.get("Cleared | date | \"AUTOPAY _ RAUTOPAY AUTO _ PMT\" | empty | -"));
        assertEquals(1, shapes.get("Cleared | date | \"_ +comma\" | empty | -"));
    }

    @Test
    void bofaFileSkipsThePreamble() {
        Census.FileReport r = report("file-2", Fixtures.BOFA);
        assertEquals(6, r.rows());
        assertEquals(Map.of("CRLF", 14), r.lineEnds());
        assertTrue(shapeTexts(r).containsKey("date | \"_ DES _ ID _ INDN _ CO ID _ WEB\" | \"-\" | \"+\""));
        assertTrue(shapeTexts(r).containsKey("date | \"Check _\" | \"-\" | \"+\""));
        assertTrue(shapeTexts(r).containsKey("date | \"Zelle payment to _ Conf _\" | \"-\" | \"+\""));
    }

    @Test
    void robinhoodGroupsIgnoreDerivedColumns() {
        Census.FileReport r = report("file-3", Fixtures.ROBINHOOD);
        assertEquals(Map.of(2, 1), r.groupsBySize());
        assertEquals(Map.of("Pending", 1, "Posted", 5, "Declined", 1), r.enumCounts().get("Status"));
        assertTrue(shapeTexts(r).containsKey(
                "date | \"time\" | \"_\" | - | zero | + | Posted | Payment | Payment | \"PAYMENT _ THANK YOU\""));
    }

    @Test
    void appleFileWithoutFinalNewline() {
        Census.FileReport r = report("file-4", Fixtures.APPLE);
        assertFalse(r.finalNewline());
        assertEquals(Map.of("LF", 5), r.lineEnds());
        assertTrue(shapeTexts(r).containsKey("date | date | \"ACH DEPOSIT INTERNET TRANSFER FROM ACCOUNT ENDING IN _\" | "
                + "\"Ach Deposit Internet Transfer From Account Ending In _\" | \"Payment\" | \"Payment\" | \"-\" | \"_\""));
    }

    @Test
    void unknownEnumeratedValuesAreCountedNotShown() {
        String text = Fixtures.CITI.replace("Cleared,04/25/2026", "Frozen,04/25/2026");
        Census.FileReport r = report("file-1", text);
        assertEquals(Map.of("Cleared", 4, "?", 1), r.enumCounts().get("Status"));
        List<String> lines = census.render(List.of(r));
        assertTrue(lines.stream().noneMatch(l -> l.contains("Frozen")));
        assertTrue(lines.stream().anyMatch(l -> l.contains("Status: ?")), String.join("\n", lines));
    }

    @Test
    void unreadableFilesAreReportedByLabel() {
        assertEquals("no layout claims the file", report("file-1", "Payee,Amount\nZorvex,1.00\n").problem());
        assertTrue(report("file-1", "Status,Date,Description,Debit,Credit\nCleared,\"x\"y,,\n").problem()
                .startsWith("malformed CSV"));
    }

    @Test
    void unsafeShapesAreWithheld() {
        assertFalse(census.safe("_ Brindlewood _", Layout.CITI));
        assertFalse(census.safe("_ 4417", Layout.CITI));
        assertFalse(census.safe("_ ’", Layout.CITI));
        assertTrue(census.safe("\"_ null XXXXXXXXXXXX _ +comma\"", Layout.CITI));
        assertTrue(census.safe("Cleared", Layout.CITI));
        assertFalse(census.safe("Pending", Layout.CITI));

        Census.FileReport good = report("file-1", Fixtures.CITI);
        Census.Shape leak = new Census.Shape(Layout.CITI.name(),
                List.of("Cleared", "date", "\"Marigold 5521\"", "+", "empty"), 1);
        Map<Census.Shape, Integer> shapes = new java.util.LinkedHashMap<>(good.shapes());
        shapes.put(leak, 3);
        Census.FileReport bad = new Census.FileReport(good.label(), good.layout(), null, good.rows(), good.first(),
                good.last(), good.enumCounts(), good.groupsBySize(), good.lineEnds(), good.bom(), good.finalNewline(),
                shapes);
        List<String> lines = census.render(List.of(bad));
        String all = String.join("\n", lines);
        assertFalse(all.contains("Marigold"));
        assertFalse(all.contains("5521"));
        assertTrue(lines.contains("  withheld shapes: 1 (3 rows)"), all);
    }

    @Test
    void renderedShapesHoldNoDigitAndNoUnlistedWord() {
        List<String> lines = census.render(census.of(Fixtures.all()));
        Set<String> names = new java.util.HashSet<>();
        Fixtures.NAMES.forEach(n -> names.add(n.toLowerCase(Locale.ROOT)));
        int shapeLines = 0;
        for (String line : lines) {
            for (Runs.Run run : Runs.split(line)) {
                assertFalse(run.kind() == Runs.Kind.LETTERS && names.contains(run.text().toLowerCase(Locale.ROOT)), line);
            }
            if (line.matches(" +[0-9]+  .*")) {
                shapeLines++;
                String shape = line.trim().replaceFirst("^[0-9]+  ", "").replaceFirst(" \\| group [0-9]+$", "");
                assertTrue(shape.chars().noneMatch(Character::isDigit), line);
            }
        }
        assertTrue(shapeLines > 10);
        for (String l : lines) {
            if (l.contains("withheld shapes")) {
                assertEquals("  withheld shapes: 0", l);
            }
        }
    }
}
