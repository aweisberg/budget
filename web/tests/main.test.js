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

// The page as a whole against a scripted core, in a window that fakedom.js stands in for: what main.js, input.js
// and dom.js do between them.

import {SHEET, WIDE, drawer} from "../dom.js";
import {start} from "../main.js";
import {RpcError, TransportError} from "../rpc.js";
import {h} from "../views.js";
import {Window} from "./fakedom.js";
import {equal, ok, test} from "./runner.js";
import {Core, LIST, action, field, form, listing, options, pages, push, row, screen} from "./support.js";

const HELLO = {core_version: "1.2.3", protocol: [1], server_time: "2026-03-09T10:00:00Z"};
const OPEN = action("enter", "screen.transaction", "row");
const HOME = {...screen("ui.home", [listing([row("a"), row("b")])], {actions: [OPEN, action("t", "Transactions")]}),
              title: "Home"};
const ONE = {...screen("screen.transaction", [], {ref: {r: "b"}}), title: "One transaction"};
const client = size => ({protocol: 1, kind: "web", size});

/** A page loaded from a core that answers hello, then home, then the script. */
async function loaded(script = [], width = 800, home = HOME) {
    const window = new Window(width);
    const fake = new Core(HELLO, push(home), ...script);
    const page = start({window, document: window.document, call: async (...sent) => fake.call(...sent)});
    await page.done();
    const tap = async selector => {
        const [element, ...others] = window.all(selector);
        ok(element && !others.length, `${selector} names ${others.length + (element ? 1 : 0)} elements`);
        element.click();
        await page.done();
    };
    const settled = async asked => {
        await asked;
        await page.done();
    };
    return {window, fake, c: page.controller, tap, settled, done: page.done};
}

const rows = window => window.all("[data-row]").map(element => element.getAttribute("data-row"));
/** What the messages on the page say, without the button that dismisses each. */
const banner = window => window.all("[role]")
    .filter(element => ["alert", "status"].includes(element.getAttribute("role")))
    .map(element => element.childNodes[0].textContent);

test("loading the page says hello, opens home with the size of the window, and draws it", async () => {
    for (const [width, size] of [[390, "compact"], [800, "regular"], [1280, "wide"]]) {
        const {window, fake} = await loaded([], width);
        equal(fake.calls, [["system.hello", {}], ["ui.home", {client: client(size)}]]);
        equal([window.text(), rows(window)],
              [width < 640 ? "HomeTransactionsHelpRow aRow b" : "HomeTransactionsHelpMRow aRow b", ["a", "b"]]);
        equal([window.history.state, window.history.length], [{at: 1}, 1]);
    }
});

test("a tap on a row sends its enter action with the row's ref, and Back in the tab pops and reloads", async () => {
    const {window, fake, c, tap, settled} = await loaded([push(ONE), push(HOME)]);
    window.scrollY = 240;
    await tap('[data-row^="b"]');
    equal(fake.calls.at(-1), ["screen.transaction", {ref: {r: "b"}, client: client("regular")}]);
    equal([window.text(), window.history.state, window.history.length, window.scrollY],
          ["BackOne transactionHelp", {at: 2}, 2, 0]);
    await settled(window.history.back());
    equal(fake.calls.at(-1), ["ui.home", {client: client("regular")}]);
    equal([c.stack.length, c.top.cursor, window.history.state, window.scrollY], [1, "b", {at: 1}, 240]);
    ok(window.text().startsWith("Home"));
});

test("Back on the page and Esc pop the stack and take the tab's history with them", async () => {
    for (const leave of [({tap}) => tap('[data-do^="back"]'),
                         ({window, done}) => done(window.document.dispatch("keydown", {key: "Escape"}))]) {
        const page = await loaded([push(ONE), push(HOME)]);
        await page.tap('[data-row^="a"]');
        await leave(page);
        await page.settled(null);
        equal([page.c.stack.length, page.window.history.state, page.fake.methods().slice(2)],
              [1, {at: 1}, ["screen.transaction", "ui.home"]]);
    }
    // At the first screen Esc does nothing, and a key with Command held is the browser's.
    const {window, fake, done} = await loaded();
    window.document.dispatch("keydown", {key: "Escape"});
    window.document.dispatch("keydown", {key: "Escape", metaKey: true});
    await done();
    equal(fake.calls.length, 2);
});

test("Forward in the tab, which the stack cannot follow, is taken back", async () => {
    const {window, fake, c, tap, settled} = await loaded([push(ONE), push(HOME)]);
    await tap('[data-row^="a"]');
    await settled(window.history.back());
    await settled(window.history.go(1));
    await settled(null);
    equal([c.stack.length, window.history.state, fake.calls.length], [1, {at: 1}, 4]);
});

test("a screen action is a button that calls, and a second tap does not act on a screen not yet seen", async () => {
    const {window, fake, done} = await loaded([push(ONE)]);
    const [button] = window.all('[data-do^="action:1"]');
    button.click();
    button.click();
    window.all('[data-row^="a"]')[0].click();
    await done();
    equal(fake.calls.slice(2), [["Transactions", {client: client("regular")}]]);
});

test("a click on a header that sorts sends its field's call, and what comes takes the list's place", async () => {
    const sort = {hint: "Sorts the list by amount.", call: {method: "Sorted", params: {sort: "a", nav: "replace"}}};
    const list = {...LIST, fields: LIST.fields.map(f => (f.name === "a" ? {...f, sort, sorted: "ascending"} : f))};
    const sorted = {...screen("Sorted", [listing([row("z")])]), title: "Sorted"};
    const {window, fake, c, tap} = await loaded([{...push(sorted), nav: "replace"}], 800,
                                                {...HOME, blocks: [{type: "text", lines: ["above"]}, list]});
    equal(window.all("th").map(th => th.getAttribute("aria-sort")).filter(Boolean), ["ascending"]);
    await tap('[data-do^="sort:1:1"]');
    equal([fake.calls.at(-1), c.stack.length, window.text()],
          [["Sorted", {sort: "a", nav: "replace", client: client("regular")}], 1, "SortedHelpMRow z"]);
});

// Keys

const EXCLUDE = {...action("x", "txn.exclude", "row"), label: "Exclude"};
const CATEGORIZE = {...action("c", "txn.categorize", "selection"), label: "Categorize"};
const SORT = action("t", "Transactions");
const named = (...names) => names.map(name => row(name));
// Two lists with a text between them: one whose rows can be marked, the last of them without a ref, and one
// whose rows cannot.
const TWO = {...screen("ui.home", [listing([...named("a", "b"), row("c", {ref: false})], "multi"),
                                   {type: "text", lines: ["between"]}, listing(named("d", "e"))],
                       {actions: [OPEN, EXCLUDE, CATEGORIZE, SORT]}), title: "Home"};
/** Presses a key, on the document or on an element. Answers whether the page took it from Safari. */
async function press(page, key, {on = page.window.document, ...extra} = {}) {
    const event = on.dispatch("keydown", {key, ...extra});
    await page.settled(null);
    return event.defaultPrevented;
}
/** Presses the keys in turn and gives the row the cursor is on after each, or `-` where Safari was left the key. */
async function walk(page, ...keys) {
    const at = [];
    for (const key of keys) {
        const [name, shiftKey] = key.startsWith("Shift-") ? [key.slice(6), true] : [key, false];
        at.push(await press(page, name, {shiftKey}) ? page.c.top.cursor : "-");
    }
    return at;
}
/** The rows drawn as the cursor's: their ids, or their text where a tap does nothing on them. */
const current = window => window.all("[aria-current]").map(e => e.getAttribute("data-row") ?? e.textContent);

test("the first key that needs the cursor only shows its row where it is; from then on keys move it, it is "
     + "kept in view, and it is gone at the next touch", async () => {
    const page = await loaded([], 800, TWO);
    const {window, fake, c} = page;
    const touch = () => window.document.root.dispatch("pointerdown", {});
    equal([current(window), c.top.cursor, window.document.revealed.length], [[], "a", 0]);
    window.document.changes.length = 0;
    equal([await walk(page, "j"), current(window), window.document.revealed.at(-1) === window.all("[aria-current]")[0]],
          [["a"], ["a"], true]);
    // It moves by rows through the lists and back, and is shown on a row that a tap does nothing on.
    equal(await walk(page, "j", "ArrowDown", "j", "ArrowDown", "k", "ArrowUp", "k"),
          ["b", "c", "d", "e", "d", "c", "b"]);
    await walk(page, "j");
    equal([current(window), window.document.revealed.length], [["Row c"], 9]);
    // None of this is a call, or draws the page as busy.
    equal([fake.calls.length, window.document.changes.filter(change => change.includes("busy"))], [2, []]);
    touch();
    equal([current(window), c.top.cursor], [[], "c"]);
    // A touch with no cursor shown draws nothing. Whichever key that moves comes next shows the row where the
    // cursor is, and brings it into view.
    window.document.changes.length = 0;
    touch();
    equal([...window.document.changes], []);
    for (const key of ["k", "ArrowUp", "G", "End", "g", "PageDown", "J", "Shift-ArrowUp", "Tab"]) {
        const revealed = window.document.revealed.length;
        equal([await walk(page, key), current(window), window.document.revealed.length - revealed],
              [["c"], ["Row c"], 1], key);
        touch();
    }
    equal([await walk(page, "k", "k"), fake.calls.length], [["c", "b"], 2]);
});

test("a page is the rows a window shows less the lines that stay; the keys of a page, of the ends and Tab move "
     + "as in the terminal", async () => {
    const long = Array.from({length: 40}, (_, n) => `r${n}`);
    const page = await loaded([], 1280, screen("ui.home", [listing(named(...long)), listing(named("x", "y", "z"))]));
    // 800 pixels of window over 40 of a row are 20 rows, and 4 of them are the title, the header and a total.
    equal(await walk(page, "PageDown", "PageDown", "J", "Shift-ArrowDown", "PageDown", "J"),
          ["r0", "r16", "r32", "r39", "x", "z"]);
    equal(await walk(page, "PageUp", "K", "Shift-ArrowUp", "PageUp"), ["x", "r39", "r23", "r7"]);
    page.window.innerHeight = 400;
    equal(await walk(page, "J", "K", "K", "K"), ["r13", "r7", "r1", "r0"]);
    // The first and the last row of the cursor's list, and from the last list round to the first.
    equal(await walk(page, "G", "g", "End", "Home", "Tab", "G", "g", "Tab", "Tab"),
          ["r39", "r0", "r39", "r0", "x", "z", "x", "r0", "x"]);
    equal(page.fake.calls.length, 2);
});

test("where the cursor has no row to go to the window scrolls: Safari's own for a key it scrolls with, and "
     + "the page's for a letter", async () => {
    const page = await loaded([], 800, TWO);
    const {window, c} = page;
    equal([await walk(page, "G", "Tab", "G"), window.scrollY], [["a", "d", "e"], 0]);
    equal(await walk(page, "ArrowDown", "PageDown", "End", "j"), ["-", "-", "-", "e"]);
    equal(window.scrollY, 40);
    equal([await walk(page, "J"), window.scrollY], [["e"], 760]);
    equal([await walk(page, "Shift-ArrowDown"), window.scrollY], [["e"], 1480]);
    equal([await walk(page, "G"), window.scrollY], [["e"], 5000]);
    equal([await walk(page, "K", "k"), window.scrollY], [["d", "c"], 5000]);
    // Up from the first row of all, and to the first row from the first row.
    await walk(page, "g");
    equal([await walk(page, "ArrowUp", "PageUp", "Home", "k", "K", "Shift-ArrowUp"), window.scrollY],
          [["-", "-", "-", "a", "a", "a"], 5000 - 40 - 720 - 720]);
    equal([await walk(page, "g"), window.scrollY], [["a"], 0]);
    // While the row is not shown a key at the edge shows it, and is Safari's only when pressed again.
    window.document.root.dispatch("pointerdown", {});
    equal([await walk(page, "ArrowUp", "ArrowUp"), current(window)], [["a", "-"], ["a"]]);
    // A screen without a list: the keys that move scroll, and Tab and Space are Safari's.
    const bare = await loaded([], 800, screen("ui.home", [{type: "text", lines: ["only this"]}]));
    equal([await walk(bare, "ArrowDown", "PageDown", "End", "Tab", " ", "j", "J", "G"), bare.window.scrollY],
          [["-", "-", "-", "-", "-", null, null, null], 5000]);
    equal([current(bare.window), bare.fake.calls.length], [[], 2]);
});

test("the key to the last row fetches what is left of the cursor's list first, and End does as G does", async () => {
    for (const key of ["G", "End"]) {
        const [first, more] = pages(listing([...named("a", "b", "c", "d", "e"), row("t", {kind: "total"})]), 2);
        const page = await loaded([], 800, screen("ui.home", [first, listing(named("x"))]));
        page.fake.answers["ui.home.more"] = more;
        // While the row is not shown the key shows it, and fetches nothing.
        equal([await walk(page, key, "j", "j"), page.fake.calls.length], [["a", "b", "b"], 2]);
        equal([await walk(page, key), page.fake.methods().slice(2), page.c.screen.blocks[0].rows.length],
              [["e"], ["ui.home.more", "ui.home.more"], 6]);
        // With the list whole a row down goes on into the next list.
        equal(await walk(page, "j"), ["x"]);
    }
});

test("Enter is the enter action of the cursor's row, an action's key runs it for the cursor's row or the "
     + "marked rows, and Space marks; while the cursor's row is not shown the first of them only shows it",
     async () => {
    const page = await loaded(Array(7).fill({nav: "none"}), 800, TWO);
    const {window, fake, c} = page;
    const sent = () => fake.calls.at(-1).map(part => (typeof part === "string" ? part : part.ref ?? part.refs ?? null));
    const touch = () => window.document.root.dispatch("pointerdown", {});
    // An action of the screen needs no cursor, and shows none.
    equal([await press(page, "t"), sent(), current(window)], [true, ["Transactions", null], []]);
    // One of a row shows the cursor's row and does nothing to it; pressed again it acts.
    equal([await press(page, "x"), fake.calls.length, current(window)], [true, 3, ["a"]]);
    equal([await press(page, "x"), sent(), current(window)], [true, ["txn.exclude", {r: "a"}], ["a"]]);
    await walk(page, "j");
    equal([await press(page, "Enter"), sent()], [true, ["screen.transaction", {r: "b"}]]);
    // With no row marked a selection action is for the cursor's row; Space marks it, and the next ones.
    equal([await press(page, "c"), sent()], [true, ["txn.categorize", [{r: "b"}]]]);
    equal([await press(page, " "), await walk(page, "k"), await press(page, " "), [...c.marked].sort()],
          [true, ["a"], true, ["a", "b"]]);
    equal([await press(page, "c"), sent(), fake.calls.length], [true, ["txn.categorize", [{r: "a"}, {r: "b"}]], 7]);
    equal([await press(page, " "), [...c.marked]], [true, ["b"]]);
    // With the row not shown Enter and Space only show it. An action of the marked rows acts at once while
    // rows are marked, which the user sees; with none marked it is for the cursor's row, and shows it first.
    touch();
    equal([await press(page, "Enter"), current(window), fake.calls.length], [true, ["a"], 7]);
    touch();
    equal([await press(page, " "), current(window), [...c.marked]], [true, ["a"], ["b"]]);
    touch();
    equal([await press(page, "c"), sent(), current(window)], [true, ["txn.categorize", [{r: "b"}]], []]);
    await page.tap('[data-do^="unmark"]');
    equal([await press(page, "c"), fake.calls.length, current(window)], [true, 8, ["a"]]);
    equal([await press(page, "c"), sent()], [true, ["txn.categorize", [{r: "a"}]]]);
    // A row without a ref has nothing to send, a row of a list that is not multi no mark, and an unknown key
    // is Safari's. A key that is held down acts once.
    await walk(page, "j", "j");
    equal([await press(page, "x"), await press(page, "Enter"), fake.calls.length], [true, true, 9]);
    await walk(page, "j");
    equal([c.top.cursor, await press(page, " "), await press(page, "z"), await press(page, "X"), fake.calls.length],
          ["d", false, false, false, 9]);
    equal([await press(page, "x", {repeat: true}), await press(page, "Enter", {repeat: true}),
           await press(page, "q", {repeat: true}), await press(page, " ", {repeat: true}), fake.calls.length],
          [true, true, true, false, 9]);
});

test("q and Esc go back, r loads the screen again, and a tap moves the cursor to its row", async () => {
    for (const key of ["q", "Escape"]) {
        const page = await loaded([push(ONE), push(HOME)]);
        equal([await walk(page, "j", "j"), await press(page, "Enter"), page.c.stack.length], [["a", "b"], true, 2]);
        await press(page, key);
        equal([page.c.stack.length, page.c.top.cursor, page.window.history.state, page.fake.methods().slice(2)],
              [1, "b", {at: 1}, ["screen.transaction", "ui.home"]]);
        // The cursor is shown where it was, and at the first screen the key does nothing.
        equal([current(page.window), await press(page, key), page.fake.calls.length], [["b"], key === "q", 4]);
    }
    const page = await loaded([push(HOME), push(ONE)]);
    equal([await press(page, "r"), page.fake.methods().slice(2)], [true, ["ui.home"]]);
    await page.tap('[data-row^="b"]');
    equal([page.c.stack[0].cursor, page.fake.calls.at(-1)[1].ref], ["b", {r: "b"}]);
});

test("no key is the page's with Command, Control or Option held, while something is composed, or in a field; "
     + "on a button Enter and Space are the button's", async () => {
    const page = await loaded([asks(), {nav: "none"}], 800, TWO);
    const {window, fake, c, tap} = page;
    for (const held of ["metaKey", "ctrlKey", "altKey", "isComposing"]) {
        equal(await Promise.all(["j", "ArrowDown", "Enter", "x", "t", "q", "?", " ", "Tab", "r"].map(
            key => press(page, key, {[held]: true}))), Array(10).fill(false), held);
    }
    equal([c.top.cursor, fake.calls.length, window.all("[aria-modal]").length], ["a", 2, 0]);
    const [button] = window.all('[data-do^="action:3"]');
    equal([await press(page, "Enter", {on: button}), await press(page, " ", {on: button}), fake.calls.length],
          [false, false, 2]);
    equal([await press(page, "j", {on: button}), await press(page, "j", {on: button}), c.top.cursor],
          [true, true, "b"]);
    // Under a form the keys are the form's and Safari's: only Enter and Esc are taken.
    await tap('[data-do^="action:3"]');
    const typed = fieldOf(window, 0)[0];
    equal(await Promise.all(["j", "q", "?", "x", " ", "Tab", "ArrowDown", "r"].flatMap(
        key => [press(page, key, {on: typed}), press(page, key)])), Array(16).fill(false));
    equal([c.top.cursor, fake.calls.length, where(page)], ["b", 3, [1, true, {at: 2}, 2]]);
    equal([await press(page, "Enter"), fake.methods().at(-1), where(page)],
          [true, "form.submit", [1, false, {at: 1}, 2]]);
});

// The toolbar, More and the help

const FIVE = {...screen("ui.home", [listing(named("a", "b"))],
                        {actions: [OPEN, EXCLUDE, ...["1", "2", "3", "4", "5"].map(key => action(key, `Act ${key}`))]}),
              title: "Home"};
const over = window => window.all("[aria-modal]").map(e => e.getAttribute("aria-label"));

test("More opens a sheet of what the toolbar has no room for, as a step back; what is chosen there is "
     + "called, and its key does the same", async () => {
    const page = await loaded([{nav: "none"}, {nav: "none"}], 390, FIVE);
    const {window, fake, tap} = page;
    equal(window.text(), "HomeAct 1Act 2Act 3MoreRow a…Row b…");
    await tap('[data-do^="rest"]');
    const [sheet] = window.all("[aria-modal]");
    equal([over(window), sheet.textContent, where(page), window.document.activeElement === sheet],
          [["More actions"], "MoreAct 4Act 5HelpCancel", [1, false, {at: 2}, 2], true]);
    await tap('[data-do^="action:6"]');
    equal([fake.methods().at(-1), over(window), where(page)], ["Act 5", [], [1, false, {at: 1}, 2]]);
    // Its keys are those of the actions it lists, and Esc puts it away.
    await tap('[data-do^="rest"]');
    equal([await press(page, "1"), await press(page, "x"), await press(page, "j"), fake.calls.length, over(window)],
          [false, false, false, 3, ["More actions"]]);
    equal([await press(page, "4"), fake.methods().at(-1), over(window)], [true, "Act 4", []]);
    await tap('[data-do^="rest"]');
    await press(page, "Escape");
    equal([over(window), where(page), fake.calls.length], [[], [1, false, {at: 1}, 2], 4]);
    // In a window that has room for every action there is nothing behind More, and the sheet goes.
    await tap('[data-do^="rest"]');
    fake.next(push(FIVE));
    await page.settled(window.resize(1280));
    equal([over(window), window.all('[data-do^="rest"]').length, window.all('[data-do^="help"]').length,
           window.history.state], [[], 0, 1, {at: 1}]);
});

test("the help opens by its button, from More and by ?, as a step back; it says the core's version, and takes "
     + "the keys of the actions it lists", async () => {
    const page = await loaded([{nav: "none"}, {nav: "none"}], 390, FIVE);
    const {window, fake, c, tap} = page;
    await tap('[data-do^="rest"]');
    await tap('[data-do^="help"]');
    equal([over(window), where(page)], [["Help"], [1, false, {at: 2}, 2]]);
    ok(window.all("[aria-modal]")[0].textContent.endsWith("budget core 1.2.3 · protocol 1Close"));
    equal(window.document.activeElement === window.all("[aria-modal]")[0], true);
    await page.settled(window.history.back());
    equal([over(window), where(page), fake.calls.length], [[], [1, false, {at: 1}, 2], 2]);
    // By the key; the keys that move are then Safari's, which scrolls the sheet, and ? and q are no one's.
    equal([await press(page, "?", {shiftKey: true}), over(window)], [true, ["Help"]]);
    equal([await walk(page, "j", "ArrowDown", "PageDown", "?", "q", "r", " "), c.top.cursor, over(window)],
          [Array(7).fill("-"), "a", ["Help"]]);
    equal([await press(page, "5"), fake.methods().at(-1), over(window), current(window)], [true, "Act 5", [], []]);
    // A row's action from the help is for the cursor's row: while that is not shown the key puts the help
    // away and shows the row, and from the help again it acts.
    await press(page, "?");
    equal([await press(page, "x"), fake.calls.length, over(window), current(window)], [true, 3, [], ["a"]]);
    await press(page, "?");
    equal([await press(page, "x"), fake.calls.at(-1), over(window), current(window)],
          [true, ["txn.exclude", {ref: {r: "a"}, client: client("compact")}], [], ["a"]]);
    // Where the toolbar shows every action its last button is Help.
    const wide = await loaded([], 1280, FIVE);
    await wide.tap('[data-do^="help"]');
    equal([over(wide.window), wide.window.all('[data-do^="rest"]').length], [["Help"], 0]);
    await press(wide, "Escape");
    equal(over(wide.window), []);
});

test("a row's menu takes the keys of the actions it lists, for the row it names and at once, and no other "
     + "key", async () => {
    const page = await loaded([{nav: "none"}, {nav: "none"}], 800, TWO);
    const {window, fake, tap} = page;
    await tap('[data-do^="menu:b"]');
    equal([await press(page, "t"), await press(page, "j"), await press(page, "?"), over(window), fake.calls.length],
          [false, false, false, ["Actions for Row b"], 2]);
    equal([current(window), await press(page, "x"), fake.calls.at(-1)[1].ref, over(window)],
          [[], true, {r: "b"}, []]);
    await tap('[data-do^="menu:a"]');
    equal([await press(page, "Enter"), fake.calls.at(-1), over(window)],
          [true, ["screen.transaction", {ref: {r: "a"}, client: client("regular")}], []]);
});

// Forms

const SEARCH = form([field("q", "text", {value: "market"}), field("hidden", "toggle"),
                     field("kind", "choice", {value: "v1", options: options(3)}),
                     field("category", "choice", {options: options(12)})], {title: "Search", submit_label: "Find"});
const asks = result => ({nav: "none", form: SEARCH, ...result});
const one = (window, selector) => {
    const found = window.all(selector);
    ok(found.length === 1, `${selector} names ${found.length} elements`);
    return found[0];
};
const fieldOf = (window, n) => window.all(`[data-field^="${n}"]`).filter(e => e.getAttribute("data-field") === `${n}`);
/** Where the page is: screens on the stack, whether a form is open, and the tab's history. */
const where = ({window, c}) => [c.stack.length, c.form !== null, window.history.state, window.history.length];

test("an answer with a form opens it as a sheet on its first field, as a step of its own in the history", async () => {
    const page = await loaded([asks()]);
    const {window, tap} = page;
    await tap('[data-do^="action:1"]');
    equal(where(page), [1, true, {at: 2}, 2]);
    ok(window.text().includes("SearchThe qThe hiddenNoThe kindOption 0Option 1Option 2The categoryOption 0FindCancel"),
       window.text());
    // Nothing beside a form is tapped to close it, and a tap on the layer itself does nothing.
    equal(window.all('[data-do^="escape"]'), []);
    window.all("[aria-modal]")[0].parentNode.click();
    await page.done();
    equal(where(page), [1, true, {at: 2}, 2]);
    equal([window.document.activeElement.getAttribute("data-field"), window.document.revealed.length,
           window.all("[inert]").length], ["0", 1, 4]);
});

test("what is typed, switched, chosen and picked is what the submit sends, and an answer without a form "
     + "closes it and takes its step with it", async () => {
    const page = await loaded([asks(), {nav: "reload"}, push(HOME)]);
    const {window, fake, tap, settled} = page;
    await tap('[data-do^="action:1"]');
    fieldOf(window, 0)[0].type("corner bakery");
    await tap('[data-do^="toggle:1"]');
    fieldOf(window, 2)[0].type("2");
    await tap('[data-do^="list:3"]');
    equal(window.all('[data-do^="pick:3:"]').length, 12);
    fieldOf(window, 3)[1].type("option 1");
    await settled(null);
    equal(window.all('[data-do^="pick:3:"]').map(e => e.textContent), ["Option 1", "Option 10", "Option 11"]);
    // Typing narrowed the list and picked nothing.
    equal(one(window, '[data-do^="list:3"]').textContent, "Option 0");
    await tap('[data-do^="pick:3:10"]');
    equal([window.all('[data-do^="pick:3:"]').length, one(window, '[data-do^="list:3"]').textContent,
           one(window, '[data-do^="toggle:1"]').getAttribute("aria-checked")], [0, "Option 10", "true"]);
    await tap('[data-do^="submit"]');
    await settled(null);
    equal(fake.calls.slice(3), [
        ["form.submit", {values: {q: "corner bakery", hidden: true, kind: "v2", category: "v10"},
                         client: client("regular")}],
        ["ui.home", {client: client("regular")}]]);
    equal(where(page), [1, false, {at: 1}, 2]);
});

test("a form answered with errors is drawn anew with the values the core sent back, on its first error", async () => {
    const refused = form([field("q", "text", {value: "as the core has it"}),
                          field("hidden", "toggle", {value: true, error: "Not both."}),
                          field("kind", "choice", {value: "v0", options: options(3), error: "Nor this."}),
                          field("category", "choice", {options: options(12)})], {title: "Search"});
    const page = await loaded([asks(), {nav: "none", form: refused}]);
    const {window, tap} = page;
    await tap('[data-do^="action:1"]');
    const typed = fieldOf(window, 0)[0];
    typed.type("typed");
    await tap('[data-do^="submit"]');
    equal([fieldOf(window, 0)[0] === typed, fieldOf(window, 0)[0].value, where(page)],
          [false, "as the core has it", [1, true, {at: 2}, 2]]);
    equal([window.document.activeElement.getAttribute("data-do"), window.document.revealed.length,
           window.all("[aria-invalid]").length], ["toggle:1", 2, 2]);
    ok(window.text().includes("Not both.") && window.text().includes("Nor this."));
});

test("a form is sent once however often it is submitted, and Enter in a field submits it", async () => {
    const page = await loaded([asks(), asks(), {nav: "none"}]);
    const {window, fake, tap, done} = page;
    await tap('[data-do^="action:1"]');
    const submit = one(window, '[data-do^="submit"]');
    submit.click();
    submit.click();
    await null;
    equal(submit.getAttribute("disabled"), "disabled");
    await done();
    equal(fake.methods().slice(3), ["form.submit"]);
    // Enter in a field is the submit; on a button it is the button's own.
    equal(one(window, '[data-do^="submit"]').dispatch("keydown", {key: "Enter"}).defaultPrevented, false);
    await done();
    equal(fake.calls.length, 4);
    const typed = fieldOf(window, 0)[0];
    equal(typed.dispatch("keydown", {key: "Enter"}).defaultPrevented, true);
    await page.settled(null);
    equal([fake.methods().slice(3), where(page)], [["form.submit", "form.submit"], [1, false, {at: 1}, 2]]);
    // With no form open what a field of the form that is gone still says is no operation: nothing is drawn
    // for it, busy or otherwise.
    await done();
    window.document.changes.length = 0;
    typed.dispatch("keydown", {key: "Enter"});
    typed.type("late");
    await done();
    equal([fake.calls.length, window.document.changes], [5, []]);
});

test("Enter in the field that narrows picks the first option shown once something is typed, and does not "
     + "submit; Esc puts the list away, and only then closes the form", async () => {
    const page = await loaded([asks(), {nav: "none"}]);
    const {window, fake, tap, done} = page;
    const key = async (element, name) => {
        const event = element.dispatch("keydown", {key: name});
        await page.settled(null);
        return event.defaultPrevented;
    };
    const picked = () => one(window, '[data-do^="list:3"]').textContent;
    const classes = () => window.all('[data-do^="pick:3:"]').map(e => e.getAttribute("class"));
    await tap('[data-do^="action:1"]');
    // With nothing typed no option is Enter's: it puts the list away with the pick as it is, and submits nothing.
    await tap('[data-do^="list:3"]');
    equal([classes().length, classes().filter(name => name.includes("first"))], [12, []]);
    equal([await key(fieldOf(window, 3)[1], "Enter"), picked(), classes().length, fake.calls.length, where(page)],
          [true, "Option 0", 0, 3, [1, true, {at: 2}, 2]]);
    await tap('[data-do^="list:3"]');
    fieldOf(window, 3)[1].type("option 1");
    await done();
    equal(classes(), ["option first", "option", "option"]);
    equal([await key(fieldOf(window, 3)[1], "Enter"), picked(), window.all('[data-do^="pick:3:"]').length,
           fake.calls.length, where(page)], [true, "Option 1", 0, 3, [1, true, {at: 2}, 2]]);
    // Where nothing matches Enter picks nothing, puts the list away and still does not submit.
    await tap('[data-do^="list:3"]');
    fieldOf(window, 3)[1].type("zebra");
    await done();
    equal([await key(fieldOf(window, 3)[1], "Enter"), picked(), fake.calls.length], [true, "Option 1", 3]);
    // Esc: the list first, with the pick as it is, and the form at the second.
    await tap('[data-do^="list:3"]');
    fieldOf(window, 3)[1].type("option 11");
    await key(window.document, "Escape");
    equal([window.all('[data-do^="pick:3:"]').length, picked(), where(page)], [0, "Option 1", [1, true, {at: 2}, 2]]);
    // With the list put away Enter in a field submits, and the form sends what was picked.
    await key(fieldOf(window, 0)[0], "Enter");
    equal([fake.calls.at(-1)[1].values.category, where(page)], ["v1", [1, false, {at: 1}, 2]]);
});

test("Cancel and the tab's Back close a form whose list is open: the list is no step in the history", async () => {
    for (const leave of [({tap}) => tap('[data-do^="back"]'), ({window, settled}) => settled(window.history.back())]) {
        const page = await loaded([asks()]);
        await page.tap('[data-do^="action:1"]');
        await page.tap('[data-do^="list:3"]');
        equal(where(page), [1, true, {at: 2}, 2]);
        await leave(page);
        await page.settled(null);
        equal([where(page), page.fake.calls.length], [[1, false, {at: 1}, 2], 3]);
    }
});

test("each way back closes the form and nothing else: Cancel, Esc and the tab's Back", async () => {
    const ways = [({cancel, done}) => done(cancel.click()),
                  ({window, done}) => done(window.document.dispatch("keydown", {key: "Escape"})),
                  ({window, settled}) => settled(window.history.back())];
    for (const leave of ways) {
        // Over the second screen, which has a Back of its own: that one is under the sheet.
        const page = await loaded([push({...ONE, actions: [action("s", "Search")]}), asks()]);
        await page.tap('[data-row^="b"]');
        await page.tap('[data-do^="action:0"]');
        equal(where(page), [2, true, {at: 3}, 3]);
        await leave({...page, cancel: page.window.all('[data-do^="back"]').at(-1)});
        await page.settled(null);
        equal([where(page), page.fake.calls.length], [[2, false, {at: 2}, 3], 4]);
        ok(page.window.text().startsWith("BackOne transaction"));
    }
});

test("a form that the core closes with a new screen gives its step in the history to that screen", async () => {
    const page = await loaded([asks(), push(ONE)]);
    await page.tap('[data-do^="action:1"]');
    await page.tap('[data-do^="submit"]');
    await page.settled(null);
    equal([where(page), page.window.text()], [[2, false, {at: 2}, 2], "BackOne transactionHelp"]);
});

test("a form with a field the page cannot draw says so and is not sent, by the button or by Enter", async () => {
    const odd = form([field("a", "text"), field("k", "colour")]);
    const page = await loaded([{nav: "none", form: odd}]);
    const {window, fake, tap, done} = page;
    await tap('[data-do^="action:1"]');
    ok(window.text().includes("This page cannot draw the field \"The k\""), window.text());
    await tap('[data-do^="submit"]');
    fieldOf(window, 0)[0].dispatch("keydown", {key: "Enter"});
    await done();
    equal([fake.calls.length, where(page)], [3, [1, true, {at: 2}, 2]]);
});

test("a confirmation has no field: it takes the focus itself, and its button sends no values but the "
     + "empty ones", async () => {
    const page = await loaded([{nav: "none", form: form([], {title: "Withdraw a.csv?", destructive: true})},
                               {nav: "none", message: {level: "info", text: "Withdrawn."}}]);
    const {window, fake, tap} = page;
    await tap('[data-do^="action:1"]');
    equal(window.document.activeElement.getAttribute("aria-modal"), "true");
    await tap('[data-do^="submit"]');
    await page.settled(null);
    equal([fake.calls.at(-1), banner(window), where(page)],
          [["form.submit", {values: {}, client: client("regular")}], ["Withdrawn."], [1, false, {at: 1}, 2]]);
});

// Files

const file = (name, text, size = text.length) => ({
    name, size, arrayBuffer: async () => new Uint8Array([...text].map(c => c.charCodeAt(0))).buffer});
const IMPORT = form([field("files", "files"), field("note", "text")], {title: "Import files"});

test("the files chosen are read in the page and sent with their names, and kept when the form comes back", async () => {
    const again = form([field("files", "files", {error: "b.csv is no export."}), field("note", "text")],
                       {title: "Import files"});
    const page = await loaded([{nav: "none", form: IMPORT}, {nav: "none", form: again}, {nav: "none"}]);
    const {window, fake, tap, done} = page;
    await tap('[data-do^="action:1"]');
    fieldOf(window, 0)[0].choose(file("a.csv", "x"), file("b.csv", "date,amount\n"));
    await done();
    ok(window.text().includes("Chosen: a.csv, b.csv"), window.text());
    const sent = {files: [{name: "a.csv", data_b64: "eA=="}, {name: "b.csv", data_b64: "ZGF0ZSxhbW91bnQK"}], note: ""};
    await tap('[data-do^="submit"]');
    equal(fake.calls.at(-1), ["form.submit", {values: sent, client: client("regular")}]);
    ok(window.text().includes("Chosen: a.csv, b.csv") && window.text().includes("b.csv is no export."));
    await tap('[data-do^="submit"]');
    equal(fake.calls.at(-1)[1].values, sent);
});

test("files that are more than the core takes are refused beside the field, and nothing is sent", async () => {
    const page = await loaded([{nav: "none", form: IMPORT}]);
    const {window, fake, tap, done} = page;
    await tap('[data-do^="action:1"]');
    const unread = {name: "big.csv", size: 30 * 1024 * 1024, arrayBuffer: () => { throw new Error("it was read"); }};
    fieldOf(window, 0)[0].choose(unread);
    await done();
    ok(window.text().includes("big.csv is 30.0 MB, and one call takes 23.9 MB of files."), window.text());
    await tap('[data-do^="submit"]');
    equal([fake.calls.length, banner(window)], [3, []]);
    // A file that cannot be read is said the same way, and another choice puts it right.
    const gone = {name: "gone.csv", size: 1, arrayBuffer: async () => { throw new Error("The file is not there"); }};
    fieldOf(window, 0)[0].choose(gone);
    await done();
    ok(window.text().includes("Cannot read gone.csv: The file is not there"), window.text());
    fieldOf(window, 0)[0].choose(file("a.csv", "x"));
    await done();
    await tap('[data-do^="submit"]');
    equal(fake.calls.at(-1)[1].values, {files: [{name: "a.csv", data_b64: "eA=="}], note: ""});
});

// A row's menu, and marks

const MANY = {...screen("ui.home", [listing([row("a"), row("b"), row("c", {ref: false})], "multi")],
                        {actions: [OPEN, EXCLUDE, CATEGORIZE]}), title: "Home"};
const checked = window => window.all('[data-do^="mark:"]').map(e => e.getAttribute("aria-checked"));

test("the control at a row's end opens its menu, as a step of its own, and what is chosen there is for "
     + "that row", async () => {
    const page = await loaded([{nav: "none"}, {nav: "none"}], 800, MANY);
    const {window, fake, c, tap, settled} = page;
    equal(window.all('[data-do^="menu:"]').map(e => e.getAttribute("data-do")), ["menu:a", "menu:b"]);
    await tap('[data-do^="menu:b"]');
    equal([c.top.cursor, where(page), window.all("[aria-modal]")[0].textContent],
          ["b", [1, false, {at: 2}, 2], "Row bscreen.transactionExcludeCategorizeCancel"]);
    await tap('[data-do^="action:1"]');
    await settled(null);
    equal([fake.calls.at(-1), where(page), window.all("[aria-modal]").length],
          [["txn.exclude", {ref: {r: "b"}, client: client("regular")}], [1, false, {at: 1}, 2], 0]);
    // With no row marked a selection action is in the menu, for that row alone.
    await tap('[data-do^="menu:a"]');
    await tap('[data-do^="action:2"]');
    equal(fake.calls.at(-1), ["txn.categorize", {refs: [{r: "a"}], client: client("regular")}]);
});

test("a menu is put away by Cancel, a tap beside it, Esc and the tab's Back, without a call, and nothing is "
     + "refreshed under it", async () => {
    const waiting = {...MANY, refresh: {after: 2, call: {method: "assist.poll", params: {}}}};
    for (const leave of [({tap}) => tap('[data-do^="back"]'), ({tap}) => tap('[data-do^="escape"]'),
                         ({window, done}) => done(window.document.dispatch("keydown", {key: "Escape"})),
                         ({window, settled}) => settled(window.history.back())]) {
        const page = await loaded([], 800, waiting);
        await page.tap('[data-do^="menu:a"]');
        equal([where(page), page.window.timers.length], [[1, false, {at: 2}, 2], 0]);
        await leave(page);
        await page.settled(null);
        equal([where(page), page.window.all("[aria-modal]").length, page.fake.calls.length, page.window.timers.length],
              [[1, false, {at: 1}, 2], 0, 2, 1]);
    }
});

test("the root of the document says that a sheet is drawn for as long as one is, whatever put it away, and "
     + "the window stays where it was under it", async () => {
    const sorted = {...MANY, actions: [...MANY.actions, SORT]};
    const without = {...sorted, blocks: [listing([row("b")], "multi")]};
    const page = await loaded([asks(), {nav: "none"}, push(without)], 800, sorted);
    const {window, tap, done} = page;
    const said = () => window.document.documentElement.getAttribute(SHEET);
    // Bringing a sheet or its field into view moves the window in a browser that follows the standard.
    Object.assign(window, {scrollY: 240}).document.drift = 100;
    const states = [said()];
    for (const [open, shut] of [['[data-do^="menu:a"]', () => press(page, "Escape")],
                                ['[data-do^="help"]', () => tap('[data-do^="back"]')],
                                ['[data-do^="action:3"]', () => tap('[data-do^="submit"]')]]) {
        await tap(open);
        states.push(said());
        await shut();
        await page.settled(null);
        states.push(said());
    }
    // A menu whose row the screen no longer has is put away by the page, and what the root says with it.
    await tap('[data-do^="menu:a"]');
    states.push(said());
    window.resize(1280);
    await done();
    equal([states, said(), window.all("[aria-modal]").length, window.document.revealed.length, window.scrollY],
          [[null, "open", null, "open", null, "open", null, "open"], null, 0, 4, 240]);
});

test("a finger that rests on a row opens its menu, and the tap that ends the press does nothing", async () => {
    const page = await loaded([push(ONE)], 800, MANY);
    const {window, fake, c, done} = page;
    const [a, b] = window.all("[data-row]");
    // A finger that moves on is scrolling, and one that lifts early is a tap.
    b.dispatch("pointerdown", {clientX: 10, clientY: 10});
    b.dispatch("pointermove", {clientX: 12, clientY: 40});
    b.dispatch("pointerdown", {clientX: 10, clientY: 10});
    b.dispatch("pointerup");
    equal(window.timers.length, 0);
    b.dispatch("pointerdown", {clientX: 10, clientY: 10});
    b.dispatch("pointermove", {clientX: 12, clientY: 13});
    window.tick();
    await done();
    equal([c.top.cursor, window.all("[aria-modal]").length], ["b", 1]);
    window.all('[data-do^="action:1"]')[0].click();
    await done();
    equal(fake.calls.length, 2);
    // A mouse that is slow to let go is a click: it opens the row, not its menu. A pen rests as a finger does.
    window.all('[data-do^="back"]')[0].click();
    await done();
    b.dispatch("pointerdown", {clientX: 10, clientY: 10, pointerType: "mouse"});
    equal(window.timers.length, 0);
    b.dispatch("pointerdown", {clientX: 10, clientY: 10, pointerType: "pen"});
    equal(window.timers.length, 1);
    b.dispatch("pointerup");
    // The control of the menu and a checkbox are pressed, not held.
    window.all('[data-do^="mark:a"]')[0].dispatch("pointerdown", {});
    equal(window.timers.length, 0);
    ok(a !== b);
});

test("a tap on a row of a screen without an enter action opens the row's menu", async () => {
    const page = await loaded([], 800, {...MANY, actions: [EXCLUDE]});
    await page.tap('[data-row^="a"]');
    equal([page.window.all("[aria-modal]")[0].textContent, page.fake.calls.length], ["Row aExcludeCancel", 2]);
});

test("checkboxes mark rows, the bar's selection action is for the marked rows, and Clear unmarks them", async () => {
    const page = await loaded([{nav: "none"}, {nav: "reload"}, push({...MANY, blocks: [listing([row("b")], "multi")]})],
                              800, MANY);
    const {window, fake, c, tap} = page;
    equal([checked(window), window.all("[role]").filter(e => e.getAttribute("role") === "group").length],
          [["false", "false", "false"], 0]);
    await tap('[data-do^="mark:c"]');
    await tap('[data-do^="mark:a"]');
    await tap('[data-do^="mark:b"]');
    await tap('[data-do^="mark:c"]');
    equal([checked(window), [...c.marked].sort(), fake.calls.length], [["true", "true", "false"], ["a", "b"], 2]);
    ok(window.text().endsWith("2 markedCategorizeClear"), window.text());
    // While rows are marked the menu offers the row's actions only.
    await tap('[data-do^="menu:a"]');
    equal(window.all("[aria-modal]")[0].textContent, "Row ascreen.transactionExcludeCancel");
    await tap('[data-do^="back"]');
    await tap('[data-do^="action:2"]');
    equal(fake.calls.at(-1), ["txn.categorize", {refs: [{r: "a"}, {r: "b"}], client: client("regular")}]);
    await tap('[data-do^="unmark"]');
    equal([checked(window), c.marked.size, window.text().includes("marked")], [["false", "false", "false"], 0, false]);
    // An answer that changes the screen ends the marks, as in the terminal.
    await tap('[data-do^="mark:a"]');
    await tap('[data-do^="mark:b"]');
    await tap('[data-do^="action:2"]');
    equal([checked(window), [...c.marked]], [["false"], []]);
});

// Downloads and messages

test("a download is handed to the browser under the last part of the name the core gave", async () => {
    const download = {name: "exports/budget-config.yaml", media_type: "application/yaml", data_b64: "YTogMQo="};
    const {window, tap} = await loaded([{nav: "none", download, message: {level: "info", text: "Exported."}},
                                        {nav: "none", download: {name: "x.yaml", data_b64: "not base64!"},
                                         message: {level: "info", text: "Exported."}}]);
    await tap('[data-do^="action:1"]');
    equal([window.document.downloads, window.blobs.map(blob => [blob.type, String.fromCharCode(...blob.parts[0])]),
           banner(window), window.revoked],
          [[{name: "budget-config.yaml", url: "blob:1"}], [["application/yaml", "a: 1\n"]], ["Exported."], []]);
    window.tick();
    equal(window.revoked, ["blob:1"]);
    await tap('[data-do^="action:1"]');
    equal(window.document.downloads.length, 1);
    ok(banner(window)[0].startsWith("Exported. The download was not saved: "), banner(window)[0]);
});

test("a message stays until it is dismissed or the next call, and a failure says what failed", async () => {
    const {window, fake, tap} = await loaded([{nav: "none", message: {level: "info", text: "Saved."}},
                                              new RpcError(-32000, "March has no budget yet."),
                                              new TypeError("no such thing")]);
    await tap('[data-do^="action:1"]');
    equal(banner(window), ["Saved."]);
    await tap('[data-do^="dismiss"]');
    equal([banner(window), fake.calls.length], [[], 3]);
    const said = [];
    for (let n = 0; n < 2; n++) {
        await tap('[data-do^="action:1"]');
        said.push(...banner(window));
    }
    equal(said, ["March has no budget yet.", "The page failed: TypeError: no such thing"]);
});

test("a call that fails under a form says so on the sheet, and the form stays to be sent again", async () => {
    const page = await loaded([asks(), new TransportError("could not reach the core"), {nav: "none"}]);
    const {window, tap} = page;
    await tap('[data-do^="action:1"]');
    await tap('[data-do^="submit"]');
    equal([window.all("[aria-modal]")[0].textContent.startsWith("could not reach the core×Search"), where(page)],
          [true, [1, true, {at: 2}, 2]]);
    await tap('[data-do^="submit"]');
    await page.settled(null);
    equal(where(page), [1, false, {at: 1}, 2]);
});

// The window's width. Safari on a phone says `resize` whenever its bars come and go, and a Mac many times while
// a window is dragged.

const COLUMNS = {...HOME, blocks: [LIST]};
const headers = window => window.all("[scope]").filter(e => e.getAttribute("scope") === "col").length;

/** A page on a list of five fields, and what resizing its window to a width then changes in the document. */
async function resized(script = []) {
    const page = await loaded(script, 800, COLUMNS);
    const {changes} = page.window.document;
    const to = async width => {
        changes.length = 0;
        page.window.resize(width);
        await page.done();
        return [...changes];
    };
    return {...page, to};
}

test("a resize that leaves the width as it was does nothing", async () => {
    const {window, fake, to} = await resized();
    equal([await to(800), await to(800), headers(window), fake.calls.length], [[], [], 5, 2]);
});

test("a width that changes inside a size is drawn once, without a call and without the busy state", async () => {
    const {window, fake, to} = await resized();
    const changes = await to(641);
    equal([headers(window), fake.calls.length], [4, 2]);
    // The fifth column goes: its header, its cell in each of the three rows of cells, and the heading's span.
    equal(changes, ["no child", "colspan=5", "no child", "no child", "no child"]);
    const back = await to(1099);
    equal([back.filter(change => change !== "child"), headers(window), fake.calls.length],
          [["scope=col", "colspan=6"], 5, 2]);
});

test("a width that crosses a size loads the screen again for the new size", async () => {
    const {window, fake, to} = await resized([push(COLUMNS), push(COLUMNS), push(COLUMNS)]);
    const changes = await to(639);
    equal([headers(window), fake.calls.at(-1), fake.calls.length], [0, ["ui.home", {client: client("compact")}], 3]);
    ok(changes.includes("aria-busy=true") && changes.includes("no aria-busy"), `${changes}`);
    await to(1100);
    equal([headers(window), fake.calls.at(-1)[1].client.size, fake.calls.length], [5, "wide", 4]);
    // Across two sizes and back before the first call is made: the screen is loaded for the size it ends at.
    window.resize(500);
    window.resize(1200);
    await to(1200);
    equal([headers(window), fake.calls.at(-1)[1].client.size, fake.calls.length], [5, "wide", 4]);
});

test("the rows after the first page are fetched by the button, and when it comes near what is shown", async () => {
    const [first, page] = pages(listing([0, 1, 2, 3, 4, 5, 6].map(n => row(`t${n}`))), 3);
    const {window, fake, tap, done} = await loaded([page({after: 3}), page({after: 6})], 800,
                                                   {...HOME, blocks: [first]});
    equal([rows(window).length, window.observed.length], [3, 1]);
    ok(window.text().endsWith("Load more rows3 loaded so far"), window.text());
    await tap('[data-do^="more:0"]');
    equal([rows(window).length, window.observed.length, fake.calls.at(-1)[1].after], [6, 1, 3]);
    window.near(window.observed[0]);
    await done();
    equal([rows(window).length, window.observed.length, window.all('[data-do^="more"]').length], [7, 0, 0]);
});

test("rows that did not come are not asked for again by coming near, only by the button", async () => {
    const [first, page] = pages(listing([0, 1, 2, 3, 4, 5, 6].map(n => row(`t${n}`))), 3);
    const {window, fake, tap, done} = await loaded([new TransportError("down"), page({after: 3}), page({after: 6})],
                                                   800, {...HOME, blocks: [first]});
    for (let n = 0; n < 3; n++) {
        window.near(window.observed[0]);
        await done();
    }
    equal([rows(window).length, fake.calls.length, banner(window)], [3, 3, ["down"]]);
    await tap('[data-do^="more:0"]');
    window.near(window.observed[0]);
    await done();
    equal([rows(window).length, fake.calls.length, banner(window)], [7, 5, []]);
});

test("a screen's refresh is called when its seconds have passed, and not again once it has failed", async () => {
    const waiting = {...HOME, refresh: {after: 2, call: {method: "assist.poll", params: {proposal: 4}}}};
    const {window, fake, tap, done} = await loaded([{nav: "none"}, {nav: "none", form: {title: "F"}},
                                                    new TransportError("down"), push(waiting)], 800, waiting);
    equal(window.timers.map(timer => timer.after), [2000]);
    window.tick();
    await done();
    equal([fake.calls.at(-1), window.timers.length], [["assist.poll", {proposal: 4, client: client("regular")}], 1]);
    // Not while a form is open, and from the start when it has closed.
    await tap('[data-do^="action:1"]');
    equal(window.timers.length, 0);
    await tap('[data-do^="back"]');
    equal(window.timers.length, 1);
    // Not while the tab is hidden, and at once when it shows again.
    window.document.hidden = true;
    window.tick();
    await done();
    equal(fake.calls.length, 4);
    window.document.hidden = false;
    window.document.dispatch("visibilitychange");
    await done();
    equal([fake.methods().at(-1), banner(window), window.timers.length], ["assist.poll", ["down"], 0]);
    await tap('[data-do^="action:1"]');
    equal([fake.calls.length, window.timers.length], [6, 1]);
});

test("a core that cannot be reached or speaks another protocol is said, with a way to try again", async () => {
    for (const [answer, said] of [
        [new TransportError("could not reach the core for system.hello: gone"),
         "could not reach the core for system.hello: gone"],
        [{core_version: "9.0", protocol: [2, 3]},
         "The core (9.0) speaks protocol 2, 3, and this page speaks only 1. Load the page again."]]) {
        const window = new Window();
        const fake = new Core(answer, HELLO, push(HOME));
        const page = start({window, document: window.document, call: async (...sent) => fake.call(...sent)});
        await page.done();
        equal([window.text(), fake.calls.length], [`${said}×Try again`, 1]);
        window.all('[data-do^="home"]')[0].click();
        await page.done();
        equal([window.text().startsWith("Home"), fake.methods()], [true, ["system.hello", "system.hello", "ui.home"]]);
    }
    // Without a screen `r` tries again, and no other key is the page's.
    const window = new Window();
    const fake = new Core(new TransportError("gone"), HELLO, push(HOME));
    const page = start({window, document: window.document, call: async (...sent) => fake.call(...sent)});
    await page.done();
    equal(["j", "?", "Enter", "q", "r"].map(key => window.document.dispatch("keydown", {key}).defaultPrevented),
          [false, false, false, false, true]);
    await page.done();
    equal([window.text().startsWith("Home"), fake.methods()], [true, ["system.hello", "system.hello", "ui.home"]]);
});

// dom.js

const HOSTILE = "<img src=x onerror=alert(1)><script>alert(2)</script>";

test("what the core says is put into the page as text, and no element is made of it", async () => {
    const hostile = {...HOME, title: HOSTILE, blocks: [{type: "text", lines: [HOSTILE, {text: HOSTILE}]}]};
    const {window} = await loaded([], 800, hostile);
    equal(window.text(), `${HOSTILE}TransactionsHelp${HOSTILE}${HOSTILE}`);
    equal([...new Set(window.made)].sort(), ["button", "div", "footer", "h1", "header", "main", "nav", "p", "section"]);
});

test("an element is made only of a listed tag and given only a listed attribute", () => {
    const window = new Window();
    const draw = drawer(window.document, window.document.root);
    const refused = tree => {
        try {
            draw(tree);
        } catch (e) {
            return e.message;
        }
        return null;
    };
    equal([{tag: "script", attrs: {}, children: ["alert(1)"]}, h("p", {onclick: "alert(1)"}), h("p", {style: "x"}),
           h("div", {}, h("iframe")), h("p", {class: "fine"}, "text")].map(refused),
          ["the page does not make an element of the tag script", "the page does not set the attribute onclick",
           "the page does not set the attribute style", "the page does not make an element of the tag iframe", null]);
});

test("a table that is wider than its box is said on the box, for as long as it is and the box is its box", () => {
    const window = new Window();
    const draw = drawer(window.document, window.document.root);
    const page = (...sections) => h("div", {}, sections.map(names => h("section", {class: names}, h("table"))));
    const said = () => window.all("section").map(box => box.getAttribute(WIDE));
    const measure = (...widths) => window.all("table").forEach(
        (table, n) => Object.assign(table, {offsetWidth: widths[n]}).parentNode.clientWidth = 600);
    // The fake lays nothing out: until a width is given no table is wider than anything.
    draw(page("list", "list"));
    equal(said(), [null, null]);
    measure(700, 600);
    draw(page("list", "list"));
    equal(said(), ["table", null]);
    const changes = window.document.changes.length;
    draw(page("list", "list"));
    equal(window.document.changes.length, changes);
    measure(600, 601);
    draw(page("list", "list"));
    equal(said(), [null, "table"]);
    // The element that was the box of a table is kept for what is drawn in its place.
    draw(h("div", {}, h("section", {class: "list"}, h("table")), h("section", {class: "detail"}, h("dl"))));
    equal(said(), [null, null]);
});

test("a new drawing changes what differs and keeps the elements that stay", () => {
    const window = new Window();
    const draw = drawer(window.document, window.document.root.appendChild(window.document.createElement("div")));
    const root = window.document.root;
    draw(h("div", {class: "app", title: "t"}, h("p", {}, "one"), h("button", {"data-do": "back"}, "Back"), "tail"));
    const [app] = root.childNodes[0].childNodes;
    const [p, button] = app.childNodes;
    const [label] = button.childNodes;
    draw(h("div", {class: "app busy"}, h("p", {}, "two"), h("button", {"data-do": "back"}, "Back")));
    equal([root.textContent, [...app.attributes]], ["twoBack", [["class", "app busy"]]]);
    ok(root.childNodes[0].childNodes[0] === app && app.childNodes[0] === p && app.childNodes[1] === button
       && button.childNodes[0] === label);
    draw(h("div", {class: "app"}, h("h1", {}, "two"), h("button", {"data-do": "home"}, "Back", h("span", {}, "!"))));
    equal([root.textContent, app.childNodes[0] === p, app.childNodes[1] === button, button.getAttribute("data-do")],
          ["twoBack!", false, true, "home"]);
});
