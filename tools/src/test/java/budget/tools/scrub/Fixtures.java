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

import budget.core.csv.CsvReader;
import budget.core.csv.CsvRecord;
import budget.core.model.Money;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Invented exports in the shapes of 01 §2–§5, and checks on scrubbed output. */
final class Fixtures {
    private Fixtures() {}

    /** The scrubber the tests run: the standard allow-list. */
    static Scrubber scrubber() {
        return new Scrubber(AllowList.standard());
    }

    /** A mapping that does what {@code inner} does. A test makes one that differs in what it overrides. */
    static class Wrapped implements Mapping {
        private final Mapping inner;

        Wrapped(Mapping inner) {
            this.inner = inner;
        }

        @Override
        public int shiftWeeks() {
            return inner.shiftWeeks();
        }

        @Override
        public long amount(long cents) {
            return inner.amount(cents);
        }

        @Override
        public String letters(String run) {
            return inner.letters(run);
        }

        @Override
        public String digits(String run) {
            return inner.digits(run);
        }
    }

    static byte[] key() {
        return filled(32, 0x11);
    }

    static byte[] otherKey() {
        return filled(32, 0x22);
    }

    static final String BOFA = String.join("\r\n",
            "Description,,Summary Amt.",
            "Beginning balance as of 04/01/2026,,\"1,520.40\"",
            "Total credits,,\"2,750.00\"",
            "Total debits,,\"-1,487.09\"",
            "Ending balance as of 04/30/2026,,\"2,783.31\"",
            "",
            "Date,Description,Amount,Running Bal.",
            "04/01/2026,Beginning balance as of 04/01/2026,,\"1,520.40\"",
            "04/02/2026,\"OSPREY TELECOM DES:billpay ID:#55120934 INDN:Morgan T Example CO ID:E800331122 WEB\","
                    + "\"-120.00\",\"1,400.40\"",
            "04/06/2026,\"Check 2207\",\"-650.00\",\"750.40\"",
            "04/10/2026,\"QUILLFEATHER WORKS DES:PAYROLL ID:880213 INDN:Morgan T Example CO ID:7700441155 PPD\","
                    + "\"2,750.00\",\"3,500.40\"",
            "04/12/2026,\"BRINDLE CARD SVCS DES:AUTOPAY ID:993104 INDN:Morgan T Example CO ID:4400912277 WEB\","
                    + "\"-612.09\",\"2,888.31\"",
            "04/14/2026,\"Zelle payment to Casey Example Conf# T0ZK44817\",\"-45.00\",\"2,843.31\"",
            "04/20/2026,\"BKOFAMERICA ATM 04/20 #000009921 WITHDRWL FENWICK PA\",\"-60.00\",\"2,783.31\"")
            + "\r\n";

    static final String CITI = String.join("\n",
            "Status,Date,Description,Debit,Credit",
            "Cleared,04/28/2026,\"MARIGOLD GROCERS ASHBOURNE VT\",23.10,",
            "Cleared,04/28/2026,\"MARIGOLD GROCERS ASHBOURNE VT\",23.10,",
            "Cleared,04/25/2026,\"Thistledown Books Fenwick PA null XXXXXXXXXXXX5521\",18.75,",
            "Cleared,04/14/2026,\"AUTOPAY 993104558821904RAUTOPAY AUTO-PMT\",,-612.09",
            "Cleared,04/03/2026,\"GLIMMERWAY, LLC 8885550199 VT\",,-31.40")
            + "\n";

    static final String ROBINHOOD = String.join("\n",
            "Date,Time,Cardholder,Amount,Points,Balance,Status,Type,Merchant,Description",
            "2026-04-29,\"9:15 AM\",\"Morgan T Example\",7.80,23,,Pending,Purchase,Juniper’s Deli,",
            "2026-04-27,\"6:02 PM\",\"Casey Example\",42.00,126,876.45,Posted,Purchase,Brindlewood,"
                    + "\"Brindlewood.com*KESTRELPRINTS FENWICK PA\"",
            "2026-04-26,\"1:30 PM\",\"Casey Example\",-15.20,-46,834.45,Posted,Refund,\"Refund: Ashgrove Pharmacy\","
                    + "\"ASHGROVE PHARMACY #2204 ASHBOURNE VT\"",
            "2026-04-24,\"11:47 AM\",\"Morgan T Example\",310.00,0,,Declined,Purchase,\"Corvid Supply\",",
            "2026-04-20,\"4:05 AM\",\"Morgan T Example\",-1000.00,0,849.65,Posted,Payment,Payment,"
                    + "\"PAYMENT - THANK YOU\"",
            "2026-04-15,\"2:00 PM\",\"Morgan T Example\",12.30,37,1849.65,Posted,Purchase,\"Juniper’s Deli\","
                    + "\"JUNIPERS DELI ASHBOURNE VT\"",
            "2026-04-15,\"2:00 PM\",\"Morgan T Example\",12.30,37,1837.35,Posted,Purchase,\"Juniper’s Deli\","
                    + "\"JUNIPERS DELI ASHBOURNE VT\"")
            + "\n";

    /** No final newline. */
    static final String APPLE = String.join("\n",
            "Transaction Date,Clearing Date,Description,Merchant,Category,Type,Amount (USD),Purchased By",
            "04/30/2026,04/30/2026,\"ACH DEPOSIT INTERNET TRANSFER FROM ACCOUNT ENDING IN 7310\","
                    + "\"Ach Deposit Internet Transfer From Account Ending In 7310\",\"Payment\",\"Payment\",\"-88.40\","
                    + "\"Morgan Example\"",
            "04/22/2026,04/23/2026,\"HERONSGATE TRANSIT 44 BIRCH AVE FENWICK 19380 PA USA\",\"Heronsgate Transit\","
                    + "\"Transportation\",\"Purchase\",\"30.00\",\"Morgan Example\"",
            "04/22/2026,04/23/2026,\"HERONSGATE TRANSIT 44 BIRCH AVE FENWICK 19380 PA USA\",\"Heronsgate Transit\","
                    + "\"Transportation\",\"Purchase\",\"30.00\",\"Morgan Example\"",
            "04/11/2026,04/11/2026,\"DAILY CASH ADJUSTMENT\",\"Daily Cash Adjustment\",\"Debit\",\"Debit\",\"0.62\","
                    + "\"Morgan Example\"",
            "04/05/2026,04/07/2026,\"GLIMMERWAY, LLC 3 CEDAR CT ASHBOURNE 05101 VT USA\",\"Glimmerway, LLC\","
                    + "\"Shopping\",\"Credit\",\"-31.40\",\"Morgan Example\"");

    /** Every invented name in the fixtures, as letter runs of four or more. */
    static final List<String> NAMES = List.of(
            "OSPREY", "TELECOM", "Morgan", "Example", "QUILLFEATHER", "WORKS", "BRINDLE", "SVCS", "Casey",
            "FENWICK", "MARIGOLD", "GROCERS", "ASHBOURNE", "Thistledown", "Books", "GLIMMERWAY", "Juniper",
            "Deli", "JUNIPERS", "Brindlewood", "KESTRELPRINTS", "Ashgrove", "Pharmacy", "Corvid", "Supply",
            "HERONSGATE", "TRANSIT", "BIRCH", "CEDAR", "billpay", "PAYROLL");

    static ExportFile file(String name, String text) {
        return new ExportFile(name, text.getBytes(StandardCharsets.UTF_8));
    }

    static List<ExportFile> all() {
        return List.of(
                file("bofa.csv", BOFA), file("citi.csv", CITI), file("robinhood.csv", ROBINHOOD), file("apple.csv", APPLE));
    }

    static ExportFile withBom(ExportFile f) {
        byte[] b = f.bytes();
        byte[] out = new byte[b.length + 3];
        out[0] = (byte) 0xEF;
        out[1] = (byte) 0xBB;
        out[2] = (byte) 0xBF;
        System.arraycopy(b, 0, out, 3, b.length);
        return new ExportFile(f.name(), out);
    }

    static ExportFile named(List<ExportFile> files, String name) {
        return files.stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow();
    }

    static List<CsvRecord> records(ExportFile f) {
        return CsvReader.read(f.bytes()).records();
    }

    static String cell(List<CsvRecord> recs, int record, int field) {
        return recs.get(record).fields().get(field).value();
    }

    static String text(ExportFile f) {
        return new String(f.bytes(), StandardCharsets.UTF_8);
    }

    /** Lower-cased letter runs of a file. */
    static List<String> letterRuns(ExportFile f) {
        List<String> runs = new ArrayList<>();
        for (Runs.Run r : Runs.split(text(f))) {
            if (r.kind() == Runs.Kind.LETTERS) {
                runs.add(r.text().toLowerCase(Locale.ROOT));
            }
        }
        return runs;
    }

    /** The five self-checks of 01 §2. */
    static void assertBofaChecks(ExportFile f) {
        List<CsvRecord> recs = records(f);
        long begin = Money.parseCents(cell(recs, 1, 2));
        long credits = Money.parseCents(cell(recs, 2, 2));
        long debits = Money.parseCents(cell(recs, 3, 2));
        long ending = Money.parseCents(cell(recs, 4, 2));
        String beginDate = cell(recs, 1, 0).substring("Beginning balance as of ".length());
        assertEquals(beginDate, cell(recs, 7, 0), "check 4: date");
        assertEquals("Beginning balance as of " + beginDate, cell(recs, 7, 1));
        long balance = Money.parseCents(cell(recs, 7, 3));
        assertEquals(begin, balance, "check 4: balance");
        long sum = 0;
        long pos = 0;
        long neg = 0;
        String lastDate = cell(recs, 7, 0);
        for (int i = 8; i < recs.size(); i++) {
            long a = Money.parseCents(cell(recs, i, 2));
            sum += a;
            if (a > 0) {
                pos += a;
            } else {
                neg += a;
            }
            balance += a;
            assertEquals(balance, Money.parseCents(cell(recs, i, 3)), "check 3 at record " + i);
            String d = cell(recs, i, 0);
            assertTrue(sortable(d).compareTo(sortable(lastDate)) >= 0, "check 5");
            lastDate = d;
        }
        assertEquals(ending, begin + sum, "check 1");
        assertEquals(credits, pos, "check 2: credits");
        assertEquals(debits, neg, "check 2: debits");
    }

    private static String sortable(String mmddyyyy) {
        return mmddyyyy.substring(6) + mmddyyyy.substring(0, 2) + mmddyyyy.substring(3, 5);
    }

    /** Over posted rows in chronological order, previous balance plus amount equals the balance. */
    static void assertRobinhoodChain(ExportFile f) {
        List<CsvRecord> recs = records(f);
        Long previous = null;
        for (int i = recs.size() - 1; i >= 1; i--) {
            if (!cell(recs, i, 6).equals("Posted")) {
                assertEquals("", cell(recs, i, 5));
                continue;
            }
            long balance = Money.parseCents(cell(recs, i, 5));
            if (previous != null) {
                assertEquals(balance, previous + Money.parseCents(cell(recs, i, 3)), "chain at record " + i);
            }
            previous = balance;
        }
        assertFalse(previous == null, "no posted rows");
    }

    private static byte[] filled(int n, int value) {
        byte[] b = new byte[n];
        Arrays.fill(b, (byte) value);
        return b;
    }
}
