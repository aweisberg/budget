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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class IdentityRunTest {
    private final Scrubber scrubber = Fixtures.scrubber();

    @Test
    void everyFormatComesBackByteForByte() {
        List<ExportFile> in = Fixtures.all();
        List<ExportFile> out = scrubber.identity(in);
        assertEquals(in.size(), out.size());
        for (int i = 0; i < in.size(); i++) {
            assertEquals(in.get(i).name(), out.get(i).name());
            assertArrayEquals(in.get(i).bytes(), out.get(i).bytes(), in.get(i).name());
        }
    }

    @Test
    void fixturesHaveTheShapesTheBriefAsksFor() {
        assertTrue(Fixtures.BOFA.contains("\r\n") && Fixtures.BOFA.contains("\"1,520.40\""));
        assertTrue(!Fixtures.APPLE.endsWith("\n"));
        assertTrue(Fixtures.ROBINHOOD.contains("’") && Fixtures.ROBINHOOD.contains(",Pending,")
                && Fixtures.ROBINHOOD.contains(",Declined,"));
    }

    @Test
    void byteOrderMarkIsKept() {
        ExportFile in = Fixtures.withBom(Fixtures.file("robinhood.csv", Fixtures.ROBINHOOD));
        ExportFile out = scrubber.identity(List.of(in)).get(0);
        assertArrayEquals(in.bytes(), out.bytes());
        assertEquals((byte) 0xEF, out.bytes()[0]);
    }

    @Test
    void bofaWithOnlyTheBeginningBalanceRow() {
        String text = String.join("\r\n",
                "Description,,Summary Amt.",
                "Beginning balance as of 05/01/2026,,\"12,000.00\"",
                "Total credits,,\"0.00\"",
                "Total debits,,\"0.00\"",
                "Ending balance as of 05/31/2026,,\"12,000.00\"",
                "",
                "Date,Description,Amount,Running Bal.",
                "05/01/2026,Beginning balance as of 05/01/2026,,\"12,000.00\"") + "\r\n";
        ExportFile in = Fixtures.file("quiet.csv", text);
        assertEquals(text, new String(scrubber.identity(List.of(in)).get(0).bytes(), StandardCharsets.UTF_8));
    }
}
