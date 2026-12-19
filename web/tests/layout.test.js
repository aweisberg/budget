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

import {COLUMN, SHOWN, columns, heading, roles, sizeFor, toolbar} from "../layout.js";
import {equal, test} from "./runner.js";
import {LIST} from "./support.js";

const text = cell => (typeof cell === "string" ? cell : cell.text);
const names = (fields, width) => columns(fields, width)?.map(i => fields[i].name).join("") ?? null;

test("the toolbar shows 3 actions at compact, 6 at regular and all at wide, and the rest are behind More", () => {
    const actions = Array.from({length: 8}, (_, n) => `a${n}`);
    equal(SHOWN, {compact: 3, regular: 6, wide: Infinity});
    equal([390, 639, 640, 1099, 1100].map(width => toolbar(actions, width).map(part => part.length)),
          [[3, 5], [3, 5], [6, 2], [6, 2], [8, 0]]);
    equal([toolbar(actions.slice(0, 3), 390), toolbar(actions.slice(0, 4), 390), toolbar([], 390)],
          [[["a0", "a1", "a2"], []], [["a0", "a1", "a2"], ["a3"]], [[], []]]);
    equal(toolbar(actions.slice(0, 6), 800)[1], []);
});

test("the size words at their boundaries", () => {
    equal([0, 390, 639, 640, 1099, 1100, 3000].map(sizeFor),
          ["compact", "compact", "compact", "regular", "regular", "wide", "wide"]);
});

test("under 640 a list has no columns, and from there one for each 160 pixels, by priority", () => {
    equal([390, 639].map(width => names(LIST.fields, width)), [null, null]);
    equal([640, 5 * COLUMN - 1, 5 * COLUMN, 2000].map(width => names(LIST.fields, width)),
          ["macd", "macd", "macdn", "macdn"]);
});

test("the fields that join are those of the best priority, in the order the core sent them", () => {
    const fields = [{name: "n", role: "meta", priority: 5}, {name: "a", role: "value", priority: 2},
                    {name: "x", role: "meta"}, {name: "m", role: "title", priority: 9},
                    {name: "c", role: "subtitle", priority: 2}, {name: "d", role: "status", priority: 1},
                    {name: "e", role: "meta", priority: 6}, {name: "f", role: "meta", priority: 7}];
    equal([640, 5 * COLUMN, 6 * COLUMN, 2000].map(width => names(fields, width)),
          ["namcd", "namcde", "namcdef", "naxmcdef"]);
});

test("a title of the last priority is a column all the same, and no fields are no columns", () => {
    const fields = [..."abcde"].map((name, n) => ({name, role: "meta", priority: n}));
    equal(names([...fields, {name: "t", role: "title", priority: 50}], 640), "abcdt");
    equal(names(fields, 640), "abcd");
    equal(columns([], 800), []);
});

test("the roles of a two-line record", () => {
    equal(roles(LIST.fields), {title: 0, value: 1, subtitle: 2, status: 3});
    equal(roles([{role: "meta"}, {role: "value"}, {role: "value"}, null]), {title: 0, value: 1});
    equal(roles([]), {});
});

test("a group row is a heading when it lacks cells or has at most one with text", () => {
    const group = cells => ({kind: "group", cells});
    equal([group(["March", "", "", "", ""]), group(["March", "$5.00", "", "", ""]), group(["March"]), group([]),
           {kind: "group"}, {kind: "total", cells: ["Total"]}, LIST.rows[1]]
        .map(row => heading(row, LIST.fields, text)), [true, false, true, true, true, false, false]);
});
