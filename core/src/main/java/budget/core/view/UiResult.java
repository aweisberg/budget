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

import static budget.core.model.Words.word;

import java.util.List;

/**
 * What every UI method returns (05 §4). {@code push} and {@code replace} carry a screen; the others do not.
 * {@code rows} is the answer to a list's {@code more} call (05 §12), with {@code none}.
 */
public record UiResult(Nav nav, Screen screen, Form form, Message message, Download download, Rows rows) {
    public enum Nav { PUSH, REPLACE, POP, RELOAD, NONE }

    /**
     * The rows that follow those a list has, and the call that answers the ones after these, null when
     * these are the last.
     */
    public record Rows(List<ListBlock.Row> rows, Call more) {
        public Rows {
            rows = Need.list(rows, "rows");
        }
    }

    public UiResult {
        Need.present(nav, "nav");
        boolean needsScreen = nav == Nav.PUSH || nav == Nav.REPLACE;
        Need.rule(needsScreen == (screen != null), needsScreen
                ? "nav " + word(nav) + " needs a screen"
                : "nav " + word(nav) + " carries no screen");
        Need.rule(rows == null || nav == Nav.NONE, "rows are answered with nav none");
    }

    /** The screen on top of the stack, or in place of its top where the call says {@code replace}. */
    public static UiResult shown(CallNav said, Screen screen) {
        return said == CallNav.REPLACE ? replace(screen) : push(screen);
    }

    public static UiResult rows(List<ListBlock.Row> rows, Call more) {
        return new UiResult(Nav.NONE, null, null, null, null, new Rows(rows, more));
    }

    public static UiResult push(Screen screen) {
        return new UiResult(Nav.PUSH, screen, null, null, null, null);
    }

    public static UiResult replace(Screen screen) {
        return new UiResult(Nav.REPLACE, screen, null, null, null, null);
    }

    public static UiResult pop() {
        return new UiResult(Nav.POP, null, null, null, null, null);
    }

    public static UiResult reload() {
        return new UiResult(Nav.RELOAD, null, null, null, null, null);
    }

    /** What a change answers: the screen it was made from is loaded again, under a line saying what happened. */
    public static UiResult said(String text) {
        return reload().withMessage(Message.info(text));
    }

    public static UiResult none() {
        return new UiResult(Nav.NONE, null, null, null, null, null);
    }

    public UiResult withForm(Form f) {
        return new UiResult(nav, screen, f, message, download, rows);
    }

    public UiResult withMessage(Message m) {
        return new UiResult(nav, screen, form, m, download, rows);
    }

    public UiResult withDownload(Download d) {
        return new UiResult(nav, screen, form, message, d, rows);
    }
}
