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

package budget.core.csv;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CsvRoundTripPropertyTest {
    private static final String[] PLAIN = {"a", "Z", "7", " ", ".", "-", "\t", "’", "é", "😀"};
    private static final String[] SPECIAL = {",", "\"", "\r", "\n", "\r\n", "\"\""};
    private static final String[] TERMINATORS = {"\r\n", "\n"};

    @Test
    void generatedFilesRoundTrip() {
        Random random = new Random(20261207L);
        for (int i = 0; i < 400; i++) {
            CsvFile file = generate(random);
            byte[] bytes = CsvWriter.write(file);
            int n = i;
            assertEquals(file, CsvReader.read(bytes), () -> "file " + n);
            assertArrayEquals(bytes, CsvWriter.write(CsvReader.read(bytes)), () -> "file " + n);
        }
    }

    private static CsvFile generate(Random random) {
        int recordCount = random.nextInt(9);
        List<CsvRecord> records = new ArrayList<>();
        int line = 1;
        for (int r = 0; r < recordCount; r++) {
            boolean last = r == recordCount - 1;
            List<CsvField> fields = new ArrayList<>();
            int fieldCount = 1 + random.nextInt(5);
            int newlines = 0;
            for (int f = 0; f < fieldCount; f++) {
                boolean quoted = random.nextInt(3) == 0;
                String value = value(random, quoted);
                newlines += (int) value.chars().filter(c -> c == '\n').count();
                fields.add(new CsvField(value, quoted));
            }
            String terminator = last && random.nextInt(3) == 0 ? "" : TERMINATORS[random.nextInt(2)];
            if (terminator.isEmpty() && fieldCount == 1 && !fields.get(0).quoted() && fields.get(0).value().isEmpty()) {
                terminator = "\n";
            }
            records.add(new CsvRecord(line, fields, terminator));
            line += newlines + (terminator.isEmpty() ? 0 : 1);
        }
        return new CsvFile(random.nextBoolean(), records);
    }

    private static String value(Random random, boolean quoted) {
        int length = random.nextInt(7);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            if (quoted && random.nextInt(3) == 0) {
                sb.append(SPECIAL[random.nextInt(SPECIAL.length)]);
            } else {
                sb.append(PLAIN[random.nextInt(PLAIN.length)]);
            }
        }
        return sb.toString();
    }
}
