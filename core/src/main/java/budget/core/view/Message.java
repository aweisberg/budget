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

package budget.core.view;

/** A line for the user (05 §4). */
public record Message(Level level, String text) {
    public enum Level { INFO, WARN, ERROR }

    /** What a change says that left everything as it was. */
    public static final String UNCHANGED = "Nothing changed.";

    public Message {
        Need.present(level, "message level");
        Need.present(text, "message text");
    }

    public static Message info(String text) {
        return new Message(Level.INFO, text);
    }

    public static Message warn(String text) {
        return new Message(Level.WARN, text);
    }

    public static Message error(String text) {
        return new Message(Level.ERROR, text);
    }
}
