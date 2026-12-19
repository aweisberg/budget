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

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Writes a {@link CsvFile} back to bytes. Refuses, with {@link IllegalArgumentException}, any file
 * that {@link CsvReader} would read back differently.
 */
public final class CsvWriter {
    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final String BYTE_ORDER_MARK = "\uFEFF";

    private CsvWriter() {}

    public static byte[] write(CsvFile file) {
        List<CsvRecord> records = file.records();
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < records.size(); r++) {
            CsvRecord record = records.get(r);
            boolean last = r == records.size() - 1;
            check(record, r, last, file.bom());
            List<CsvField> fields = record.fields();
            for (int f = 0; f < fields.size(); f++) {
                if (f > 0) {
                    sb.append(',');
                }
                CsvField field = fields.get(f);
                if (field.quoted()) {
                    sb.append('"').append(field.value().replace("\"", "\"\"")).append('"');
                } else {
                    sb.append(field.value());
                }
            }
            sb.append(record.terminator());
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(sb.length() + 3);
        if (file.bom()) {
            out.writeBytes(BOM);
        }
        out.writeBytes(encode(sb));
        return out.toByteArray();
    }

    private static void check(CsvRecord record, int index, boolean last, boolean bom) {
        String where = "record " + (index + 1) + ": ";
        String t = record.terminator();
        if (!t.equals("\r\n") && !t.equals("\n") && !t.isEmpty()) {
            throw new IllegalArgumentException(where + "terminator must be CRLF, LF or empty");
        }
        if (t.isEmpty() && !last) {
            throw new IllegalArgumentException(where + "only the last record may have no terminator");
        }
        List<CsvField> fields = record.fields();
        if (fields.isEmpty()) {
            throw new IllegalArgumentException(where + "a record needs at least one field");
        }
        if (t.isEmpty() && fields.size() == 1 && !fields.get(0).quoted() && fields.get(0).value().isEmpty()) {
            throw new IllegalArgumentException(where + "an empty last record with no terminator writes nothing");
        }
        for (CsvField field : fields) {
            if (field.quoted()) {
                continue;
            }
            String v = field.value();
            for (int i = 0; i < v.length(); i++) {
                char c = v.charAt(i);
                if (c == ',' || c == '"' || c == '\r' || c == '\n') {
                    throw new IllegalArgumentException(where + "unquoted field contains a comma, quote or line break");
                }
            }
        }
        if (index == 0 && !bom && !fields.get(0).quoted() && fields.get(0).value().startsWith(BYTE_ORDER_MARK)) {
            throw new IllegalArgumentException(where + "unquoted first field starts with a byte-order mark");
        }
    }

    private static byte[] encode(CharSequence text) {
        try {
            ByteBuffer buf = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(text));
            byte[] bytes = new byte[buf.remaining()];
            buf.get(bytes);
            return bytes;
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("text is not valid UTF-16 (unpaired surrogate)");
        }
    }
}
