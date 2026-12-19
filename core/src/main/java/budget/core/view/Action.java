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

/**
 * Something the user can do from a screen (05 §5.4). {@code key} is one character or {@code enter}.
 * {@code hint} is one sentence for someone who has not used the action: what happens when it is taken and,
 * where that is not plain, what it leaves alone. It says more than the label and is written where the label
 * is, once for an action that several screens offer.
 */
public record Action(String id, String label, String hint, Role role, String key, Scope scope, Call call) {
    /** The most characters of a hint: a client shows it on one line under the label, or as a tooltip. */
    public static final int HINT_MOST = 90;

    public enum Role { PRIMARY, NORMAL, DESTRUCTIVE, PREVIOUS, NEXT }

    public enum Scope { SCREEN, ROW, SELECTION }

    public Action {
        Need.present(id, "action id");
        Need.present(label, "action label");
        Need.hint(hint, "action");
        Need.present(role, "action role");
        Need.present(key, "action key");
        Need.present(scope, "action scope");
        Need.present(call, "action call");
        Need.rule(key.equals("enter") || key.codePointCount(0, key.length()) == 1,
                "action key must be one character or \"enter\"");
    }
}
