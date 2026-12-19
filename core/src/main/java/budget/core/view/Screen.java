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

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One screen (05 §5). {@code refresh} is null unless the core works on something the screen shows. Refuses a
 * key the terminal client keeps for itself and a key used twice on the screen, whatever the scopes, since a
 * terminal shows every action in one footer.
 * Arrows, PageUp, PageDown, Home and End cannot be written as an action key at all.
 */
public record Screen(Call source, String title, String subtitle, List<Block> blocks, List<Action> actions,
        String status, Refresh refresh) {
    /** The call a client makes once {@code after} seconds have passed with the screen on top and no form open. */
    public record Refresh(int after, Call call) {
        public Refresh {
            Need.rule(after > 0, "a refresh waits at least a second");
            Need.present(call, "refresh call");
        }
    }

    /** The keys the terminal client keeps: those of 05 §5.4, and the ones it moves and pages with (07 §3). */
    public static final Set<String> RESERVED_KEYS =
            Set.of("j", "k", "g", "G", "J", "K", "q", "r", "?", " ", "\t", "\u001b");

    private static final Map<String, String> KEY_NAMES = Map.of(" ", "space", "\t", "Tab", "\u001b", "Esc");

    public Screen {
        Need.present(source, "screen source");
        Need.present(title, "screen title");
        blocks = Need.list(blocks, "screen blocks");
        actions = Need.list(actions, "screen actions");
        Set<String> seen = new HashSet<>();
        for (Action a : actions) {
            String name = KEY_NAMES.getOrDefault(a.key(), a.key());
            Need.rule(!RESERVED_KEYS.contains(a.key()),
                    "action " + a.id() + ": key " + name + " is reserved by the terminal client (05 §5.4, 07 §3)");
            Need.rule(seen.add(a.key()), "action " + a.id() + ": key " + name + " is used twice on one screen");
        }
    }

    public Screen(Call source, String title, String subtitle, List<Block> blocks, List<Action> actions,
            String status) {
        this(source, title, subtitle, blocks, actions, status, null);
    }
}
