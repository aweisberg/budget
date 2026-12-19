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

/**
 * Stops a run. The message is built only from the file name, line, column name and a fixed
 * problem text, so it can never carry cell text, tokens or amounts.
 */
public final class ScrubException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String file;
    private final int lineNo;
    private final String column;
    private final boolean selfCheck;

    /** {@code file} and {@code column} may be null and {@code lineNo} 0 when they do not apply. */
    ScrubException(String file, int lineNo, String column, String problem) {
        this(file, lineNo, column, problem, false);
    }

    private ScrubException(String file, int lineNo, String column, String problem, boolean selfCheck) {
        super(message(file, lineNo, column, problem));
        this.file = file;
        this.lineNo = lineNo;
        this.column = column;
        this.selfCheck = selfCheck;
    }

    /** The stop of the self check: something of the input is in the output at this place. */
    static ScrubException selfCheck(String file, int lineNo, String column, String problem) {
        return new ScrubException(file, lineNo, column, "self check: " + problem, true);
    }

    private static String message(String file, int lineNo, String column, String problem) {
        StringBuilder sb = new StringBuilder();
        if (file != null) {
            sb.append(file);
        }
        if (lineNo > 0) {
            sb.append(sb.isEmpty() ? "" : ", ").append("line ").append(lineNo);
        }
        if (column != null) {
            sb.append(sb.isEmpty() ? "" : ", ").append("column ").append(column);
        }
        return sb.isEmpty() ? problem : sb.append(": ").append(problem).toString();
    }

    public String file() {
        return file;
    }

    public int lineNo() {
        return lineNo;
    }

    public String column() {
        return column;
    }

    /** Whether it was the self check that stopped the run, and no fault of the input. */
    public boolean selfCheck() {
        return selfCheck;
    }
}
