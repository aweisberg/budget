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

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Builds invented exports of any length whose balances and totals hold. */
final class SampleFixtures {
    private SampleFixtures() {}

    static final DateTimeFormatter US = DateTimeFormatter.ofPattern("MM/dd/uuuu", Locale.ROOT);
    static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.ROOT);

    record BofaRow(LocalDate date, String description, long cents) {}

    /** Rows oldest first; the preamble and balances are computed from them. */
    static String bofa(LocalDate begin, LocalDate end, long beginCents, List<BofaRow> rows) {
        long balance = beginCents;
        long credits = 0;
        long debits = 0;
        List<String> lines = new ArrayList<>();
        for (BofaRow r : rows) {
            balance += r.cents();
            if (r.cents() > 0) {
                credits += r.cents();
            } else {
                debits += r.cents();
            }
            lines.add(US.format(r.date()) + ",\"" + r.description() + "\",\"" + Cells.formatMoney(r.cents(), true)
                    + "\",\"" + Cells.formatMoney(balance, true) + "\"");
        }
        List<String> all = new ArrayList<>(List.of(
                "Description,,Summary Amt.",
                "Beginning balance as of " + US.format(begin) + ",,\"" + Cells.formatMoney(beginCents, true) + "\"",
                "Total credits,,\"" + Cells.formatMoney(credits, true) + "\"",
                "Total debits,,\"" + Cells.formatMoney(debits, true) + "\"",
                "Ending balance as of " + US.format(end) + ",,\"" + Cells.formatMoney(balance, true) + "\"",
                "",
                "Date,Description,Amount,Running Bal.",
                US.format(begin) + ",Beginning balance as of " + US.format(begin) + ",,\""
                        + Cells.formatMoney(beginCents, true) + "\""));
        all.addAll(lines);
        return String.join("\r\n", all) + "\r\n";
    }

    /** Rows newest first. */
    static String citi(List<String> rows) {
        return "Status,Date,Description,Debit,Credit\n" + String.join("\n", rows) + "\n";
    }

    static String citiRow(LocalDate date, String description, long debitCents, long creditCents) {
        return "Cleared," + US.format(date) + ",\"" + description + "\","
                + (debitCents == 0 ? "" : Cells.formatMoney(debitCents, false)) + ","
                + (creditCents == 0 ? "" : Cells.formatMoney(creditCents, false));
    }

    record RhRow(LocalDate date, String time, String holder, long cents, String status, String type, String merchant,
            String description) {}

    /** Rows newest first; balances of posted rows chain up from {@code openingCents}; points are cents / 100. */
    static String robinhood(long openingCents, List<RhRow> rows) {
        String[] lines = new String[rows.size()];
        long balance = openingCents;
        for (int i = rows.size() - 1; i >= 0; i--) {
            RhRow r = rows.get(i);
            boolean posted = r.status().equals("Posted");
            if (posted) {
                balance += r.cents();
            }
            lines[i] = ISO.format(r.date()) + ",\"" + r.time() + "\",\"" + r.holder() + "\","
                    + Cells.formatMoney(r.cents(), false) + "," + (r.cents() / 100) + ","
                    + (posted ? Cells.formatMoney(balance, false) : "") + "," + r.status() + "," + r.type() + ","
                    + r.merchant() + "," + (posted ? "\"" + r.description() + "\"" : "");
        }
        return "Date,Time,Cardholder,Amount,Points,Balance,Status,Type,Merchant,Description\n"
                + String.join("\n", lines) + "\n";
    }

    static RhRow purchase(LocalDate date, String time, long cents, String merchant) {
        return new RhRow(date, time, "Morgan Example", cents, "Posted", "Purchase", merchant,
                merchant.toUpperCase(Locale.ROOT) + " FENWICK PA");
    }

    /** Rows newest first; no final newline. */
    static String apple(List<String> rows) {
        return "Transaction Date,Clearing Date,Description,Merchant,Category,Type,Amount (USD),Purchased By\n"
                + String.join("\n", rows);
    }

    static String appleRow(LocalDate date, String description, String type, long cents) {
        return US.format(date) + "," + US.format(date.plusDays(1)) + ",\"" + description + "\",\"Heronsgate\","
                + "\"Other\",\"" + type + "\",\"" + Cells.formatMoney(cents, false) + "\",\"Morgan Example\"";
    }

    /** Every {@code step} days from {@code first} to {@code last}, oldest first. */
    static List<LocalDate> days(LocalDate first, LocalDate last, int step) {
        List<LocalDate> d = new ArrayList<>();
        for (LocalDate x = first; !x.isAfter(last); x = x.plusDays(step)) {
            d.add(x);
        }
        return d;
    }

    /** One file of each layout, one row every {@code step} days over the span, all rows of one shape per layout. */
    static List<ExportFile> span(LocalDate first, LocalDate last, int step) {
        List<LocalDate> d = days(first, last, step);
        List<BofaRow> bofa = new ArrayList<>();
        List<String> citi = new ArrayList<>();
        List<RhRow> rh = new ArrayList<>();
        List<String> apple = new ArrayList<>();
        for (int i = 0; i < d.size(); i++) {
            bofa.add(new BofaRow(d.get(i), "Check " + (3100 + i), -(1000 + i)));
            citi.add(0, citiRow(d.get(i), "MARIGOLD GROCERS ASHBOURNE VT", 2000 + i, 0));
            rh.add(0, purchase(d.get(i), "2:15 PM", 3000 + i, "Brindlewood"));
            apple.add(0, appleRow(d.get(i), "HERONSGATE TRANSIT FENWICK PA USA", "Purchase", 4000 + i));
        }
        return List.of(
                Fixtures.file("bofa.csv", bofa(first, last, 500_000, bofa)),
                Fixtures.file("citi.csv", citi(citi)),
                Fixtures.file("robinhood.csv", robinhood(10_000, rh)),
                Fixtures.file("apple.csv", apple(apple)));
    }
}
