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

// The cases of the terminal client's controller (tui/tests/test_controller.py and test_controller_golden.py),
// ported with their names.

import {Controller, cursorRows, loaded, unfinished} from "../controller.js";
import {sizeFor} from "../layout.js";
import {RpcError, TransportError} from "../rpc.js";
import {equal, ok, test} from "./runner.js";
import {CLIENT, Core, action, call, copy, goldenPages, goldens, listing, pages, push, row,
        screen} from "./support.js";

const HOME = screen("ui.home", [listing([row("a"), row("b")])]);
const sources = c => c.stack.map(entry => entry.source.method);

async function started(...script) {
    const fake = new Core(push(HOME), ...script);
    const c = new Controller(fake.call, CLIENT);
    await c.openHome();
    return [c, fake];
}

// Navigation

test("open home", async () => {
    const [c, fake] = await started();
    equal(fake.calls, [["ui.home", {client: CLIENT}]]);
    equal(c.screen, HOME);
    equal(c.stack.map(entry => entry.source), [HOME.source]);
    equal(c.top.cursor, "a");
    equal(CLIENT, {protocol: 1, kind: "web", size: "regular"});
});

test("push replace pop", async () => {
    const one = screen("screen.transactions", [listing([row("t1"), row("t2")])], {month: "2026-03"});
    const two = screen("screen.transactions", [listing([row("t9")])], {month: "2026-04"});
    const three = screen("screen.transaction", [], {ref: {txn: "t9"}});
    const [c, fake] = await started(push(one), {nav: "replace", screen: two}, push(three), {nav: "pop"}, push(one));
    await c.runAction(action("t", "screen.transactions"));
    c.moveCursor("t2");
    await c.runAction(action("]", "screen.transactions", "screen", {month: "2026-04", nav: "replace"}));
    equal(sources(c), ["ui.home", "screen.transactions"]);
    equal(c.top.source, two.source);
    equal(c.top.cursor, "t9");
    await c.runAction(action("enter", "screen.transaction", "row"));
    equal(c.stack.length, 3);
    await c.runAction(action("x", "txn.hide"));
    equal(fake.calls.at(-1), ["screen.transactions", {month: "2026-04", client: CLIENT}]);
    equal(sources(c), ["ui.home", "screen.transactions"]);
    equal(c.screen, one);
});

test("pop on first screen stays and reloads", async () => {
    const [c, fake] = await started({nav: "pop"}, push(HOME));
    await c.runAction(action("x", "txn.hide"));
    equal(c.stack.length, 1);
    equal(fake.calls.at(-1), ["ui.home", {client: CLIENT}]);
});

test("reload keeps cursor on surviving row", async () => {
    const [c, fake] = await started({nav: "reload"},
                                    push(screen("ui.home", [listing([row("z"), row("a"), row("b")])])));
    c.moveCursor("b");
    c.setScroll(3);
    await c.runAction(action("x", "txn.hide"));
    equal(fake.calls.at(-1), ["ui.home", {client: CLIENT}]);
    equal([c.top.cursor, c.top.scroll], ["b", 3]);
    equal(c.screen.blocks[0].rows[0].id, "z");
});

test("reload moves cursor when row is gone", async () => {
    const [c] = await started(push(screen("ui.home", [listing([row("a"), row("c")])])),
                              push(screen("ui.home", [listing([row("a")])])),
                              push(screen("ui.home", [listing([row("t", {kind: "total"})])])));
    c.moveCursor("b");
    await c.reload();
    equal(c.top.cursor, "c");
    await c.reload();
    equal(c.top.cursor, "a");
    await c.reload();
    equal(c.top.cursor, null);
});

test("none with message", async () => {
    const [c] = await started({nav: "none", message: {level: "info", text: "Saved."}});
    const before = [...c.stack];
    await c.runAction(action("s", "config.save"));
    equal(c.message, {level: "info", text: "Saved."});
    ok(c.stack.length === 1 && c.stack[0] === before[0]);
    equal(c.screen, HOME);
});

test("download", async () => {
    const got = [];
    const download = {name: "budget.yaml", media_type: "application/yaml", data_b64: "eA=="};
    const fake = new Core(push(HOME), {nav: "none", download});
    const c = new Controller(fake.call, CLIENT, d => got.push(d));
    await c.openHome();
    await c.runAction(action("e", "config.export"));
    equal(got, [download]);
    equal(c.stack.length, 1);
});

test("errors leave everything but the message", async () => {
    for (const [error, text] of [[new RpcError(-32000, "March has no budget yet."), "March has no budget yet."],
                                 [new TransportError("could not connect"), "could not connect"]]) {
        const [c] = await started(error);
        c.moveCursor("b");
        const [entry, top] = [c.top, copy([c.top.source, c.top.cursor, c.top.scroll])];
        await c.runAction(action("t", "screen.transactions"));
        equal(c.message, {level: "error", text});
        ok(c.stack.length === 1 && c.top === entry);
        equal([c.top.source, c.top.cursor, c.top.scroll], top);
    }
});

test("an error that is not the core's or the connection's is not taken for a message", async () => {
    const [c] = await started(new TypeError("a mistake in the page"));
    let thrown = null;
    await c.reload().catch(e => { thrown = e; });
    ok(thrown instanceof TypeError);
    equal(c.message, null);
});

test("failed reload keeps screen", async () => {
    const [c] = await started(new TransportError("down"));
    await c.reload();
    equal(c.screen, HOME);
    equal(c.message.text, "down");
});

test("back fetches the screen it returns to and keeps its cursor and scroll", async () => {
    // What was changed from the screen above shows on the one below: its source answers anew.
    const now = screen("ui.home", [listing([row("z"), row("a"), row("b")])]);
    const [c, fake] = await started(push(screen("screen.transaction", [], {ref: {txn: "b"}})), push(now));
    c.moveCursor("b");
    c.setScroll(3);
    await c.runAction(action("enter", "screen.transaction", "row"));
    c.message = {level: "info", text: "Excluded."};
    equal(await c.back(), true);
    equal(fake.calls.at(-1), ["ui.home", {client: CLIENT}]);
    equal([c.screen, c.top.cursor, c.top.scroll, c.message, c.stack.length], [now, "b", 3, null, 1]);
    equal(await c.back(), false);
    equal([c.stack.length, fake.calls.length], [1, 3], "the first screen is left without a call");
});

test("back when the call fails shows the screen as it was and the error", async () => {
    const [c] = await started(push(screen("screen.imports", [listing([row("f1")])])), new TransportError("down"));
    c.moveCursor("b");
    await c.runAction(action("i", "screen.imports"));
    equal(await c.back(), true);
    equal([c.screen, c.top.cursor, c.stack.length, c.message], [HOME, "b", 1, {level: "error", text: "down"}]);
});

test("set size", async () => {
    const [c, fake] = await started(push(HOME), push(HOME));
    await c.setSize(sizeFor(800));
    equal(fake.calls.length, 1);
    await c.setSize(sizeFor(639));
    equal(fake.calls.at(-1), ["ui.home", {client: {...CLIENT, size: "compact"}}]);
    await c.setSize(sizeFor(390));
    equal(fake.calls.length, 2);
    await c.setSize(sizeFor(1100));
    equal(fake.calls.at(-1)[1].client.size, "wide");
});

// Refresh (05 §5): the cases of the terminal client's poll, which its app's tests hold.

const WAITING = {...HOME, refresh: {after: 2, call: {method: "assist.poll", params: {proposal: 4}}}};

test("a refresh sends the screen's call, and an answer that changes nothing leaves the message", async () => {
    const [c, fake] = await started(push(WAITING), {nav: "none"},
                                    {nav: "none", message: {level: "info", text: "Ready."}});
    await c.runAction(action("w", "screen.proposal"));
    c.message = {level: "info", text: "Asked."};
    equal(await c.poll(), true);
    equal(fake.calls.at(-1), ["assist.poll", {proposal: 4, client: CLIENT}]);
    equal([c.message.text, c.stack.length], ["Asked.", 2]);
    equal(await c.poll(), true);
    equal(c.message.text, "Ready.");
});

test("a refresh that brings a screen is applied as any result, and one that fails says so", async () => {
    const [c] = await started(push(WAITING), {nav: "replace", screen: HOME}, new TransportError("down"));
    await c.runAction(action("w", "screen.proposal"));
    equal(await c.poll(), true);
    equal([c.screen, c.stack.length], [HOME, 2]);
    c.top.screen = WAITING;
    equal(await c.poll(), false);
    equal(c.message, {level: "error", text: "down"});
});

// Paging: a list of seven rows and a total, sent three rows at a time (05 §12, 07 §3).

const ROWS = [...[0, 1, 2, 3, 4, 5, 6].map(n => row(`t${n}`)), row("sum", {ref: false, kind: "total"})];
const ids = block => block.rows.map(r => r.id);

/** A controller on the list's first page, with what answers its `more`. */
async function paged(script = [], rows = ROWS) {
    const [first, page] = pages(listing(rows), 3, {month: "2026-03"});
    const fake = new Core(push({...HOME, blocks: [first]}), ...script);
    const c = new Controller(fake.call, CLIENT);
    await c.openHome();
    return {c, fake, block: c.screen.blocks[0], after: (...starts) => starts.map(after => page({after}))};
}

test("more puts the rows before the totals and sends the call with only the client", async () => {
    const {c, fake, block, after} = await paged();
    fake.next(...after(3, 6));
    const sent = copy(block.more);
    equal(await c.more(block), true);
    equal(fake.calls.at(-1), ["ui.home.more", {month: "2026-03", after: 3, client: CLIENT}]);
    equal(ids(block), ["t0", "t1", "t2", "t3", "t4", "t5", "sum"]);
    equal(block.more, {method: "ui.home.more", params: {month: "2026-03", after: 6}});
    equal(sent.params, {month: "2026-03", after: 3});
    equal(await c.more(block), true);
    equal(ids(block), ROWS.map(r => r.id));
    ok(!("more" in block));
    equal(await c.more(block), false);
    equal(fake.calls.length, 3);
    equal(c.message, null);
});

test("a failed more leaves the rows and its message goes when the next one comes", async () => {
    const {c, fake, block, after} = await paged([new TransportError("down"), new RpcError(-32000, "Not now.")]);
    fake.next(...after(3, 6));
    const before = copy(block);
    for (const said of ["down", "Not now."]) {
        equal(await c.more(block), false);
        equal(c.message, {level: "error", text: said});
        equal(block, before);
    }
    equal(await c.more(block), true);
    equal(c.message, null);
    equal(loaded(block), 6);
    // A message that came since is not the failure's, and stays.
    c.message = {level: "info", text: "Saved."};
    equal(await c.more(block), true);
    equal(c.message.text, "Saved.");
});

test("an answer without rows is an error and an empty page ends the list", async () => {
    const {c, fake, block} = await paged([{nav: "none"}, push(HOME)]);
    const before = copy(block);
    for (let n = 0; n < 2; n++) {
        equal(await c.more(block), false);
        equal(c.message.text, "The core sent no rows for the rest of a list.");
        equal(block, before);
    }
    fake.next({nav: "none", rows: {rows: [], more: block.more}});
    equal(await c.more(block), true);
    equal([ids(block), "more" in block], [ids(before), false]);
});

test("load rest fetches page by page to the end and stops where a page fails", async () => {
    const {c, fake, block, after} = await paged();
    fake.next(...after(3), new TransportError("down"), ...after(6));
    await c.loadRest();
    equal([loaded(block), c.message.text, fake.calls.length], [6, "down", 3]);
    await c.loadRest();
    equal([loaded(block), c.message, fake.calls.length], [7, null, 4]);
    await c.loadRest();
    equal(fake.calls.length, 4);
});

test("a reload fetches pages until the cursor row is back", async () => {
    const {c, fake, block, after} = await paged();
    fake.next(...after(3, 6));
    await c.loadRest();
    c.moveCursor("t4");
    fake.next(push({...HOME, blocks: [pages(block, 3, {month: "2026-03"})[0]]}), ...after(3));
    await c.reload();
    equal(fake.methods().slice(3), ["ui.home", "ui.home.more"]);
    equal(c.top.cursor, "t4");
    // The third page was here before the reload and is fetched when the cursor nears it again.
    equal(c.screen.blocks[0].more.params.after, 6);
});

test("a reload fetches as many rows as were here when the cursor row is gone", async () => {
    const {c, fake, block, after} = await paged();
    fake.next(...after(3, 6));
    await c.loadRest();
    c.moveCursor("t6");
    const longer = [...[0, 1, 2, 3, 4, 5].map(n => row(`t${n}`)), ...[0, 1, 2, 3, 4].map(n => row(`u${n}`)),
                    ROWS.at(-1)];
    const [first, page] = pages({...block, rows: longer}, 3, {month: "2026-03"});
    fake.next(push({...HOME, blocks: [first]}), page({after: 3}), page({after: 6}));
    await c.reload();
    equal(fake.calls.length, 6);
    equal(loaded(c.screen.blocks[0]), 9);
    equal(c.top.cursor, "u0");
});

test("a reload whose page fails keeps what came and says so", async () => {
    const {c, fake, block, after} = await paged();
    fake.next(...after(3, 6));
    await c.loadRest();
    c.moveCursor("t6");
    fake.next(push({...HOME, blocks: [pages(block, 3, {month: "2026-03"})[0]]}), new TransportError("down"));
    await c.reload();
    equal([loaded(c.screen.blocks[0]), c.top.cursor, c.message.text], [3, "t2", "down"]);
});

// The merges (05 §8)

test("screen action adds only client", async () => {
    const [c, fake] = await started(push(HOME));
    const a = action("t", "screen.transactions", "screen", {month: "2026-03", nav: "replace"});
    await c.runAction(a);
    equal(fake.calls.at(-1), ["screen.transactions", {month: "2026-03", nav: "replace", client: CLIENT}]);
    equal(a.call.params, {month: "2026-03", nav: "replace"});
});

test("a field's sort is sent with only the client, and a field without one sends nothing", async () => {
    const sort = call("screen.transactions", {sort: "amount", nav: "replace"});
    const block = {...listing([row("a")]), fields: ["odd", {name: "m", title: "M", role: "title"},
                                                    {name: "a", title: "A", sort: {hint: "Sorts.", call: sort}}]};
    const [c, fake] = await started({...push(HOME), nav: "replace"});
    // The places are those of the fields that are fields, as views.js counts them.
    equal([await c.sort(block, 0), await c.sort(null, 0), fake.calls.length], [false, false, 1]);
    equal([await c.sort(block, 1), fake.calls.at(-1), c.stack.length],
          [true, ["screen.transactions", {sort: "amount", nav: "replace", client: CLIENT}], 1]);
    equal(sort.params, {sort: "amount", nav: "replace"});
});

test("row action adds ref", async () => {
    const [c, fake] = await started(push(HOME));
    c.moveCursor("b");
    await c.runAction(action("enter", "screen.transactions", "row", {month: "2026-03"}));
    equal(fake.calls.at(-1), ["screen.transactions", {month: "2026-03", ref: {r: "b"}, client: CLIENT}]);
});

test("row without ref does nothing", async () => {
    const [c, fake] = await started(push(screen("s", [listing([row("x", {ref: false})])])));
    await c.runAction(action("t", "s"));
    equal(await c.runAction(action("enter", "screen.transaction", "row")), false);
    equal(fake.calls.length, 2);
});

test("selection action adds refs", async () => {
    const rows = [row("g", {ref: false, kind: "group"}), row("t1"), row("t2"), row("t3"), row("tot", {kind: "total"})];
    const [c, fake] = await started(push(screen("s", [listing(rows, "multi")])), {nav: "none", form: {title: "F"}});
    await c.runAction(action("t", "s"));
    for (const id of ["t3", "t1", "tot", "g"]) {
        c.toggleMark(id);
    }
    await c.runAction(action("a", "txn.categorize.form", "selection"));
    equal(fake.calls.at(-1), ["txn.categorize.form", {refs: [{r: "t1"}, {r: "t3"}], client: CLIENT}]);
    equal(c.marked, new Set(["t1", "t3"]));
});

test("selection without marks uses cursor row", async () => {
    const [c, fake] = await started(push(screen("s", [listing([row("t1"), row("t2")], "multi")])), {nav: "none"});
    await c.runAction(action("t", "s"));
    c.moveCursor("t2");
    await c.runAction(action("a", "txn.categorize.form", "selection"));
    equal(fake.calls.at(-1)[1].refs, [{r: "t2"}]);
});

test("marks only in multi lists and cleared on change", async () => {
    const multi = screen("s", [listing([row("t1"), row("t2")], "multi")]);
    const [c] = await started(push(multi), push(screen("s", [listing([row("t1")], "multi")])), {nav: "reload"},
                              push(multi));
    c.toggleMark("a");
    equal(c.marked, new Set());
    await c.runAction(action("t", "s"));
    c.toggleMark("t1");
    c.toggleMark("t2");
    await c.reload();
    equal(c.marked, new Set(["t1"]));
    await c.runAction(action("x", "txn.hide"));
    equal(c.marked, new Set());
});

// Forms

const FORM = {title: "Assign an account",
              fields: [{name: "account", label: "Account", type: "choice", required: true,
                        options: [{value: "a", label: "A"}]}],
              submit: {method: "import.assign", params: {ref: {file: 8}}}, submit_label: "Assign"};

test("open errors submit", async () => {
    const again = {...FORM, fields: [{...FORM.fields[0], value: "", error: "Choose an account."}]};
    const [c, fake] = await started({nav: "none", form: FORM}, {nav: "none", form: again}, {nav: "reload"}, push(HOME));
    await c.runAction(action("s", "import.assign", "row"));
    equal(fake.calls.at(-1), ["import.assign", {ref: {r: "a"}, client: CLIENT}]);
    equal(c.form, FORM);
    await c.submitForm({account: ""});
    equal(fake.calls.at(-1), ["import.assign", {ref: {file: 8}, values: {account: ""}, client: CLIENT}]);
    equal(c.form, again);
    await c.submitForm({account: "a"});
    equal(c.form, null);
    equal(fake.calls.at(-1), ["ui.home", {client: CLIENT}]);
    equal(FORM.submit.params, {ref: {file: 8}});
});

test("submit error keeps form", async () => {
    const [c] = await started({nav: "none", form: FORM}, new RpcError(-32000, "No such file."));
    await c.runAction(action("s", "import.assign"));
    await c.submitForm({account: "a"});
    equal(c.form, FORM);
    equal(c.message.text, "No such file.");
});

test("cancel and back close form", async () => {
    const [c, fake] = await started({nav: "none", form: FORM}, {nav: "none", form: FORM});
    await c.runAction(action("s", "import.assign"));
    c.cancelForm();
    equal(c.form, null);
    await c.runAction(action("s", "import.assign"));
    equal(await c.back(), true);
    equal(c.form, null);
    equal(c.stack.length, 1);
    equal(fake.calls.length, 3);
});

test("confirmation sends empty values", async () => {
    const confirm = {...FORM, fields: [], submit: {method: "import.withdraw", params: {ref: {file: 4}}}};
    const [c, fake] = await started({nav: "none", form: confirm}, {nav: "pop"}, push(HOME));
    await c.runAction(action("w", "import.withdraw"));
    await c.submitForm({});
    equal(fake.calls[2], ["import.withdraw", {ref: {file: 4}, values: {}, client: CLIENT}]);
});

// Over the golden answers of the protocol

async function onScreen(s) {
    const fake = new Core();
    fake.otherwise = {nav: "none"};
    const c = new Controller(fake.call, CLIENT, () => {});
    await c.apply({nav: "push", screen: copy(s)});
    return [c, fake];
}

test("there are golden results", () => {
    ok(goldens().length > 40);
    ok(goldens().some(([, result]) => result.download));
});

test("apply accepts every result", async () => {
    const home = screen("ui.home");
    for (const [name, result] of goldens()) {
        const downloads = [];
        const fake = new Core();
        fake.otherwise = {nav: "push", screen: home};
        const c = new Controller(fake.call, CLIENT, d => downloads.push(d));
        await c.apply({nav: "push", screen: home});
        await c.apply(result);
        equal(c.message, result.message ?? null, name);
        equal(c.form, result.form ?? null, name);
        equal(downloads, "download" in result ? [result.download] : [], name);
        const shown = c.stack.map(entry => entry.screen);
        if (result.nav === "push") {
            equal(shown, [home, result.screen], name);
        } else if (result.nav === "replace") {
            equal(shown, [result.screen], name);
        } else {
            equal(shown.length, 1, name);
        }
    }
});

test("every action sends its call with only the merges", async () => {
    for (const [name, result] of goldens().filter(([, r]) => "screen" in r)) {
        for (const a of result.screen.actions) {
            const [c, fake] = await onScreen(result.screen);
            const withRef = cursorRows(result.screen).filter(r => "ref" in r);
            if (withRef.length) {
                c.moveCursor(withRef.at(-1).id);
            }
            await c.runAction(a);
            if (a.scope !== "screen" && !withRef.length) {
                equal(fake.calls, [], `${name} ${a.id}`);
                continue;
            }
            equal(fake.calls.length, 1, `${name} ${a.id}`);
            const [method, params] = fake.calls[0];
            const merges = {client: CLIENT, ...(a.scope === "row" ? {ref: withRef.at(-1).ref} : {}),
                            ...(a.scope === "selection" ? {refs: [withRef.at(-1).ref]} : {})};
            const own = Object.fromEntries(Object.entries(params).filter(([key]) => !(key in merges)));
            equal(method, a.call.method, `${name} ${a.id}`);
            equal(own, a.call.params, `${name} ${a.id}`);
            equal(Object.fromEntries(Object.keys(merges).map(key => [key, params[key]])), merges, `${name} ${a.id}`);
        }
    }
});

test("every more call on file is what the page sends but for its kind, and its answer is taken", async () => {
    const requests = goldenPages();
    ok(requests.length > 3);
    for (const [name, sent, answer] of requests) {
        const {client, ...params} = sent.params;
        const more = {method: sent.method, params};
        const first = goldens().map(([, r]) => r.screen)
            .filter(s => s && s.blocks.some(b => JSON.stringify(b.more) === JSON.stringify(more)));
        equal({...client, kind: "web"}, CLIENT, name);
        ok(first.length, `${name}: no golden screen has this call as the more of a list`);
        const [c, fake] = await onScreen(first[0]);
        fake.otherwise = answer;
        const [block, ...others] = unfinished(c.screen);
        equal(others, [], name);
        const before = loaded(block);
        equal(await c.more(block), true, name);
        equal(fake.calls, [[sent.method, {...params, client: CLIENT}]], name);
        equal(loaded(block) - before, answer.rows.rows.length, name);
        equal(block.more, answer.rows.more, name);
        equal(block.rows.at(-1).kind, first[0].blocks[c.screen.blocks.indexOf(block)].rows.at(-1).kind, name);
    }
});

test("every form submits its call with values", async () => {
    for (const [name, result] of goldens().filter(([, r]) => "form" in r)) {
        const [c, fake] = await onScreen(screen("ui.home"));
        await c.apply(result);
        const values = Object.fromEntries(result.form.fields.map(f => [f.name, f.value ?? ""]));
        await c.submitForm(values);
        equal(fake.calls, [[result.form.submit.method, {...result.form.submit.params, values, client: CLIENT}]], name);
    }
});
