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

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * The transactions marked "what if I hadn't spent that" (03 §4.4), by key. They are here and nowhere else:
 * not in the database, the log, a snapshot or the authored file, so a core starts with none and every client
 * of a core sees the same ones. One is built where the services are, and requests that run at the same time
 * share it.
 *
 * <p>It holds keys and knows nothing of what they name. What may be marked, and that a mark on a transaction
 * which has stopped being a spend shows nowhere while that lasts, is {@link BrowseService}'s to say.
 */
public final class WhatIfMarks {
    private final Set<String> keys = new HashSet<>();

    /** Marks the transaction, or takes its mark away when it has one; whether it is marked now. */
    public synchronized boolean toggle(String key) {
        if (keys.remove(key)) {
            return false;
        }
        keys.add(key);
        return true;
    }

    public synchronized boolean holds(String key) {
        return keys.contains(key);
    }

    /** Every marked key, as they are now: a later change does not show in it. */
    public synchronized Set<String> keys() {
        return Set.copyOf(keys);
    }

    /** Takes the mark of each of these away; how many of them had one. */
    public synchronized int clear(Collection<String> marked) {
        int before = keys.size();
        keys.removeAll(marked);
        return before - keys.size();
    }
}
