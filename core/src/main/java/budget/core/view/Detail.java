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

import java.util.List;

/** Labelled values in groups, for one record (05 §5.2 {@code detail}). */
public record Detail(List<Group> groups) implements Block {
    public Detail {
        groups = Need.list(groups, "detail groups");
    }

    public record Group(String title, List<Item> items) {
        public Group {
            items = Need.list(items, "detail items");
        }
    }

    public record Item(String label, Cell value) {
        public Item {
            Need.present(label, "detail label");
            Need.present(value, "detail value");
        }
    }
}
