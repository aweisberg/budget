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

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Strict RFC 4180-style reader over UTF-8 bytes. Physical lines are counted by {@code \n}; a lone
 * {@code \r} is allowed only inside a quoted field.
 */
public final class CsvReader {
    private final String text;
    private int pos;
    private int line = 1;

    private CsvReader(String text) {
        this.text = text;
    }

    public static CsvFile read(byte[] bytes) {
        boolean bom = bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF;
        int offset = bom ? 3 : 0;
        return new CsvFile(bom, new CsvReader(decode(bytes, offset)).records());
    }

    private static String decode(byte[] bytes, int offset) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer in = ByteBuffer.wrap(bytes, offset, bytes.length - offset);
        CharBuffer out = CharBuffer.allocate(bytes.length - offset);
        CoderResult result = decoder.decode(in, out, true);
        if (result.isError()) {
            throw new CsvFormatException(lineAt(bytes, in.position()), "malformed UTF-8");
        }
        result = decoder.flush(out);
        if (result.isError()) {
            throw new CsvFormatException(lineAt(bytes, in.position()), "malformed UTF-8");
        }
        return out.flip().toString();
    }

    private static int lineAt(byte[] bytes, int end) {
        int n = 1;
        for (int i = 0; i < end; i++) {
            if (bytes[i] == '\n') {
                n++;
            }
        }
        return n;
    }

    private List<CsvRecord> records() {
        List<CsvRecord> records = new ArrayList<>();
        while (pos < text.length()) {
            int startLine = line;
            List<CsvField> fields = new ArrayList<>();
            String terminator;
            while (true) {
                fields.add(pos < text.length() && text.charAt(pos) == '"' ? quoted() : unquoted());
                if (pos == text.length()) {
                    terminator = "";
                    break;
                }
                char c = text.charAt(pos);
                if (c == ',') {
                    pos++;
                } else if (c == '\n') {
                    terminator = "\n";
                    pos++;
                    line++;
                    break;
                } else if (c == '\r' && pos + 1 < text.length() && text.charAt(pos + 1) == '\n') {
                    terminator = "\r\n";
                    pos += 2;
                    line++;
                    break;
                } else if (c == '\r') {
                    throw new CsvFormatException(line, "carriage return without line feed outside quotes");
                } else {
                    throw new CsvFormatException(line, "text after closing quote");
                }
            }
            records.add(new CsvRecord(startLine, fields, terminator));
        }
        return records;
    }

    private CsvField unquoted() {
        int start = pos;
        while (pos < text.length()) {
            char c = text.charAt(pos);
            if (c == ',' || c == '\n' || c == '\r') {
                break;
            }
            if (c == '"') {
                throw new CsvFormatException(line, "quote inside unquoted field");
            }
            pos++;
        }
        return new CsvField(text.substring(start, pos), false);
    }

    private CsvField quoted() {
        int openLine = line;
        pos++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos == text.length()) {
                throw new CsvFormatException(openLine, "end of input inside quoted field");
            }
            char c = text.charAt(pos++);
            if (c == '"') {
                if (pos < text.length() && text.charAt(pos) == '"') {
                    sb.append('"');
                    pos++;
                } else {
                    return new CsvField(sb.toString(), true);
                }
            } else {
                if (c == '\n') {
                    line++;
                }
                sb.append(c);
            }
        }
    }
}
