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

// Which fields of a list a width shows, how many of a screen's actions, and the size word for a width
// (05 §5.2, §7; 10 §5). Pure.

export const COMPACT_UNDER = 640;
export const WIDE_FROM = 1100;
// A list's fields join as columns in priority order, one for each this many CSS pixels of width. A column is
// one line and as wide as its text (app.css), which is what the number allows for: with one for each 130 the
// lists of the samples were wider than the window.
export const COLUMN = 160;
export const RECORD = ["title", "value", "subtitle", "status"];
// How many of a screen's actions its toolbar shows at each size. The others are behind `More`.
export const SHOWN = {compact: 3, regular: 6, wide: Infinity};

export function sizeFor(width) {
    if (width < COMPACT_UNDER) {
        return "compact";
    }
    return width < WIDE_FROM ? "regular" : "wide";
}

/** What the toolbar offers, in its order, as what it shows at this width and what `More` lists. */
export function toolbar(actions, width) {
    const room = SHOWN[sizeFor(width)];
    return actions.length > room ? [actions.slice(0, room), actions.slice(room)] : [actions, []];
}

/** The fields a two-line record shows, by role: the first field of each role but meta, and as the title the
 * first field of all when none has that role. */
export function roles(fields) {
    const out = {};
    fields.forEach((field, i) => {
        if (RECORD.includes(field?.role) && !(field.role in out)) {
            out[field.role] = i;
        }
    });
    if (fields.length && !("title" in out)) {
        out.title = 0;
    }
    return out;
}

/** The fields shown as columns at this width, as their indexes in the order the core sent them: as many as the
 * width has room for, by priority, and the title whatever its priority. Null under COMPACT_UNDER, where a list
 * is drawn as two-line records. */
export function columns(fields, width) {
    if (width < COMPACT_UNDER) {
        return null;
    }
    const priority = i => (Number.isFinite(fields[i]?.priority) ? fields[i].priority : 99);
    const order = fields.map((_, i) => i).sort((a, b) => priority(a) - priority(b) || a - b);
    const shown = new Set(order.slice(0, Math.max(1, Math.floor(width / COLUMN))));
    const places = roles(fields);
    if ("title" in places) {
        shown.add(places.title);
    }
    return [...shown].sort((a, b) => a - b);
}

/** Whether a group row is a bare heading, which spans the line, rather than a row of cells under the columns:
 * it lacks a cell for each field, or no more than one of its cells has text. */
export function heading(row, fields, cellText) {
    const cells = Array.isArray(row?.cells) ? row.cells : [];
    return row?.kind === "group"
        && (cells.length !== fields.length || cells.filter(cell => cellText(cell)).length <= 1);
}
