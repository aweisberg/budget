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
 * Final, formatted text, with an optional style and meter (05 §5.1). {@code NORMAL} is stored as no style,
 * so a cell with neither style nor meter is written as a bare string.
 */
public record Cell(String text, Style style, Double meter) {
    public Cell {
        Need.present(text, "cell text");
        if (style == Style.NORMAL) {
            style = null;
        }
        Need.rule(meter == null || (Double.isFinite(meter) && meter >= 0), "cell meter must be a finite number >= 0");
    }

    public static Cell of(String text) {
        return new Cell(text, null, null);
    }

    public static Cell of(String text, Style style) {
        return new Cell(text, style, null);
    }

    public static Cell meter(String text, double meter, Style style) {
        return new Cell(text, style, meter);
    }

    boolean bare() {
        return style == null && meter == null;
    }
}
