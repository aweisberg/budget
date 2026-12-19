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

// The keys of a Mac as the terminal client has them (07 §3; tui/budget_tui/app.py). Pure: what a key is called,
// where one that moves takes the cursor, which action one is, and what the help says of the page's own.

import {cursorRows, hasMore} from "./controller.js";

const FAR = Infinity;
// What the terminal client calls the keys that are no single character, by what Safari calls them. An action's
// key is one of these names or a character (05 §5), so a key is looked up among the actions as it is named here.
const NAMES = {ArrowUp: "up", ArrowDown: "down", ArrowLeft: "left", ArrowRight: "right", PageUp: "pageup",
               PageDown: "pagedown", Home: "home", End: "end", Enter: "enter", Escape: "esc", Tab: "tab",
               Backspace: "backspace", Delete: "delete"};
const SHIFTED = {up: "shiftup", down: "shiftdown", tab: "btab"};

// The keys that move in a list. A laptop has no PageUp, PageDown, Home or End.
export const STEPS = {up: -1, k: -1, down: 1, j: 1, home: -FAR, g: -FAR, end: FAR, G: FAR};
export const PAGES = {pageup: -1, shiftup: -1, K: -1, pagedown: 1, shiftdown: 1, J: 1};
// Those of them with which Safari scrolls the window itself.
export const SCROLLS = new Set(["up", "down", "pageup", "pagedown", "home", "end"]);

// What the help says of the keys that are the page's own, as [keys, what they do].
export const MOVING = [[["↑", "↓", "k", "j"], "Move a row"],
                       [["Shift-↑", "Shift-↓", "K", "J", "Page Up", "Page Down"], "Move a page"],
                       [["g", "G", "Home", "End"], "Top and bottom of the list"],
                       [["Tab"], "Next list"]];
export const EVERYWHERE = [[["Space"], "Mark a row"], [["r"], "Reload"], [["q", "Esc"], "Back"], [["?"], "This help"]];

const isObject = value => value !== null && typeof value === "object" && !Array.isArray(value);
const list = value => (Array.isArray(value) ? value : []);

/** What a key that was pressed is called: a name of the terminal client's or the character it types. Null for
 * a key that is neither, as Shift by itself. */
export function keyOf({key, shiftKey = false}) {
    const name = NAMES[key] ?? null;
    if (name !== null) {
        return shiftKey ? SHIFTED[name] ?? name : name;
    }
    return typeof key === "string" && [...key].length === 1 ? key : null;
}

/** How a key is written in the help. */
export function written(key) {
    const name = String(key ?? "");
    return name.length > 1 ? name[0].toUpperCase() + name.slice(1) : name === " " ? "Space" : name;
}

export function moves(key) {
    return key in STEPS || key in PAGES;
}

/** The screen's action that a key runs: the first that has it. */
export function actionFor(actions, key) {
    return list(actions).find(action => isObject(action) && action.key === key) ?? null;
}

/** Each selectable list of the screen, in order: its block and the ids of its cursor rows. */
export function lists(screen) {
    return list(screen?.blocks).map(block => [block, cursorRows({blocks: [block]}).map(row => row.id)])
        .filter(([, ids]) => ids.length);
}

/** The row a key that moves takes the cursor to, where `page` is how many rows a page is. A row or a page from
 * the edge of a list goes on into the list that way, to its nearest row, so the cursor walks the whole screen;
 * a list with rows still to fetch is not left downwards; the keys that go to the first and the last row stay
 * in the list. Null where the cursor has nowhere to go, and the window scrolls instead. */
export function target(screen, cursor, key, page) {
    const step = key in PAGES ? PAGES[key] * page : STEPS[key];
    const all = lists(screen);
    const mine = all.findIndex(([, ids]) => ids.includes(cursor));
    if (mine < 0) {
        return null;
    }
    const [block, ids] = all[mine];
    const at = ids.indexOf(cursor);
    const to = Math.max(0, Math.min(ids.length - 1, at + step));
    if (to !== at) {
        return ids[to];
    }
    const beyond = Number.isFinite(step) ? all[mine + Math.sign(step)] : undefined;
    if (beyond === undefined || (step > 0 && hasMore(block))) {
        return null;
    }
    return step > 0 ? beyond[1][0] : beyond[1].at(-1);
}

/** The first row of the list after the cursor's, and from the last list of the first. Null without a list. */
export function nextList(screen, cursor) {
    const all = lists(screen).map(([, ids]) => ids);
    return all.length ? all[(all.findIndex(ids => ids.includes(cursor)) + 1) % all.length][0] : null;
}
