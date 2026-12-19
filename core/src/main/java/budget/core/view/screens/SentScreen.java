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

package budget.core.view.screens;

import budget.core.app.AssistService.Shown;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code assist.shown} (03 §7.1): what asking Claude by hand would send now, the system prompt and the
 * prompt, each line as it is. Looking sends nothing. It is text and not a list, so a long line wraps and
 * the whole is sent at once: it is about at most as many transactions as one job.
 */
public final class SentScreen {
    private SentScreen() {}

    public static Screen build(Shown shown) {
        String about = Formatters.transactions(shown.transactions()) + " without a category"
                + (shown.more() == 0 ? "" : ", the newest: " + Formatters.number(shown.more()) + " more wait");
        return new Screen(Call.of(ClaudeNote.SHOWN), "What Claude would be sent", null, List.of(
                new Text(List.of(Cell.of("Asking Claude from the patterns screen would send exactly this now, "
                        + "about " + about + ". Looking at it sends nothing.", Style.MUTED))),
                part("System prompt", shown.system()),
                part("Prompt", shown.prompt())), List.of(), about);
    }

    private static Text part(String title, String text) {
        List<Cell> lines = new ArrayList<>(List.of(Cell.of(title, Style.STRONG)));
        text.lines().map(Cell::of).forEach(lines::add);
        return new Text(lines);
    }
}
