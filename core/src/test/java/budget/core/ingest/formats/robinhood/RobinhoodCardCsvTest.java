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

package budget.core.ingest.formats.robinhood;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Samples;
import budget.core.csv.CsvReader;
import budget.core.ingest.AcceptedFile;
import budget.core.ingest.Check;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RawRecord;
import budget.core.ingest.RecordKind;
import budget.core.ingest.Severity;
import budget.core.ingest.Status;
import budget.core.ingest.formats.FormatContract;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class RobinhoodCardCsvTest extends FormatContract {
    private static final Pattern DATE_TIME = Pattern.compile("(\\d{4}-\\d\\d-\\d\\d),\"(\\d+):(\\d\\d) (AM|PM)\"");

    RobinhoodCardCsvTest() {
        super(new RobinhoodCardCsv(), 13, 7);
    }

    @Override
    protected List<String> checksBeforeTheRows() {
        return List.of(RobinhoodCardCsv.CSV, RobinhoodCardCsv.HEADER);
    }

    @Override
    protected List<String> checksOfTheRows() {
        return List.of(RobinhoodCardCsv.FIELD_COUNT, RobinhoodCardCsv.DATE, RobinhoodCardCsv.TIME,
                RobinhoodCardCsv.AMOUNT, RobinhoodCardCsv.POINTS, RobinhoodCardCsv.TEXT,
                RobinhoodCardCsv.POSTED_FIELDS);
    }

    @Override
    protected List<Tripped> errorFixtures() {
        return List.of(
                new Tripped("header-wrong", "robinhood.header", 1, 0),
                new Tripped("csv-malformed", "robinhood.csv", 3, 1),
                new Tripped("field-count", "robinhood.field-count", 3, 1),
                new Tripped("date-bad", "robinhood.date", 3, 1),
                new Tripped("time-bad", "robinhood.time", 3, 1),
                new Tripped("amount-bad", "robinhood.amount", 3, 1),
                new Tripped("points-bad", "robinhood.points", 3, 1),
                new Tripped("text-separator", "robinhood.text", 3, 1),
                new Tripped("posted-fields", "robinhood.posted-fields", 3, 1),
                new Tripped("balance-chain", "robinhood.balance-chain", 3, 9));
    }

    @Override
    protected List<Warned> warnFixtures() {
        return List.of(
                new Warned("sign-wrong", "robinhood.sign", 3, "Purchase amount is negative: -18.25"),
                new Warned("status-unknown", "robinhood.status", 5, "Reversed"),
                new Warned("type-unknown", "robinhood.type", 3, "Cashback"));
    }

    @Test
    void goodFileParsesWithEveryCheckPassed() {
        ParsedFile f = format.parse(fixture("good"));
        assertAllPassed(f);
        assertEquals("robinhood-card-csv", f.formatId());
        assertEquals(1, f.parserVersion());
        assertEquals(Map.of(), f.fileFacts());

        assertEquals(List.of(2, 3, 4, 5, 6, 7, 8, 9, 10), f.records().stream().map(RawRecord::lineNo).toList());
        assertEquals(List.of(RecordKind.VOID, RecordKind.VOID),
                f.records().subList(3, 5).stream().map(RawRecord::kind).toList());
        assertEquals(7, f.records().stream().filter(r -> r.kind() == RecordKind.TXN).count());
        assertEquals(List.of("Date=2026-03-25", "Time=12:05 AM", "Cardholder=Riley Sample", "Amount=0.00",
                "Points=0", "Balance=", "Status=Other", "Type=Other", "Merchant=Craftly", "Description="),
                entries(f.records().get(4).fields()));

        List<Observation> obs = f.observations();
        assertEquals(List.of(10, 9, 8, 7, 4, 3, 2), obs.stream().map(Observation::lineNo).toList());
        assertEquals(List.of(-5000L, 320000L, -3300L, -2410L, 1240L, -1825L, -649L),
                obs.stream().map(Observation::amountCents).toList());
        assertEquals(Status.PENDING, obs.get(6).status());
        assertTrue(obs.subList(0, 6).stream().allMatch(o -> o.status() == Status.POSTED));

        Observation refund = obs.get(4);
        assertEquals(LocalDate.of(2026, 3, 28), refund.date());
        assertEquals("DELLWOOD DRUG #3318 BRAMBLETON OH", refund.description());
        assertEquals("Dellwood Drug", refund.merchantHint());
        assertEquals(List.of("time=3:00 PM", "cardholder=Riley Sample", "points=-37", "type=Refund",
                "merchant=Refund: Dellwood Drug", "balance_after=129217"), entries(refund.attrs()));

        Observation pending = obs.get(6);
        assertEquals("Orchard", pending.description());
        assertEquals("Orchard", pending.merchantHint());
        assertEquals(List.of("time=8:40 AM", "cardholder=Jordan Quinn Sample", "points=19", "type=Purchase",
                "merchant=Orchard"), entries(pending.attrs()));

        assertEquals("Fenn’s Bakery", obs.get(3).merchantHint());
        assertEquals("FENN’S BAKERY ASHLAND OR", obs.get(3).description());
        assertEquals("Lark, Hollow & Pine", obs.get(2).merchantHint());
        assertEquals("LARK, HOLLOW & PINE CO \"MAIN\" DOVER DE", obs.get(2).description());
        assertEquals("Payment", obs.get(1).merchantHint());
        assertEquals("Gold Annual Subscription", obs.get(0).merchantHint());
        assertEquals("Fee", obs.get(0).attrs().get("type"));
    }

    /** Identity is frozen once real data is imported: if this fails, the change needs a migration. */
    @Test
    void identityIsPinned() {
        List<Observation> obs = format.parse(fixture("good")).observations();
        assertEquals("v1\u001F2026-03-28\u001F3:00 PM\u001FRiley Sample\u001F1240\u001FRefund"
                + "\u001FDELLWOOD DRUG #3318 BRAMBLETON OH", obs.get(4).identity());
        assertEquals("v1\u001F2026-03-30\u001F8:40 AM\u001FJordan Quinn Sample\u001F-649\u001FOrchard",
                obs.get(6).identity());
    }

    @Test
    void unknownStatusIsVoidAndUnknownTypeIsRead() {
        assertEquals(RecordKind.VOID, format.parse(fixture("status-unknown")).records().get(3).kind());
        Observation cashback = format.parse(fixture("type-unknown")).observations().get(5);
        assertEquals("Cashback", cashback.attrs().get("type"));
        assertEquals(-1825, cashback.amountCents());
    }

    @Test
    void headerOnlyAndPendingOrVoidOnly() {
        ParsedFile header = format.parse(fixture("header-only"));
        assertAllPassed(header);
        assertEquals(List.of(), header.records());
        assertEquals(List.of(), header.observations());

        ParsedFile f = format.parse(fixture("pending-void"));
        assertAllPassed(f);
        assertEquals(3, f.records().size());
        assertEquals(1, f.observations().size());
        assertEquals(Status.PENDING, f.observations().getFirst().status());
    }

    @Test
    void identitiesOfRepeatedRows() {
        ParsedFile f = format.parse(fixture("shapes"));
        assertAllPassed(f);
        List<Observation> obs = f.observations();
        List<Observation> same = obs.subList(1, 5);
        assertEquals(Set.of("530", "1030", "1530", "2030"),
                Set.copyOf(same.stream().map(o -> o.attrs().get("balance_after")).toList()));
        assertTrue(same.stream().allMatch(o -> o.identity().equals(same.getFirst().identity())));
        assertNotEquals(obs.get(5).identity(), obs.get(6).identity());
        assertEquals("11:01 AM", obs.get(5).attrs().get("time"));
    }

    @Test
    void pendingAndLaterPostedPurchaseHaveDifferentIdentities() {
        Observation pending = format.parse(fixture("good")).observations().getLast();
        Observation posted = format.parse(fixture("tip-posted")).observations().getFirst();
        assertEquals(Status.POSTED, posted.status());
        assertEquals(pending.date(), posted.date());
        assertEquals(pending.attrs().get("time"), posted.attrs().get("time"));
        assertEquals(-749, posted.amountCents());
        assertNotEquals(pending.identity(), posted.identity());
    }

    @Test
    void timeShiftOfThreeHoursFails() {
        byte[] history = fixture("history");
        byte[] shifted = shift(history, line -> -180);
        assertTrue(new String(shifted, StandardCharsets.UTF_8).contains("2026-04-30,\"10:30 PM\""));
        assertAllPassed(format.parse(shifted));

        Check c = timeShift(shifted, accepted("export-a.csv", history));
        assertFalse(c.passed());
        assertEquals(Severity.ERROR, c.severity());
        assertNull(c.lineNo());
        assertEquals("8 rows match export-a.csv except that every time is 3:00 earlier. One of the two exports"
                + " was made in a different time zone. Export again in your usual time zone, or withdraw the"
                + " other file.", c.message());

        Check later = timeShift(history, accepted("export-b.csv", shifted));
        assertTrue(later.message().startsWith("9 rows match export-b.csv except that every time is 3:00 later."),
                later.message());

        Check second = timeShift(shifted, accepted("other.csv", fixture("good")), accepted("export-a.csv", history));
        assertTrue(second.message().contains("match export-a.csv"), second.message());
    }

    @Test
    void daylightSavingGivesTwoShiftsAndFails() {
        byte[] history = fixture("history");
        Check c = timeShift(shift(history, line -> line >= 7 ? -240 : -180), accepted("export-a.csv", history));
        assertFalse(c.passed());
        assertTrue(c.message().startsWith("8 rows match export-a.csv except that every time is 3:00 earlier"
                + " or 4:00 earlier."), c.message());
    }

    @Test
    void timeShiftPasses() {
        byte[] history = fixture("history");
        String text = new String(history, StandardCharsets.UTF_8);
        List<String> lines = text.lines().toList();
        byte[] older = join(lines.getFirst(), lines.subList(4, lines.size()));
        byte[] newest = join(lines.getFirst(), lines.subList(1, 6));
        byte[] oldest = join(lines.getFirst(), lines.subList(6, lines.size()));
        assertAllPassed(format.parse(older));
        assertAllPassed(format.parse(newest));
        assertAllPassed(format.parse(oldest));

        assertTrue(timeShift(history).passed());
        assertTrue(timeShift(history, accepted("same.csv", history)).passed());
        assertTrue(timeShift(history, accepted("older.csv", older)).passed());
        assertTrue(timeShift(newest, accepted("oldest.csv", oldest)).passed());
        assertTrue(timeShift(shift(history, line -> -37L * line), accepted("a.csv", history)).passed());
        assertTrue(timeShift(shift(history, line -> line == 5 || line == 7 ? -180 : 0),
                accepted("a.csv", history)).passed());
    }

    @Test
    void samplesParseCleanAndAgreeAcrossCutsAndExports() {
        Map<String, ParsedFile> parsed = new HashMap<>();
        for (String name : List.of("1-early", "1-late", "2-early", "2-late")) {
            byte[] bytes = Samples.bytes(RobinhoodCardCsv.ID + "/" + name + ".csv");
            ParsedFile f = clean(bytes);
            int dataRows = CsvReader.read(bytes).records().size() - 1;
            long voids = f.records().stream().filter(r -> r.kind() == RecordKind.VOID).count();
            assertEquals(dataRows, f.records().size());
            assertEquals(dataRows, f.observations().size() + voids);
            parsed.put(name, f);
        }
        for (String export : List.of("1", "2")) {
            assertCutsAgree(identitiesByRow(parsed.get(export + "-early")),
                    identitiesByRow(parsed.get(export + "-late")), export);
        }
        Set<String> second = new HashSet<>(postedIdentities(parsed.get("2-early")));
        second.addAll(postedIdentities(parsed.get("2-late")));
        for (String name : List.of("1-early", "1-late")) {
            List<String> first = postedIdentities(parsed.get(name));
            assertFalse(first.isEmpty());
            assertTrue(second.containsAll(first), name);
        }
        List<AcceptedFile> export1 = List.of(new AcceptedFile("1-early.csv", parsed.get("1-early").observations()),
                new AcceptedFile("1-late.csv", parsed.get("1-late").observations()));
        for (String name : List.of("2-early", "2-late")) {
            assertEquals(List.of(Check.pass(RobinhoodCardCsv.TIME_SHIFT, Severity.ERROR)),
                    format.crossCheck(export1, parsed.get(name)), name);
        }
    }

    private static List<String> postedIdentities(ParsedFile f) {
        return f.observations().stream().filter(o -> o.status() == Status.POSTED).map(Observation::identity).toList();
    }

    private Check timeShift(byte[] incoming, AcceptedFile... existing) {
        List<Check> checks = format.crossCheck(List.of(existing), format.parse(incoming));
        assertEquals(1, checks.size());
        assertEquals(RobinhoodCardCsv.TIME_SHIFT, checks.getFirst().id());
        return checks.getFirst();
    }

    private AcceptedFile accepted(String name, byte[] bytes) {
        ParsedFile f = format.parse(bytes);
        assertAllPassed(f);
        return new AcceptedFile(name, f.observations());
    }

    /** Moves the date and time of each data line by the given minutes, chosen by line number. */
    private static byte[] shift(byte[] bytes, IntToLongFunction minutes) {
        List<String> lines = new String(bytes, StandardCharsets.UTF_8).lines().toList();
        List<String> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = DATE_TIME.matcher(lines.get(i));
            if (i == 0 || !m.lookingAt()) {
                out.add(lines.get(i));
                continue;
            }
            int hour = Integer.parseInt(m.group(2)) % 12 + (m.group(4).equals("PM") ? 12 : 0);
            LocalDateTime at = LocalDate.parse(m.group(1)).atTime(LocalTime.of(hour, Integer.parseInt(m.group(3))))
                    .plusMinutes(minutes.applyAsLong(i + 1));
            int h12 = at.getHour() % 12 == 0 ? 12 : at.getHour() % 12;
            String time = h12 + ":" + (at.getMinute() < 10 ? "0" : "") + at.getMinute()
                    + (at.getHour() < 12 ? " AM" : " PM");
            out.add(at.toLocalDate() + ",\"" + time + "\"" + lines.get(i).substring(m.end()));
        }
        return join(out.getFirst(), out.subList(1, out.size()));
    }

    private static byte[] join(String header, List<String> lines) {
        StringBuilder sb = new StringBuilder(header).append('\n');
        lines.forEach(l -> sb.append(l).append('\n'));
        return bytes(sb.toString());
    }
}
