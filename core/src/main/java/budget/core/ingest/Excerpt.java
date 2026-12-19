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

package budget.core.ingest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The lines of a file around the one a check names, for the import report and for the log. Lines are the
 * file's physical lines, whole, counted as {@code CsvReader} counts them: by {@code \n}, with the {@code \r}
 * of a CRLF line end and a byte order mark left out.
 */
public sealed interface Excerpt {
    /** How many lines are shown before the named line and after it, where the file has them. */
    int CONTEXT = 3;

    /** The excerpt as text, a line each. */
    List<String> text();

    static Excerpt of(byte[] bytes, int lineNo) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        List<String> file = new ArrayList<>(List.of((text.startsWith("\uFEFF") ? text.substring(1) : text)
                .split("\n", -1)));
        if (file.getLast().isEmpty()) {
            file.removeLast();
        }
        if (lineNo > file.size()) {
            return new PastEnd(lineNo, file.size());
        }
        int last = Math.min(file.size(), lineNo + CONTEXT);
        int width = Integer.toString(last).length();
        List<Line> lines = new ArrayList<>();
        for (int n = Math.max(1, lineNo - CONTEXT); n <= last; n++) {
            String line = file.get(n - 1);
            String number = Integer.toString(n);
            lines.add(new Line((n == lineNo ? "> " : "  ") + " ".repeat(width - number.length()) + number,
                    line.endsWith("\r") ? line.substring(0, line.length() - 1) : line, n == lineNo));
        }
        return new Lines(lines);
    }

    /**
     * One line of the file. {@code label} is its number, right-aligned to the widest of the excerpt, behind
     * {@code >} on the named line and two spaces on the others.
     */
    record Line(String label, String text, boolean named) {}

    record Lines(List<Line> lines) implements Excerpt {
        public Lines {
            lines = List.copyOf(lines);
        }

        @Override
        public List<String> text() {
            return lines.stream().map(l -> l.text().isEmpty() ? l.label() : l.label() + "  " + l.text()).toList();
        }
    }

    /** The check names a line the file does not have. */
    record PastEnd(int lineNo, int fileLines) implements Excerpt {
        public String sentence() {
            return "Line " + lineNo + " is past the end of the file, which has " + fileLines
                    + (fileLines == 1 ? " line." : " lines.");
        }

        @Override
        public List<String> text() {
            return List.of(sentence());
        }
    }
}
