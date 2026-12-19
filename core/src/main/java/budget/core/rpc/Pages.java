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

package budget.core.rpc;

import budget.core.app.Page;
import budget.core.view.screens.Paging;

/** The pages of the lists that page (05 §12), each of {@code size} rows. */
record Pages(int size) {
    Pages {
        if (size < 1) {
            throw new IllegalArgumentException("a page holds a row or more");
        }
    }

    /** The page a screen is sent with. */
    Page first() {
        return Page.first(size);
    }

    /**
     * The page a {@code more} call asks for. The core writes {@code after} itself, and always as a whole
     * number of pages, so anything else is a call that was changed on its way.
     */
    Page after(Integer after) {
        if (after == null || after < size || after % size != 0) {
            throw new InvalidParams(Paging.AFTER);
        }
        return new Page(after, size);
    }
}
