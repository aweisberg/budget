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

package budget.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class IngestTypesTest {

    @Test
    void identityJoinsWithUnitSeparator() {
        assertEquals("v1\u001F2026-03-09\u001FCheck 1041\u001F-85000",
                Identity.v1(LocalDate.of(2026, 3, 9), "Check 1041", -85000L));
        assertEquals("v1\u001F \u001F0", Identity.v1(" ", 0L));
        assertEquals("v1", Identity.v1());
    }

    @Test
    void identityRefusesSeparatorNullAndOtherTypes() {
        assertThrows(IllegalArgumentException.class, () -> Identity.v1("a\u001Fb"));
        assertThrows(NullPointerException.class, () -> Identity.v1("a", null));
        assertThrows(IllegalArgumentException.class, () -> Identity.v1(12));
    }

    @Test
    void probeSplitsLinesAndStripsMark() {
        FileProbe p = FileProbe.of(bytes("﻿a,b\r\nc\n\r\nlast"));
        assertTrue(p.validUtf8());
        assertTrue(p.bom());
        assertEquals(List.of("a,b", "c", "", "last"), p.lines());

        FileProbe noMark = FileProbe.of(bytes("x\r\n"));
        assertFalse(noMark.bom());
        assertEquals(List.of("x"), noMark.lines());
        assertEquals(List.of(), FileProbe.of(new byte[0]).lines());
    }

    @Test
    void probeKeepsTwentyLines() {
        FileProbe p = FileProbe.of(bytes("l\n".repeat(25)));
        assertEquals(FileProbe.LINES, p.lines().size());
    }

    @Test
    void probeFlagsInvalidUtf8() {
        FileProbe p = FileProbe.of(new byte[] {'a', (byte) 0xC3, '\n', 'b'});
        assertFalse(p.validUtf8());
        assertEquals(List.of("a�", "b"), p.lines());
    }

    @Test
    void registryDetectsNoneOneOrComplains() {
        FormatRegistry registry = new FormatRegistry(List.of(
                new Claims("alpha", "A"), new Claims("beta", "B"), new Claims("gamma", "B")));
        assertEquals(Optional.empty(), registry.detect(bytes("Z\n")));
        assertEquals("alpha", registry.detect(bytes("A\n")).orElseThrow().id());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> registry.detect(bytes("B\n")));
        assertEquals("more than one format claims the file: beta, gamma", e.getMessage());
        assertEquals("gamma", registry.byId("gamma").orElseThrow().id());
        assertEquals(Optional.empty(), registry.byId("delta"));
    }

    @Test
    void registryRefusesDuplicateIds() {
        assertThrows(IllegalArgumentException.class,
                () -> new FormatRegistry(List.of(new Claims("a", "x"), new Claims("a", "y"))));
    }

    @Test
    void recordsCopyTheirInputsAndKeepOrder() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("z", "1");
        fields.put("a", "2");
        fields.put("m", "3");
        RawRecord raw = new RawRecord(4, RecordKind.TXN, fields);
        fields.put("b", "4");
        assertEquals(List.of("z", "a", "m"), List.copyOf(raw.fields().keySet()));
        assertThrows(UnsupportedOperationException.class, () -> raw.fields().put("q", "q"));

        Observation obs = new Observation(4, Status.POSTED, LocalDate.of(2026, 1, 2), -1, "d", "d", "v1", fields);
        assertThrows(UnsupportedOperationException.class, () -> obs.attrs().clear());

        List<Observation> list = new ArrayList<>(List.of(obs));
        ParsedFile file = new ParsedFile("f", 1, List.of(raw), list, List.of(), fields);
        list.clear();
        assertEquals(1, file.observations().size());
        assertEquals(List.of("z", "a", "m", "b"), List.copyOf(file.fileFacts().keySet()));
        assertThrows(UnsupportedOperationException.class, () -> file.checks().add(Check.pass("c", Severity.WARN)));

        AcceptedFile accepted = new AcceptedFile("a.csv", list);
        assertThrows(UnsupportedOperationException.class, () -> accepted.observations().add(obs));
    }

    @Test
    void failedErrorMeansNoObservations() {
        Observation obs = new Observation(1, Status.POSTED, LocalDate.of(2026, 1, 2), 0, "d", "d", "v1", Map.of());
        List<Check> failed = List.of(Check.fail("x", Severity.ERROR, "m", null));
        assertThrows(IllegalArgumentException.class,
                () -> new ParsedFile("f", 1, List.of(), List.of(obs), failed, Map.of()));
        List<Check> warned = List.of(Check.fail("x", Severity.WARN, "m", null));
        assertEquals(1, new ParsedFile("f", 1, List.of(), List.of(obs), warned, Map.of()).observations().size());
    }

    @Test
    void checkListReportsEvaluatedChecksInDeclarationOrder() {
        CheckList checks = new CheckList().declare(Severity.ERROR, "a").declare(Severity.WARN, "b")
                .declare(Severity.ERROR, "c");
        checks.fail("b", "first", 3);
        checks.fail("b", "second", 9);
        checks.pass("b");
        checks.pass("a");
        assertFalse(checks.anyErrorFailed());
        assertEquals(List.of(
                Check.pass("a", Severity.ERROR),
                Check.fail("b", Severity.WARN, "first", 3)), checks.list());
        assertThrows(IllegalArgumentException.class, () -> checks.pass("d"));
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private record Claims(String id, String firstLine) implements SourceFormat {
        @Override
        public int parserVersion() {
            return 1;
        }

        @Override
        public boolean detect(FileProbe probe) {
            return !probe.lines().isEmpty() && probe.lines().getFirst().equals(firstLine);
        }

        @Override
        public ParsedFile parse(byte[] bytes) {
            throw new UnsupportedOperationException();
        }
    }
}
