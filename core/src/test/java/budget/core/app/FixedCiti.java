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

import budget.core.ingest.Check;
import budget.core.ingest.FileProbe;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.Identity;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.Severity;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.formats.Formats;
import budget.core.ingest.formats.citi.CitiCardCsv;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * A stand-in for a parser fix: the Citi format one version on, which makes something else of what the
 * committed parser reads. {@link #registry(String, String)} is the fix most tests use.
 */
public final class FixedCiti implements SourceFormat {
    private final CitiCardCsv citi = new CitiCardCsv();
    private final UnaryOperator<ParsedFile> fix;

    private FixedCiti(UnaryOperator<ParsedFile> fix) {
        this.fix = fix;
    }

    /**
     * The four formats, with a Citi parser that reads the description {@code reads} as {@code as} and so
     * gives the rows that carry it another identity. Every other row reads as it did.
     */
    public static FormatRegistry registry(String reads, String as) {
        String was = Identity.SEPARATOR + reads + Identity.SEPARATOR;
        String now = Identity.SEPARATOR + as + Identity.SEPARATOR;
        return registry(p -> new ParsedFile(p.formatId(), p.parserVersion(), p.records(), p.observations().stream()
                .map(o -> !o.description().equals(reads) ? o : new Observation(o.lineNo(), o.status(), o.date(),
                        o.amountCents(), as, as, o.identity().replace(was, now), o.attrs())).toList(),
                p.checks(), p.fileFacts()));
    }

    /**
     * The four formats, with a Citi parser that reads a file with the description {@code holds} in it as no
     * records at all, and finds nothing wrong with it.
     */
    public static FormatRegistry emptying(String holds) {
        return registry(p -> !holds(p, holds) ? p
                : new ParsedFile(p.formatId(), p.parserVersion(), List.of(), List.of(), p.checks(), p.fileFacts()));
    }

    /**
     * The four formats, with a Citi parser that fails a file with the description {@code holds} in it, with a
     * check that names line {@code lineNo} of the file.
     */
    public static FormatRegistry failing(String holds, int lineNo) {
        return registry(p -> !holds(p, holds) ? p
                : new ParsedFile(p.formatId(), p.parserVersion(), List.of(), List.of(),
                        List.of(Check.fail("stand-in", Severity.ERROR, "This file is no longer read.", lineNo)),
                        p.fileFacts()));
    }

    private static boolean holds(ParsedFile parsed, String description) {
        return parsed.observations().stream().anyMatch(o -> o.description().equals(description));
    }

    /** The four formats, with a Citi parser that gives {@code fix} of what the committed one reads. */
    private static FormatRegistry registry(UnaryOperator<ParsedFile> fix) {
        return new FormatRegistry(Formats.all().stream()
                .map(f -> f.id().equals(CitiCardCsv.ID) ? new FixedCiti(fix) : f).toList());
    }

    @Override
    public String id() {
        return citi.id();
    }

    @Override
    public int parserVersion() {
        return citi.parserVersion() + 1;
    }

    @Override
    public boolean cardPayment(String description, Map<String, String> attrs) {
        return citi.cardPayment(description, attrs);
    }

    @Override
    public boolean detect(FileProbe probe) {
        return citi.detect(probe);
    }

    @Override
    public ParsedFile parse(byte[] bytes) {
        ParsedFile fixed = fix.apply(citi.parse(bytes));
        return new ParsedFile(id(), parserVersion(), fixed.records(), fixed.observations(), fixed.checks(),
                fixed.fileFacts());
    }
}
