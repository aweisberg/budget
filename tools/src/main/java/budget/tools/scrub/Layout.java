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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One export format of 01 §2–§5: the role of every column, the number style, and the fixed text a
 * file of this format starts with.
 *
 * @param detectLine the exact first line that claims a file for this layout
 * @param fixedTexts preamble text other than the header (BofA only)
 */
public record Layout(
        String name,
        Format format,
        List<Column> columns,
        boolean groupedNumbers,
        List<String> detectLine,
        List<String> fixedTexts) {

    public enum Format { BOFA, CITI, ROBINHOOD, APPLE }

    public record Column(String name, Role role) {}

    public Layout {
        columns = List.copyOf(columns);
        detectLine = List.copyOf(detectLine);
        fixedTexts = List.copyOf(fixedTexts);
    }

    static final String BEGIN = "Beginning balance as of ";
    static final String CREDITS = "Total credits";
    static final String DEBITS = "Total debits";
    static final String ENDING = "Ending balance as of ";
    /** Column names for the BofA summary lines, taken from its first line. */
    static final List<String> BOFA_PREAMBLE_COLUMNS = List.of("Description", "#2", "Summary Amt.");

    private static final Role.Date US_DATE = new Role.Date("MM/dd/uuuu");
    private static final Role TEXT = new Role.Text();
    private static final Role AMOUNT = new Role.Amount();
    private static final Role BALANCE = new Role.Derived(false);

    public static final Layout BOFA = new Layout(
            "bofa-checking-csv",
            Format.BOFA,
            List.of(col("Date", US_DATE), col("Description", TEXT), col("Amount", AMOUNT), col("Running Bal.", BALANCE)),
            true,
            List.of("Description", "", "Summary Amt."),
            List.of(BEGIN, CREDITS, DEBITS, ENDING));

    public static final Layout CITI = new Layout(
            "citi-card-csv",
            Format.CITI,
            List.of(
                    col("Status", new Role.Enumerated(Set.of("Cleared"))),
                    col("Date", US_DATE),
                    col("Description", TEXT),
                    col("Debit", AMOUNT),
                    col("Credit", AMOUNT)),
            false,
            List.of("Status", "Date", "Description", "Debit", "Credit"),
            List.of());

    public static final Layout ROBINHOOD = new Layout(
            "robinhood-card-csv",
            Format.ROBINHOOD,
            List.of(
                    col("Date", new Role.Date("uuuu-MM-dd")),
                    col("Time", new Role.Time()),
                    col("Cardholder", TEXT),
                    col("Amount", AMOUNT),
                    col("Points", new Role.Derived(true)),
                    col("Balance", BALANCE),
                    col("Status", new Role.Enumerated(Set.of("Posted", "Pending", "Declined", "Other"))),
                    col("Type", new Role.Enumerated(Set.of("Purchase", "Refund", "Payment", "Fee", "Other"))),
                    col("Merchant", TEXT),
                    col("Description", TEXT)),
            false,
            List.of("Date", "Time", "Cardholder", "Amount", "Points", "Balance", "Status", "Type", "Merchant",
                    "Description"),
            List.of());

    public static final Layout APPLE = new Layout(
            "apple-card-csv",
            Format.APPLE,
            List.of(
                    col("Transaction Date", US_DATE),
                    col("Clearing Date", US_DATE),
                    col("Description", TEXT),
                    col("Merchant", TEXT),
                    col("Category", TEXT),
                    col("Type", new Role.Enumerated(Set.of("Purchase", "Debit", "Payment", "Credit"))),
                    col("Amount (USD)", AMOUNT),
                    col("Purchased By", TEXT)),
            false,
            List.of("Transaction Date", "Clearing Date", "Description", "Merchant", "Category", "Type",
                    "Amount (USD)", "Purchased By"),
            List.of());

    public static final List<Layout> ALL = List.of(BOFA, CITI, ROBINHOOD, APPLE);

    private static Column col(String name, Role role) {
        return new Column(name, role);
    }

    public List<String> header() {
        return columns.stream().map(Column::name).toList();
    }

    public int index(String column) {
        int i = header().indexOf(column);
        if (i < 0) {
            throw new IllegalArgumentException("layout has no such column");
        }
        return i;
    }

    /** Lower-cased letter runs of the header, preamble and enumerations: the layout's own words. */
    public Set<String> structuralWords() {
        List<String> texts = new ArrayList<>(header());
        texts.addAll(detectLine);
        texts.addAll(fixedTexts);
        for (Column c : columns) {
            if (c.role() instanceof Role.Enumerated e) {
                texts.addAll(e.values());
            }
        }
        Set<String> words = new HashSet<>();
        for (String t : texts) {
            for (Runs.Run run : Runs.split(t)) {
                if (run.kind() == Runs.Kind.LETTERS) {
                    words.add(run.text().toLowerCase(Locale.ROOT));
                }
            }
        }
        return Set.copyOf(words);
    }
}
