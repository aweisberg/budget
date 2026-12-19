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

/**
 * Claude gave no answer. The message is a sentence fit to show the user; {@code detail} is everything else
 * there is to know, for the log: the exit status and what the program printed.
 */
public final class AssistFailed extends Exception {
    private static final long serialVersionUID = 1L;

    private final String detail;

    public AssistFailed(String message, String detail) {
        super(message);
        this.detail = detail;
    }

    public AssistFailed(String message, String detail, Throwable cause) {
        super(message, cause);
        this.detail = detail;
    }

    public String detail() {
        return detail;
    }
}
