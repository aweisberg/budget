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
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Samples;
import budget.core.Samples.Sample;
import budget.core.app.ImportReport.Outcome;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.formats.apple.AppleCardCsv;
import budget.core.ingest.formats.bofa.BofaCheckingCsv;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.ingest.formats.robinhood.RobinhoodCardCsv;
import budget.core.ledger.LedgerFile;
import budget.core.ledger.LedgerTxn;
import budget.core.ledger.Reconciler;
import budget.core.store.Stored;
import budget.core.store.TxnVersion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Every committed sample through the pipeline. Messages name files and counts only, never rows. */
class SamplesPipelineTest {
    private static final String ACCOUNT = "sample";
    private static final Instant FIRST = Instant.parse("2026-12-01T00:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path tmp;

    /**
     * Each format; the charges its samples supersede in total, imported in name order; and the add, change and
     * remove versions each import after the first writes.
     */
    static Stream<Arguments> formats() {
        return Stream.of(
                Arguments.of(new BofaCheckingCsv(), 0, List.of(List.of(67, 0, 0))),
                Arguments.of(new CitiCardCsv(), 0,
                        List.of(List.of(347, 0, 0), List.of(107, 0, 0), List.of(61, 0, 0))),
                Arguments.of(new RobinhoodCardCsv(), 0,
                        List.of(List.of(409, 0, 0), List.of(0, 8, 0), List.of(8, 7, 4))),
                Arguments.of(new AppleCardCsv(), 0, List.of(List.of(127, 0, 0))));
    }

    /** A sample and when it is received. */
    private record Received(Sample sample, Instant receivedAt) {
        String name() {
            return sample.name();
        }

        byte[] bytes() {
            return sample.bytes();
        }
    }

    /** A transaction as the log stores it. */
    private record Txn(String key, String status, String date, long amountCents, int count, String description,
            String merchantHint, Map<String, String> attrs) {}

    /** In name order, each received an hour after the one before, whatever order they are imported in. */
    private static List<Received> samples(SourceFormat format) {
        List<Received> out = new ArrayList<>();
        for (Sample s : Samples.of(format.id())) {
            out.add(new Received(s, FIRST.plusSeconds(3600L * out.size())));
        }
        assertTrue(out.size() >= 2, format.id());
        return out;
    }

    /** Name order, reversed, and odd positions before even ones. */
    private static List<List<Received>> orders(List<Received> files) {
        List<Received> interleaved = new ArrayList<>();
        for (int start : new int[] {1, 0}) {
            for (int i = start; i < files.size(); i += 2) {
                interleaved.add(files.get(i));
            }
        }
        return List.of(files, files.reversed(), interleaved);
    }

    @ParameterizedTest
    @MethodSource("formats")
    void samplesInAnyOrderGiveTheComputedLedger(SourceFormat format, int superseded, List<List<Integer>> versions)
            throws Exception {
        List<Received> files = samples(format);
        List<LedgerFile> pure = new ArrayList<>();
        for (Received s : files) {
            String sha256 = s.sample().sha256();
            pure.add(new LedgerFile(sha256, sha256, s.receivedAt(), format.parse(s.bytes()).observations()));
        }
        List<Txn> expected = byKey(new Reconciler().reconcile(ACCOUNT, pure).stream().map(SamplesPipelineTest::txn));
        assertFalse(expected.isEmpty(), format.id());

        int run = 0;
        for (List<Received> order : orders(files)) {
            try (Pipeline p = new Pipeline(Files.createDirectory(tmp.resolve("run" + run++)))) {
                p.accounts(ACCOUNT + ":" + format.id());
                for (Received s : order) {
                    assertEquals(Outcome.ACCEPTED,
                            p.upload(s.receivedAt().toString(), s.bytes(), s.name()).outcome(), s.name());
                }
                List<Txn> inOrder = current(p);
                for (int i = 1; i < inOrder.size(); i++) {
                    assertTrue(inOrder.get(i - 1).date().compareTo(inOrder.get(i).date()) <= 0, "date order");
                }
                List<Txn> current = byKey(inOrder.stream());
                assertTrue(expected.equals(current), format.id() + " run " + run + ": " + expected.size()
                        + " computed, " + current.size() + " current");
            }
        }
    }

    @ParameterizedTest
    @MethodSource("formats")
    void samplesInNameOrderSupersedeAndWrite(SourceFormat format, int superseded, List<List<Integer>> versions)
            throws Exception {
        try (Pipeline p = new Pipeline(tmp)) {
            p.accounts(ACCOUNT + ":" + format.id());
            int total = 0;
            List<List<Integer>> written = new ArrayList<>();
            for (Received s : samples(format)) {
                ImportReport r = p.upload(s.receivedAt().toString(), s.bytes(), s.name());
                assertEquals(Outcome.ACCEPTED, r.outcome(), s.name());
                total += r.ledger().chargesSuperseded();
                List<String> ops = p.versions(p.lastChange()).stream().map(v -> v.split(" ")[0]).toList();
                written.add(Stream.of("ADD", "CHANGE", "REMOVE")
                        .map(op -> (int) ops.stream().filter(op::equals).count()).toList());
            }
            assertEquals(superseded, total, format.id());
            assertEquals(versions, written.subList(1, written.size()), format.id());
        }
    }

    private static List<Txn> current(Pipeline p) {
        List<Txn> out = new ArrayList<>();
        for (Stored<TxnVersion> s : p.current(ACCOUNT)) {
            TxnVersion v = s.value();
            out.add(new Txn(v.key(), v.status().name(), v.date().toString(), v.amountCents(), v.count(),
                    v.description(), v.merchantHint(),
                    JSON.readValue(v.attrsJson(), new TypeReference<LinkedHashMap<String, String>>() {})));
        }
        return out;
    }

    private static Txn txn(LedgerTxn t) {
        return new Txn(t.key().value(), t.status().name(), t.date().toString(), t.amountCents(), t.count(),
                t.description(), t.merchantHint(), t.attrs());
    }

    private static List<Txn> byKey(Stream<Txn> txns) {
        return txns.sorted(Comparator.comparing(Txn::key)).toList();
    }
}
