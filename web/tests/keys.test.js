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

import {cursorRows} from "../controller.js";
import {EVERYWHERE, MOVING, PAGES, SCROLLS, STEPS, actionFor, keyOf, lists, moves, nextList, target,
        written} from "../keys.js";
import {equal, ok, test} from "./runner.js";
import {action, call, goldens, listing, row, screen} from "./support.js";

const ids = (...names) => names.map(name => row(name));
// Two lists of three rows with a text between them, and after them a list that cannot be selected from.
const TWO = screen("ui.home", [listing(ids("a", "b", "c")), {type: "text", lines: ["between"]},
                               listing(ids("d", "e", "f")), listing(ids("x"), "none")]);
/** The rows the cursor is on after each of the keys, from the row given. */
function walk(s, from, keys, page = 2) {
    let at = from;
    return keys.map(key => {
        at = target(s, at, key, page) ?? at;
        return at;
    });
}

test("a key is called as the terminal client calls it, or by the character it types", () => {
    const named = (key, shiftKey = false) => keyOf({key, shiftKey});
    equal(["ArrowUp", "ArrowDown", "PageUp", "PageDown", "Home", "End", "Enter", "Escape", "Tab", "j", " ", "é"]
              .map(key => named(key)),
          ["up", "down", "pageup", "pagedown", "home", "end", "enter", "esc", "tab", "j", " ", "é"]);
    equal([named("ArrowUp", true), named("ArrowDown", true), named("Tab", true), named("G", true), named("?", true),
           named("Enter", true)], ["shiftup", "shiftdown", "btab", "G", "?", "enter"]);
    equal(["Shift", "Meta", "F5", "Dead", "Unidentified", undefined].map(key => named(key)),
          [null, null, null, null, null, null]);
    equal(["enter", "d", "D", " ", "pageup", null].map(written), ["Enter", "d", "D", "Space", "Pageup", ""]);
});

test("a row at a time the cursor walks every row of every list, down and back up, and stops at the ends", () => {
    equal(lists(TWO).map(([, rows]) => rows), [["a", "b", "c"], ["d", "e", "f"]]);
    for (const [down, up] of [["down", "up"], ["j", "k"]]) {
        equal(walk(TWO, "a", Array(6).fill(down)), ["b", "c", "d", "e", "f", "f"]);
        equal(walk(TWO, "f", Array(6).fill(up)), ["e", "d", "c", "b", "a", "a"]);
        equal([target(TWO, "f", down, 2), target(TWO, "a", up, 2)], [null, null]);
    }
});

test("a page stops at the edge of its list and from there goes into the next", () => {
    for (const [down, up] of [["pagedown", "pageup"], ["shiftdown", "shiftup"], ["J", "K"]]) {
        equal(walk(TWO, "a", Array(5).fill(down)), ["c", "d", "f", "f", "f"]);
        equal(walk(TWO, "f", Array(5).fill(up)), ["d", "c", "a", "a", "a"]);
        equal(walk(TWO, "b", [down, up], 50), ["c", "a"]);
    }
});

test("the keys to the first and the last row stay in the cursor's list", () => {
    for (const [first, last] of [["home", "end"], ["g", "G"]]) {
        equal(walk(TWO, "e", [last, last, first, first]), ["f", "f", "d", "d"]);
        equal([target(TWO, "f", last, 2), target(TWO, "d", first, 2)], [null, null]);
    }
});

test("a list with rows still to fetch is not left downwards, and Tab goes round the lists", () => {
    const s = screen("ui.home", [{...listing(ids("a", "b")), more: call("ui.home.more")}, listing(ids("c"))]);
    equal([target(s, "b", "down", 2), target(s, "b", "pagedown", 2), target(s, "c", "up", 2)], [null, null, "b"]);
    equal(["a", "b", "d", "f", null, "gone"].map(at => nextList(TWO, at)), ["d", "d", "a", "a", "a", "a"]);
    equal([nextList(s, "a"), nextList(screen("ui.home", [listing(ids("x"), "none")]), null)], ["c", null]);
});

test("without a row to be on a key moves nothing: no list, a cursor that is gone, a screen that is none", () => {
    const bare = screen("ui.home", [{type: "text", lines: ["only this"]}]);
    for (const key of [...Object.keys(STEPS), ...Object.keys(PAGES)]) {
        equal([target(bare, null, key, 2), target(TWO, "gone", key, 2), target(null, null, key, 2), moves(key)],
              [null, null, null, true], key);
    }
    equal([moves("enter"), moves("q"), moves(" "), [...SCROLLS].every(moves)], [false, false, false, true]);
});

test("an action's key runs the first action that has it", () => {
    const actions = [action("d", "first"), null, action("d", "second", "row"), action("enter", "open", "row")];
    equal([actionFor(actions, "d").label, actionFor(actions, "enter").label, actionFor(actions, "D"),
           actionFor(undefined, "d")], ["first", "open", null, null]);
});

test("on the golden screens of several lists the cursor is on every row, a row at a time and by their edges "
     + "a page at a time", () => {
    const several = goldens().filter(([, result]) => lists(result.screen).length > 1);
    ok(several.length > 50 && several.some(([name]) => name.startsWith("ui.home.")), `${several.length}`);
    for (const [name, {screen: s}] of several) {
        const rows = cursorRows(s).map(r => r.id);
        const edges = [...new Set(lists(s).flatMap(([, list]) => [list[0], list.at(-1)]))];
        equal([rows[0], ...walk(s, rows[0], Array(rows.length).fill("j"))], [...rows, rows.at(-1)], name);
        equal(walk(s, rows.at(-1), Array(rows.length).fill("k")), [...rows.slice(0, -1).reverse(), rows[0]], name);
        equal([...new Set([rows[0], ...walk(s, rows[0], Array(edges.length).fill("J"), rows.length)])], edges, name);
        equal([...new Set(walk(s, rows.at(-1), Array(edges.length).fill("K"), rows.length))],
              edges.slice(0, -1).reverse(), name);
    }
});

test("no action of a golden screen has a key that is the page's own, and each has a key the page can tell", () => {
    const own = new Set([...Object.keys(STEPS), ...Object.keys(PAGES), " ", "tab", "btab", "esc", "q", "r", "?"]);
    const said = [...MOVING, ...EVERYWHERE].flatMap(([keys]) => keys);
    equal(["k", "j", "K", "J", "g", "G", "Tab", "Space", "r", "q", "Esc", "?"].filter(key => !said.includes(key)), []);
    let checked = 0;
    for (const [name, result] of goldens().filter(([, r]) => "screen" in r)) {
        for (const a of result.screen.actions) {
            ok(!own.has(a.key), `${name}: ${a.label} has the key ${a.key}`);
            // Safari tells a character as itself, and Enter by its name.
            ok(a.key === "enter" || [...a.key].length === 1, `${name}: the key ${a.key}`);
            checked += 1;
        }
    }
    ok(checked > 1500, `${checked}`);
});
