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

import {cursorRows, enterAction} from "../controller.js";
import {ATTRIBUTES, TAGS} from "../dom.js";
import {columns, heading, roles, SHOWN, sizeFor} from "../layout.js";
import {FormState} from "../forms.js";
import {EVERYWHERE, MOVING, written} from "../keys.js";
import {cellText, formSheet, h, hasMenu, listed, menuActions, restActions, view} from "../views.js";
import {equal, ok, test} from "./runner.js";
import {LIST, SNAPSHOTS, UPDATE, action, call, field, form, goldens, listing, options, read, row, screen,
        write} from "./support.js";

// A phone held upright, a tablet held upright or a narrow window on a Mac, and a window on a Mac.
export const WIDTHS = [390, 800, 1280];
const FOLDER = "web/tests/snapshots";

/** A tree as indented text, one node to a line: what the snapshots hold. */
export function printed(node, indent = "") {
    if (typeof node === "string") {
        return `${indent}${JSON.stringify(node)}\n`;
    }
    const {class: names, ...attrs} = node.attrs;
    const head = indent + node.tag + (names ? `.${names.split(" ").join(".")}` : "")
        + Object.entries(attrs).map(([name, value]) => ` ${name}=${JSON.stringify(value)}`).join("");
    if (node.children.every(child => typeof child === "string")) {
        return `${head}${node.children.length ? ` ${JSON.stringify(node.children.join(""))}` : ""}\n`;
    }
    return `${head}\n${node.children.map(child => printed(child, indent + " ")).join("")}`;
}

const nodes = node => (typeof node === "string" ? [] : [node, ...node.children.flatMap(nodes)]);
/** Everything a tree says: the strings in it and the values of its attributes. */
const said = tree => new Set(nodes(tree).flatMap(
    node => [...node.children.filter(child => typeof child === "string"), ...Object.values(node.attrs)]));
const filled = result => ("form" in result ? new FormState(result.form) : null);
const drawn = (result, width, state = {}) => view({screen: result.screen, message: result.message,
                                                   form: filled(result), ...state}, width);
const screens = () => goldens().filter(([, result]) => "screen" in result);
const forms = () => goldens().filter(([, result]) => "form" in result);
/** The id of the first row of a screen that has a menu, or null. */
const menued = s => (hasMenu(s) ? cursorRows(s).find(r => "ref" in r)?.id ?? null : null);
const marking = s => new Set(cursorRows(s, "multi").map(r => r.id));
// The sheets of the page's own.
const menuOf = row => ({kind: "menu", row});
const [REST, HELP] = [{kind: "rest"}, {kind: "help"}];
/** What a tree lets the user ask for: every `data-do` in it. */
const does = tree => new Set(nodes(tree).map(node => node.attrs["data-do"]).filter(Boolean));
const words = node => node.children.join("");
/** What a help says, in order: of each entry what it is, its keys and, where it says so, what it does. */
const helped = tree => nodes(nodes(tree).find(node => node.attrs.class === "sheet help"))
    .filter(node => node.attrs.class === "item")
    .map(({children: [what, keys, ...said]}) => [words(what), keys.children.map(words), ...said.map(words)]);
/** Of the button of each action in a tree: the action's place, whether the button is in a sheet, its title,
 * and the lines under its label. */
function hinted(tree) {
    const over = new Set(nodes(nodes(tree).find(node => node.attrs.class?.startsWith("sheet ")) ?? ""));
    return nodes(tree).filter(node => node.tag === "button" && node.attrs["data-do"]?.startsWith("action:"))
        .map(node => [Number(node.attrs["data-do"].slice(7)), over.has(node), node.attrs.title ?? null,
                      node.children.filter(child => child.attrs?.class === "does").map(words)]);
}
/** The states a form is drawn in beside the one it opens in: each long choice with its options listed. */
function opened(form) {
    const closed = new FormState(form);
    return closed.fields.map((_, n) => n).filter(n => closed.many(n)).map(n => {
        const state = new FormState(form);
        state.list(n);
        return state;
    });
}
const on = (blocks, extra = {}) => ({...screen("ui.home", blocks), ...extra});
const lines = (tree, start) => printed(tree).split("\n").filter(line => line.trim().startsWith(start));

// Over the golden answers of the protocol

test("every golden screen and form at the three sizes is its snapshot", () => {
    const names = [];
    const wrong = [];
    for (const [name, result] of goldens().filter(([, r]) => "screen" in r || "form" in r)) {
        // A form that came without a screen is its sheet, which is the same at every width.
        const texts = WIDTHS.map(width => printed("screen" in result ? drawn(result, width)
            : formSheet(filled(result))));
        const text = texts.map((tree, n) => `== ${WIDTHS[n]} ==\n` + (
            n && tree === texts[n - 1] ? `as at ${WIDTHS[n - 1]}\n` : tree)).join("");
        const file = name.replace(/\.response\.json$/, ".txt");
        names.push(file);
        if (UPDATE) {
            if (!SNAPSHOTS.includes(file) || read(`${FOLDER}/${file}`) !== text) {
                write(`${FOLDER}/${file}`, text);
            }
        } else if (!SNAPSHOTS.includes(file) || read(`${FOLDER}/${file}`) !== text) {
            wrong.push(file);
        }
    }
    ok(names.length > 350 && forms().length > 150, `${names.length} snapshots, ${forms().length} forms`);
    equal(wrong, [], "these differ from what is drawn (scripts/dev/update-web-snapshots rewrites them)");
    equal(SNAPSHOTS.filter(file => !names.includes(file)), [], "snapshots of no golden screen or form");
});

/** The texts of a list that must be drawn at a width: the cells of the fields it shows there, a heading as the
 * one line it is, and what an empty list says. */
function rowTexts(block, width) {
    const shown = columns(block.fields, width) ?? Object.values(roles(block.fields));
    if (!block.rows.length) {
        return [block.empty_text];
    }
    return [...(width < 640 ? [] : shown.map(i => block.fields[i].title)), ...block.rows.flatMap(
        r => (heading(r, block.fields, cellText) ? [r.cells.map(cellText).filter(Boolean).join("  ")]
            : shown.map(i => cellText(r.cells[i]))))];
}

function sent(block, width) {
    switch (block.type) {
    case "list":
        return rowTexts(block, width);
    case "detail":
        return block.groups.flatMap(g => [g.title, ...g.items.flatMap(i => [i.label, cellText(i.value)])]);
    case "stats":
        return block.items.flatMap(i => [i.label, i.hint, cellText(i.value), i.note]);
    default:
        return block.lines.map(cellText);
    }
}

test("every action of a golden screen can be asked for at every size: the screen's in the toolbar, beside the "
     + "title or behind More; a row's in its menu; a selection's in the menu and, while rows are marked, in the "
     + "bar; and the help lists each with its key. What an action does is its button's title, and in a sheet "
     + "the line under its label", () => {
    const [seen, offered] = [new Set(), new Set()];
    const behind = {390: 0, 800: 0, 1280: 0};
    let entries = 0;
    for (const [name, result] of screens()) {
        const s = result.screen;
        const row = menued(s);
        // An action is asked for by its place among the screen's.
        const places = (...scopes) => s.actions.map((a, n) => [a, `action:${n}`])
            .filter(([a]) => scopes.includes(a.scope)).map(([, place]) => place);
        s.actions.forEach(a => seen.add(a.scope));
        for (const width of WIDTHS) {
            const whole = drawn(result, width);
            const trees = [whole, ...[{sheet: REST}, {sheet: menuOf(row)}, {marked: marking(s)}]
                .map(state => drawn(result, width, state))];
            const [plain, rest, menu, marked] = trees.map(does);
            equal(trees.flatMap(hinted).filter(([n, over, title, lines]) => {
                const hint = s.actions[n].hint;
                return !(hint && title === (over ? null : hint) && lines.join("|") === (over ? hint : ""));
            }), [], `${name} at ${width}: what the actions do`);
            // The toolbar shows no more than the size allows, and ends in More where something is behind it,
            // else in Help, which is then the last of what More lists.
            const bar = whole.children.find(node => node.tag === "nav").children.map(node => node.attrs["data-do"]);
            const over = restActions(s, width).length;
            equal([bar.length - 1 <= SHOWN[sizeFor(width)], bar.at(-1), rest.has("help")],
                  [true, over ? "rest" : "help", true], `${name} at ${width}: the toolbar`);
            equal(places("screen").filter(place => !(over ? rest : plain).has(place)), [], `${name} at ${width}`);
            behind[width] += over;
            // Without a row that has a ref there is nothing a row action could be for, here as in the terminal.
            if (cursorRows(s).some(r => "ref" in r)) {
                const missing = places("row", "selection").filter(place => !menu.has(place));
                // A row whose only action is the tap on it has no menu: the tap is that action.
                equal(row === null ? missing.filter(place => s.actions[place.slice(7)] !== enterAction(s)) : missing,
                      [], `${name} at ${width}: the menu`);
                s.actions.filter(a => a.scope !== "screen").forEach(a => offered.add(a.label));
            }
            if (marking(s).size) {
                equal(places("selection").filter(place => !marked.has(place)), [], `${name} at ${width}: the bar`);
                ok(marked.has("unmark"), name);
            }
        }
        const expected = ["screen", "row", "selection"].flatMap(
            scope => s.actions.filter(a => a.scope === scope).map(a => [a.label, [written(a.key)], a.hint]));
        equal(helped(drawn(result, 390, {sheet: HELP})).slice(0, expected.length), expected, `${name}: the help`);
        equal(listed(s, HELP).length, s.actions.length);
        entries += expected.length;
    }
    equal([...seen].sort(), ["row", "screen", "selection"]);
    ok(offered.size > 10 && offered.has("Categorize all"), [...offered].join(", "));
    ok(behind[390] > 500 && behind[800] > 250 && behind[1280] === 0 && entries > 1500, JSON.stringify(behind));
});

test("everything a golden form says is drawn: title, text, labels, values, errors, options and hints", () => {
    let checked = 0;
    for (const [name, result] of forms()) {
        const form = result.form;
        const states = [new FormState(form), ...opened(form)];
        const texts = new Set(states.flatMap(state => [...said(formSheet(state))]));
        const values = form.fields.filter(f => typeof f.value === "string" && f.type !== "choice")
            .filter(f => !(["month", "date"].includes(f.type) && !/^\d{4}-\d{2}(-\d{2})?$/.test(f.value)));
        const expected = [form.title, form.submit_label, "Cancel", ...form.text.map(cellText),
                          ...form.fields.flatMap(f => [f.label, f.error, ...(f.options ?? []).flatMap(
                              option => [option.label, option.hint])]),
                          ...values.map(f => f.value)].filter(Boolean);
        equal(expected.filter(text => !texts.has(text)), [], name);
        checked += expected.length;
        // A long choice that is not open says what is picked, and one that is open says every option.
        states.slice(1).forEach(state => equal(
            nodes(formSheet(state)).filter(n => n.attrs.role === "option").length,
            state.fields[state.open].options.length, name));
    }
    ok(checked > 5000, `only ${checked} texts were looked for`);
});

test("everything a golden screen says is drawn: title, status, message, screen actions and cells", () => {
    let checked = 0;
    // The last width has room for every field of every list.
    for (const width of [...WIDTHS, 4000]) {
        for (const [name, result] of screens()) {
            const s = result.screen;
            const expected = [s.title, s.subtitle, s.status, result.message?.text,
                              ...s.actions.filter(a => a.scope === "screen").map(a => a.label),
                              ...s.blocks.flatMap(block => sent(block, width))].filter(Boolean);
            // What the toolbar has no room for is said behind More, which lies over the screen.
            const texts = said(drawn(result, width, {sheet: REST}));
            equal(expected.filter(text => !texts.has(text)), [], `${name} at ${width}`);
            checked += expected.length;
            if (width === 4000) {
                const cells = s.blocks.filter(b => b.type === "list").flatMap(b => b.rows)
                    .filter(r => r.kind !== "group").flatMap(r => r.cells.map(cellText)).filter(Boolean);
                equal(cells.filter(text => !texts.has(text)), [], `${name}: cells at ${width}`);
            }
        }
    }
    ok(checked > 50000, `only ${checked} texts were looked for`);
});

test("the golden screens and forms are drawn with the tags and attributes dom.js makes, and it makes no "
     + "others", () => {
    const used = {tags: new Set(), attributes: new Set()};
    const take = tree => nodes(tree).forEach(node => {
        used.tags.add(node.tag);
        Object.keys(node.attrs).forEach(name => used.attributes.add(name));
    });
    for (const [, result] of screens()) {
        const s = result.screen;
        const cursor = cursorRows(s)[0]?.id ?? null;
        WIDTHS.forEach(width => [{cursor}, {sheet: menuOf(menued(s)), busy: true}, {marked: marking(s)},
                                 {sheet: REST}, {sheet: HELP}].forEach(state => take(drawn(result, width, state))));
    }
    const [, home] = screens()[0];
    for (const [, result] of forms()) {
        take(view({screen: home.screen, form: filled(result), key: 1}, 390));
        opened(result.form).forEach(state => take(formSheet(state, {busy: true})));
    }
    equal([...used.tags].filter(tag => !TAGS.has(tag)), []);
    equal([...used.attributes].filter(name => !ATTRIBUTES.has(name)), []);
    equal([[...TAGS].filter(tag => !used.tags.has(tag)), [...ATTRIBUTES].filter(name => !used.attributes.has(name))],
          [[], []], "listed in dom.js and drawn by nothing");
});

test("a tap acts on a row that has a ref where the screen has an enter action or a menu, and only there", () => {
    let rows = 0;
    for (const [name, result] of screens()) {
        const acts = enterAction(result.screen) !== null || hasMenu(result.screen);
        const expected = acts ? cursorRows(result.screen).filter(r => "ref" in r).map(r => r.id) : [];
        for (const width of WIDTHS) {
            equal(nodes(drawn(result, width)).filter(n => "data-row" in n.attrs).map(n => n.attrs["data-row"]),
                  expected, `${name} at ${width}`);
        }
        rows += expected.length;
    }
    ok(rows > 500);
});

// Markup

const HOSTILE = "<img src=x onerror=alert(1)>\"><script>alert(2)</script>&lt;";

test("text from the core is only ever a string in the tree, whatever it says", () => {
    const cell = {text: HOSTILE, style: HOSTILE, meter: 0.5};
    const hostile = {
        source: {method: "ui.home", params: {}}, title: HOSTILE, subtitle: HOSTILE, status: HOSTILE,
        actions: ["primary", "previous", "next", "destructive", HOSTILE, HOSTILE, HOSTILE].map(
            role => ({id: HOSTILE, label: HOSTILE, role, key: "x", scope: "screen", call: {method: "m"}})),
        blocks: [{type: "list", select: "row", empty_text: HOSTILE, more: {method: "m", params: {}},
                  fields: [{name: HOSTILE, title: HOSTILE, role: "title", align: HOSTILE},
                           {name: "v", title: HOSTILE, role: "value", align: "right"}],
                  rows: ["data", "group", "total", HOSTILE].map(kind => ({id: HOSTILE, kind, cells: [cell, cell],
                                                                          ref: {}}))},
                 {type: "list", fields: [{name: "t", role: "title"}], rows: [], empty_text: HOSTILE},
                 {type: "detail", groups: [{title: HOSTILE, items: [{label: HOSTILE, value: cell}]}]},
                 {type: "stats", items: [{label: HOSTILE, value: cell, note: HOSTILE}]},
                 {type: "text", lines: [cell, HOSTILE]}, {type: HOSTILE}],
    };
    hostile.actions.push({...hostile.actions[0], scope: "row", key: "enter"},
                         {...hostile.actions[0], scope: "row", key: "x"},
                         {...hostile.actions[0], scope: "selection", key: "c"});
    hostile.blocks[0].select = "multi";
    const sent = {title: HOSTILE, text: [cell, HOSTILE], submit_label: HOSTILE, submit: {method: HOSTILE},
                  fields: ["text", "money", "month", "date", "toggle", "file", "files", "choice", "choice", HOSTILE]
                      .map((type, n) => ({name: HOSTILE + n, label: HOSTILE, type, value: HOSTILE, error: HOSTILE,
                                          options: options(n === 8 ? 12 : 2).map(
                                              () => ({value: HOSTILE, label: HOSTILE, hint: HOSTILE}))}))};
    const form = new FormState(sent);
    form.list(8);
    form.attach(5, [{name: HOSTILE, data_b64: ""}]);
    const message = {level: HOSTILE, text: HOSTILE};
    for (const width of WIDTHS) {
        const trees = [{form}, {sheet: menuOf(HOSTILE)}, {marked: new Set([HOSTILE]), cursor: HOSTILE},
                       {sheet: HELP, version: HOSTILE}, {sheet: REST}].map(
            state => view({screen: hostile, message, depth: 2, ...state}, width));
        // Five actions are more than a phone's toolbar shows, and no more than a wider one does.
        equal(trees.map(tree => printed(tree).includes("section.sheet")), [true, true, false, true, width < 640]);
        const all = trees.flatMap(nodes);
        equal(all.filter(node => !TAGS.has(node.tag)).map(node => node.tag), []);
        equal(all.flatMap(node => Object.keys(node.attrs)).filter(name => !ATTRIBUTES.has(name)), []);
        // Of the attributes, only what names a row, labels a control or fills a field carries the core's text.
        equal([...new Set(all.flatMap(node => Object.entries(node.attrs))
            .filter(([, value]) => value.includes("<")).map(([name]) => name))].sort(),
              ["aria-label", "data-do", "data-row", "title", "value"]);
        ok(all.filter(node => node.children.includes(HOSTILE)).length > 80);
        ok(said(trees[3]).has(`budget core ${HOSTILE} · protocol 1`));
    }
});

test("a node has a tag, attributes that are strings, and children that are nodes or strings", () => {
    equal(h("p", {class: "", title: null, hidden: false, colspan: 2, tabindex: 0}, "a", null, [1, [false, "b"]],
            h("span")),
          {tag: "p", attrs: {colspan: "2", tabindex: "0"},
           children: ["a", "1", "b", {tag: "span", attrs: {}, children: []}]});
    equal(h("p", {}, {html: "<b>"}).children, ["[object Object]"]);
});

// The blocks

test("a list is a table from 640 pixels and two-line records under it", () => {
    const tree = width => printed(view({screen: on([{...LIST, select: "row"}])}, width));
    equal(tree(800).split("\n").slice(7, 30), [
        "  section.list",
        "   table",
        "    thead",
        "     tr",
        "      th scope=\"col\" \"Merchant\"",
        "      th.right scope=\"col\" \"Amount\"",
        "      th scope=\"col\" \"Category\"",
        "      th scope=\"col\" \"Date\"",
        "      th scope=\"col\" \"Note\"",
        "    tbody",
        "     tr.group",
        "      th colspan=\"5\" scope=\"colgroup\" \"March\"",
        "     tr.data",
        "      td \"Corner Bakery\"",
        "      td.right.s-bad \"-$12.50\"",
        "      td \"Food\"",
        "      td \"Mar 9\"",
        "      td \"a note\"",
        "     tr.data",
        "      td \"Paycheck\"",
        "      td.right \"$2,500.00\"",
        "      td \"Money in\"",
        "      td \"Mar 9\"",
    ]);
    equal(tree(390).split("\n").slice(7, 21), [
        "  section.list",
        "   div.records",
        "    h3.group \"March\"",
        "    div.record.data",
        "     div.first",
        "      span.title \"Corner Bakery\"",
        "      span.value.s-bad \"-$12.50\"",
        "     div.second",
        "      span.subtitle \"Food\"",
        "      span.status \"Mar 9\"",
        "    div.record.data",
        "     div.first",
        "      span.title \"Paycheck\"",
        "      span.value \"$2,500.00\"",
    ]);
    // A total has its second line only when that says something.
    equal(lines(view({screen: on([LIST])}, 390), "div.second").length, 2);
    const total = {kind: "total", cells: ["Total", "$1.00", "", "of 3", ""]};
    equal(lines(view({screen: on([{...LIST, rows: [total]}])}, 390), "div.second").length, 1);
});

test("a list without rows says its empty text, and one that has more to come says how many are here", () => {
    equal(lines(view({screen: on([{...LIST, rows: []}, listing()])}, 800), "p.empty"),
          ["   p.empty \"Nothing yet.\"", "   p.empty \"Nothing here.\""]);
    const paged = {...listing([row("a"), row("b"), row("t", {kind: "total"})]), more: {method: "m", params: {}}};
    const tree = view({screen: on([listing([row("x")]), paged], {status: "3 rows"})}, 800);
    equal(lines(tree, "button").slice(1), ["    button type=\"button\" data-do=\"more:1\" \"Load more rows\""]);
    equal(printed(tree).split("\n").slice(-4, -1),
          ["  p.status", "   span.loaded \"2 loaded so far\"", "   span \"3 rows\""]);
});

test("the words an overspent meter is marked with are the meter's own: the style sheet has no rule that "
     + "names one of them for anything else, as it had for the layer a sheet lies on", () => {
    const over = {type: "list", select: "row", fields: LIST.fields.slice(0, 1),
                  rows: [{id: "r1", cells: [{text: "154%", meter: 1.54}], ref: {t: 1}}]};
    const tree = view({screen: on([over], {actions: ACTIONS}), sheet: menuOf("r1")}, 800);
    const names = node => (node.attrs.class ?? "").split(" ").filter(Boolean);
    const meter = names(nodes(tree).find(node => node.tag === "progress"));
    const sheet = nodes(tree).filter(node => ["layer", "sheet"].some(name => names(node).includes(name)));
    equal([meter, sheet.map(names)], [["meter", "overspent"], [["layer"], ["sheet", "menu"]]]);
    // Every selector of the style sheet that names one of the meter's words, and then every one that could
    // match a node with the classes of the layer or of the sheet.
    const selectors = read("web/app.css").replace(/\/\*[^]*?\*\//g, "").match(/[^{}]+(?=\{)/g)
        .flatMap(prelude => prelude.split(",")).map(selector => selector.trim());
    const naming = words => selectors.filter(
        selector => words.some(word => new RegExp(`\\.${word}\\b`).test(selector)));
    ok(naming(meter).length >= 4 && naming(["layer", "sheet"]).length >= 4, `${naming(meter)}`);
    equal(naming(meter).filter(selector => !selector.startsWith("progress.meter")), []);
    equal(naming(["layer", "sheet"]).filter(selector => naming(meter).includes(selector)), []);
});

test("the other blocks, a meter, and a block of a type the page does not know", () => {
    const blocks = [
        {type: "stats", items: [{label: "Spent", value: {text: "120%", style: "bad", meter: 1.2}, note: "of $100"},
                                {label: "Left", hint: "What the budgets still allow.", value: "$5.00"}]},
        {type: "detail", groups: [{title: "Budget", items: [{label: "Left", value: {text: "73%", meter: 0.7304}}]},
                                  {items: [{label: "Note", value: {text: "gone", style: "struck"}}]}]},
        {type: "text", lines: ["Plain", {text: "Quiet", style: "muted"}, "", {text: "Odd", style: "blink"}]},
        {type: "chart", points: [1, 2]}, "no block",
    ];
    equal(printed(view({screen: on(blocks)}, 800)).split("\n").slice(6, -2), [
        " main",
        "  section.stats",
        "   dl.tiles",
        "    div.tile",
        "     dt \"Spent\"",
        "     dd.s-bad",
        "      \"120%\"",
        "      progress.meter.overspent max=\"1\" value=\"1\" aria-hidden=\"true\"",
        "     dd.note \"of $100\"",
        // What a tile counts is its title, where the core says it.
        "    div.tile title=\"What the budgets still allow.\"",
        "     dt \"Left\"",
        "     dd \"$5.00\"",
        "  section.detail",
        "   h2 \"Budget\"",
        "   dl",
        "    div.item",
        "     dt \"Left\"",
        "     dd",
        "      \"73%\"",
        "      progress.meter max=\"1\" value=\"0.73\" aria-hidden=\"true\"",
        "   dl",
        "    div.item",
        "     dt \"Note\"",
        "     dd.s-struck \"gone\"",
        "  section.text",
        "   p \"Plain\"",
        "   p.s-muted \"Quiet\"",
        "   p.blank",
        "   p \"Odd\"",
        "  section.unknown",
        "   p \"This page cannot draw a block of the type \\\"chart\\\".\"",
    ]);
});

test("odd input is drawn as far as it goes and never an error", () => {
    const odd = [null, 7, "x", [], {}, {type: "list"}, {type: "list", fields: "x", rows: 3},
                 {type: "list", fields: [null, {}], rows: [null, {}, {cells: 5}, {kind: "sum", cells: [null, 4, {}]}]},
                 {type: "detail", groups: [null, {items: [null, {}]}]}, {type: "stats", items: 4}, {type: "text"},
                 {type: "text", lines: [null, 4, {}]}];
    for (const width of WIDTHS) {
        for (const s of [null, 4, {}, {blocks: 4, actions: 5},
                         {title: 4, blocks: odd, actions: [null, 3, {}, {scope: "row"}]}]) {
            view({screen: s, message: 4, form: new FormState(5), sheet: 7, marked: new Set([null])}, width);
            view({screen: s, message: {text: 4}, form: new FormState({fields: [null, {}, {type: "choice"}]})}, width);
            [menuOf("x"), menuOf(null), REST, HELP, {kind: 4}, {}].forEach(
                sheet => view({screen: s, sheet, cursor: 4, version: {}}, width));
        }
    }
});

// The screen

test("the title, the steps beside it, the actions with the primary first, and no row or selection action", () => {
    const actions = [action("d", "Delete"), action("n", "Next"), action("e", "Edit"), action("p", "Previous"),
                     action("i", "Import"), action("enter", "Open", "row"), action("c", "Categorize", "selection")];
    ["destructive", "next", "normal", "previous", "primary"].forEach((role, n) => { actions[n].role = role; });
    const tree = view({screen: on([], {actions, subtitle: "March 2026"})}, 800);
    equal(printed(tree).split("\n").slice(1, 13), [
        " header",
        "  button.step.previous type=\"button\" data-do=\"action:3\" title=\"Previous\" aria-label=\"Previous\""
            + " \"‹\"",
        "  div.titles",
        "   h1 \"ui.home\"",
        "   p.subtitle \"March 2026\"",
        "  button.step.next type=\"button\" data-do=\"action:1\" title=\"Next\" aria-label=\"Next\" \"›\"",
        " nav.actions aria-label=\"Actions\"",
        "  button.primary type=\"button\" data-do=\"action:4\" \"Import\"",
        "  button.destructive type=\"button\" data-do=\"action:0\" \"Delete\"",
        "  button type=\"button\" data-do=\"action:2\" \"Edit\"",
        "  button.help type=\"button\" data-do=\"help\" \"Help\"",
        " main",
    ]);
});

test("a message is a banner by its level, and above the first screen there is a way back", () => {
    const banner = (message, depth) => lines(view({screen: on([]), message, depth}, 800), "p.banner");
    equal(banner({level: "error", text: "No such month."}), [" p.banner.error role=\"alert\""]);
    equal(banner({level: "warn", text: "Late."}), [" p.banner.warn role=\"status\""]);
    equal(banner({level: "loud", text: "Saved."}), [" p.banner.info role=\"status\""]);
    // It says its text, and has the button that dismisses it.
    equal(printed(view({screen: on([]), message: {level: "info", text: "Saved."}}, 800)).split("\n").slice(4, 7), [
        " p.banner.info role=\"status\"",
        "  \"Saved.\"",
        "  button.dismiss type=\"button\" aria-label=\"Dismiss\" data-do=\"dismiss\" \"×\"",
    ]);
    equal([banner(null), banner({level: "info"})], [[], []]);
    equal([1, 2].map(depth => lines(view({screen: on([]), depth}, 800), "button.back")),
          [[], ["  button.back type=\"button\" data-do=\"back\" \"Back\""]]);
});

// What lies over the screen: a form, a row's menu, the rest of the toolbar, or the help

const sheetOf = (fields, extra = {}, state = {}) => printed(formSheet(new FormState(form(fields, extra)), state))
    .split("\n").slice(0, -1);

test("a form is a sheet: its title, its text, a control for each type of field, the submit and Cancel", () => {
    const fields = [field("q", "text", {value: "market", required: true}), field("a", "money", {value: "12.50"}),
                    field("m", "month", {value: "2026-03"}), field("d", "date", {value: "2026-03-09"}),
                    field("on", "toggle", {value: true}), field("one", "file"), field("more", "files"),
                    field("c", "choice", {value: "v1", options: [{value: "v0", label: "Month"},
                                                                 {value: "v1", label: "Year", hint: "a twelfth"}]})];
    equal(sheetOf(fields, {text: ["Find them.", {text: "All of it.", style: "muted"}, ""]}, {key: 3}), [
        "div.layer",
        " section.sheet.form role=\"dialog\" aria-modal=\"true\" aria-label=\"A form\" tabindex=\"-1\" data-key=\"3\"",
        "  h2 \"A form\"",
        "  p.says \"Find them.\"",
        "  p.says.s-muted \"All of it.\"",
        "  p.says.blank",
        "  label.field",
        "   span.label",
        "    \"The q\"",
        "    span.required \"required\"",
        "   input type=\"text\" autocomplete=\"off\" autocapitalize=\"off\" autocorrect=\"off\" value=\"market\""
            + " data-field=\"0\" aria-required=\"true\"",
        "  label.field",
        "   span.label \"The a\"",
        "   input type=\"text\" autocomplete=\"off\" autocapitalize=\"off\" autocorrect=\"off\" value=\"12.50\""
            + " inputmode=\"decimal\" data-field=\"1\"",
        "  label.field",
        "   span.label \"The m\"",
        "   input type=\"month\" placeholder=\"YYYY-MM\" value=\"2026-03\" data-field=\"2\"",
        "  label.field",
        "   span.label \"The d\"",
        "   input type=\"date\" placeholder=\"YYYY-MM-DD\" value=\"2026-03-09\" data-field=\"3\"",
        "  div.field role=\"group\" aria-label=\"The on\"",
        "   span.label \"The on\"",
        "   button.switch type=\"button\" role=\"switch\" aria-checked=\"true\" aria-label=\"The on\""
            + " data-do=\"toggle:4\" data-field=\"4\" \"Yes\"",
        "  label.field",
        "   span.label \"The one\"",
        "   input type=\"file\" data-field=\"5\"",
        "  label.field",
        "   span.label \"The more\"",
        "   input type=\"file\" multiple=\"multiple\" data-field=\"6\"",
        "  label.field",
        "   span.label \"The c\"",
        "   select data-field=\"7\"",
        "    option value=\"0\" \"Month\"",
        "    option value=\"1\" selected=\"selected\" \"Year — a twelfth\"",
        "  div.buttons",
        "   button.primary type=\"button\" data-do=\"submit\" \"Save\"",
        "   button type=\"button\" data-do=\"back\" \"Cancel\"",
    ]);
});

test("a form without fields is a confirmation, and a destructive one says so in its classes", () => {
    equal(sheetOf([], {title: "Withdraw a.csv?", text: ["Its 14 transactions go."], submit_label: "Withdraw",
                       destructive: true}), [
        "div.layer",
        " section.sheet.form.destructive role=\"dialog\" aria-modal=\"true\" aria-label=\"Withdraw a.csv?\""
            + " tabindex=\"-1\" data-key=\"0\"",
        "  h2 \"Withdraw a.csv?\"",
        "  p.says \"Its 14 transactions go.\"",
        "  div.buttons",
        "   button.primary.destructive type=\"button\" data-do=\"submit\" \"Withdraw\"",
        "   button type=\"button\" data-do=\"back\" \"Cancel\"",
    ]);
    equal(sheetOf([], {submit_label: undefined}).at(-2), "   button.primary type=\"button\" data-do=\"submit\" \"OK\"");
});

test("an error is said beside its field, whose control is marked, and the files read are named", () => {
    const state = new FormState(form([field("a", "money", {value: "x", error: "Not an amount."}),
                                      field("on", "toggle", {error: "Not now."}),
                                      field("f", "files", {error: "Choose a file."})]));
    state.attach(2, [{name: "a.csv", data_b64: ""}, {name: "b.csv", data_b64: ""}]);
    equal(printed(formSheet(state)).split("\n").slice(3, 16), [
        "  label.field.invalid",
        "   span.label \"The a\"",
        "   input type=\"text\" autocomplete=\"off\" autocapitalize=\"off\" autocorrect=\"off\" value=\"x\""
            + " inputmode=\"decimal\" data-field=\"0\" aria-invalid=\"true\"",
        "   span.error \"Not an amount.\"",
        "  div.field.invalid role=\"group\" aria-label=\"The on\"",
        "   span.label \"The on\"",
        "   button.switch type=\"button\" role=\"switch\" aria-checked=\"false\" aria-label=\"The on\""
            + " data-do=\"toggle:1\" data-field=\"1\" aria-invalid=\"true\" \"No\"",
        "   span.error \"Not now.\"",
        "  label.field.invalid",
        "   span.label \"The f\"",
        "   input type=\"file\" multiple=\"multiple\" data-field=\"2\" aria-invalid=\"true\"",
        "   span.chosen \"Chosen: a.csv, b.csv\"",
        "   span.error \"Choose a file.\"",
    ]);
});

test("a long choice says what is picked, and tapped it lists its options under a field that narrows them", () => {
    const state = new FormState(form([field("c", "choice", {value: "v11", options: options(12).map(
        (option, k) => ({...option, ...(k % 2 ? {hint: `hint ${k}`} : {})}))})]));
    const drawn = () => printed(formSheet(state)).split("\n").slice(3, -4);
    equal(drawn(), [
        "  div.field role=\"group\" aria-label=\"The c\"",
        "   span.label \"The c\"",
        "   button.picked type=\"button\" aria-expanded=\"false\" data-do=\"list:0\" data-field=\"0\"",
        "    \"Option 11\"",
        "    span.hint \"hint 11\"",
    ]);
    state.list(0);
    // While nothing is typed every option is listed and none is the one that Enter would pick.
    equal([drawn().filter(line => line.includes("button.option")).length,
           drawn().filter(line => line.includes(".first")).length], [12, 0]);
    state.input(0, "option 1");
    equal(drawn().slice(2), [
        "   button.picked type=\"button\" aria-expanded=\"true\" data-do=\"list:0\" data-field=\"0\"",
        "    \"Option 11\"",
        "    span.hint \"hint 11\"",
        "   input type=\"text\" autocomplete=\"off\" autocapitalize=\"off\" autocorrect=\"off\""
            + " placeholder=\"Type to narrow\" aria-label=\"Narrow The c\" data-field=\"0\"",
        "   div.options role=\"listbox\"",
        "    button.option.first type=\"button\" role=\"option\" aria-selected=\"false\" data-do=\"pick:0:1\"",
        "     \"Option 1\"",
        "     span.hint \"hint 1\"",
        "    button.option type=\"button\" role=\"option\" aria-selected=\"false\" data-do=\"pick:0:10\" \"Option 10\"",
        "    button.option.on type=\"button\" role=\"option\" aria-selected=\"true\" data-do=\"pick:0:11\"",
        "     \"Option 11\"",
        "     span.hint \"hint 11\"",
    ]);
    state.input(0, "zebra");
    equal(drawn().slice(-2), ["   div.options role=\"listbox\"", "   p.empty \"No option matches.\""]);
});

test("a choice of nothing says so, a field of an unknown type is a line, and its form cannot be submitted", () => {
    const lines = sheetOf([field("c", "choice", {options: []}), field("k", "colour", {value: "red"})]);
    equal(lines.slice(3), [
        "  div.field role=\"group\" aria-label=\"The c\"",
        "   span.label \"The c\"",
        "   p.empty \"There is nothing to choose from.\"",
        "  p.unknown \"This page cannot draw the field \\\"The k\\\", which is of the type \\\"colour\\\", so this "
            + "form cannot be sent from here.\"",
        "  div.buttons",
        "   button.primary type=\"button\" data-do=\"submit\" disabled=\"disabled\" \"Save\"",
        "   button type=\"button\" data-do=\"back\" \"Cancel\"",
    ]);
    // While a call is under way a form that could be sent cannot be sent again.
    equal(sheetOf([field("a", "text")], {}, {busy: true}).at(-2),
          "   button.primary type=\"button\" data-do=\"submit\" disabled=\"disabled\" \"Save\"");
});

const ACTIONS = [action("enter", "Open", "row"), action("x", "Exclude", "row"), action("c", "Categorize", "selection"),
                 action("t", "Sort")];
ACTIONS[1].role = "destructive";

test("a column the core calls elastic is cut in a table, header and data rows, and a cell that is cut says "
     + "its whole text as its title; a total's label is not cut, and two-line records are as without it", () => {
    const elastic = {...LIST, select: "row", fields: LIST.fields.map(
        field => (["m", "n"].includes(field.name) ? {...field, elastic: true} : field))};
    const tree = width => view({screen: on([elastic])}, width);
    const under = (width, ...starts) => printed(tree(width)).split("\n").map(line => line.trim())
        .filter(line => starts.some(start => line.startsWith(start)));
    equal(under(800, "table", "th.", "th ", "span.cut", "td.elastic"), [
        "table.elastic-2",
        "th.elastic scope=\"col\"", "span.cut \"Merchant\"",
        "th.right scope=\"col\" \"Amount\"", "th scope=\"col\" \"Category\"", "th scope=\"col\" \"Date\"",
        "th.elastic scope=\"col\"", "span.cut \"Note\"",
        "th colspan=\"5\" scope=\"colgroup\" \"March\"",
        "td.elastic title=\"Corner Bakery\"", "span.cut \"Corner Bakery\"",
        "td.elastic title=\"a note\"", "span.cut \"a note\"",
        "td.elastic title=\"Paycheck\"", "span.cut \"Paycheck\"",
        // A cell that says nothing has nothing to cut, and a total's label wraps in its column.
        "td.elastic",
        "td.elastic \"Total\"", "td.elastic",
    ]);
    // The table counts the elastic columns it shows: at 640 pixels the note is not one of its four.
    equal([under(640, "table", "th.elastic").length, under(640, "table")[0]], [2, "table.elastic-1"]);
    equal(printed(tree(390)), printed(view({screen: on([{...LIST, select: "row"}])}, 390)));
    // The title is an attribute, which dom.js sets as text.
    ok(ATTRIBUTES.has("title") && !printed(view({screen: on([LIST])}, 800)).includes("title="));
});

/** The headers of a tree that sort: of each what a click asks for, its title, and which way its column says the
 * list is sorted, null when it says nothing. */
const sorting = tree => nodes(tree).filter(node => node.tag === "th")
    .flatMap(th => th.children.filter(child => child.attrs?.["data-do"]?.startsWith("sort:"))
        .map(button => [button.attrs["data-do"], button.attrs.title, th.attrs["aria-sort"] ?? null]));

test("the header of a field that carries a sort is a button that takes its call, named by the places of its "
     + "block and its field, with what a click does as its title, and the header of the sorted field says which "
     + "way; a header without a call to take is as it was, and two-line records have no header", () => {
    const sort = name => ({hint: `Sorts the list by ${name}.`, call: call("screen.transactions", {sort: name})});
    const fields = {m: {elastic: true, sort: sort("merchant")}, a: {sort: sort("amount"), sorted: "ascending"},
                    c: {sort: "category", sorted: "descending"}, d: {sort: {hint: "No call."}, sorted: "ascending"},
                    n: {sort: sort("note"), sorted: "sideways"}};
    const sorted = {...LIST, select: "row", fields: LIST.fields.map(field => ({...field, ...fields[field.name]}))};
    const tree = width => view({screen: on([{type: "text", lines: ["above"]}, sorted])}, width);
    equal(printed(tree(800)).split("\n").map(line => line.trim())
        .filter(line => ["th.", "th ", "span.cut \"Me", "button type=\"button\" data-do=\"sort"]
            .some(start => line.startsWith(start))), [
        "th.elastic scope=\"col\"",
        "button type=\"button\" data-do=\"sort:1:0\" title=\"Sorts the list by merchant.\"", "span.cut \"Merchant\"",
        "th.right scope=\"col\" aria-sort=\"ascending\"",
        "button type=\"button\" data-do=\"sort:1:1\" title=\"Sorts the list by amount.\" \"Amount\"",
        "th scope=\"col\" \"Category\"", "th scope=\"col\" \"Date\"",
        "th scope=\"col\"",
        "button type=\"button\" data-do=\"sort:1:4\" title=\"Sorts the list by note.\" \"Note\"",
        "th colspan=\"5\" scope=\"colgroup\" \"March\"",
    ]);
    equal([sorting(tree(390)), printed(tree(390)).includes("aria-sort")], [[], false]);

    // Every golden list: the headers that sort are those of the columns shown whose field has a sort.
    const seen = {ascending: 0, descending: 0, null: 0};
    for (const [name, result] of screens()) {
        for (const width of WIDTHS) {
            const expected = result.screen.blocks.flatMap((block, n) => (
                block.rows?.length ? columns(block.fields, width) ?? [] : []).filter(i => "sort" in block.fields[i])
                .map(i => [`sort:${n}:${i}`, block.fields[i].sort.hint, block.fields[i].sorted ?? null]));
            equal(sorting(drawn(result, width)), expected, `${name} at ${width}`);
            expected.forEach(([, , way]) => { seen[way] += 1; });
        }
    }
    ok(seen.ascending > 5 && seen.descending > 50 && seen.null > 300, JSON.stringify(seen));
});

test("a row with a ref has the control of its menu, and a row of a multi list its checkbox", () => {
    const tree = width => printed(view({screen: on([LIST], {actions: ACTIONS}), marked: new Set(["r2"])}, width))
        .split("\n");
    const from = (all, start, count) => all.slice(all.indexOf(start), all.indexOf(start) + count);
    equal(from(tree(800), "     tr", 28).filter(line => !line.includes("\"col\"")), [
        "     tr",
        "      th.check",
        "      th.end",
        "    tbody",
        "     tr.group",
        "      th colspan=\"7\" scope=\"colgroup\" \"March\"",
        "     tr.data.opens data-row=\"r1\"",
        "      td.check",
        "       button.mark type=\"button\" role=\"checkbox\" aria-checked=\"false\" aria-label=\"Mark Corner Bakery\""
            + " data-do=\"mark:r1\"",
        "      td \"Corner Bakery\"",
        "      td.right.s-bad \"-$12.50\"",
        "      td \"Food\"",
        "      td \"Mar 9\"",
        "      td \"a note\"",
        "      td.end",
        "       button.menu type=\"button\" aria-label=\"Actions for Corner Bakery\" data-do=\"menu:r1\" \"…\"",
        "     tr.data.marked",
        "      td.check",
        "       button.mark type=\"button\" role=\"checkbox\" aria-checked=\"true\" aria-label=\"Mark Paycheck\""
            + " data-do=\"mark:r2\"",
        "      td \"Paycheck\"",
        "      td.right \"$2,500.00\"",
        "      td \"Money in\"",
        "      td \"Mar 9\"",
    ]);
    equal(from(tree(390), "    div.record.data.opens data-row=\"r1\"", 12), [
        "    div.record.data.opens data-row=\"r1\"",
        "     button.mark type=\"button\" role=\"checkbox\" aria-checked=\"false\" aria-label=\"Mark Corner Bakery\""
            + " data-do=\"mark:r1\"",
        "     div.first",
        "      span.title \"Corner Bakery\"",
        "      span.value.s-bad \"-$12.50\"",
        "     div.second",
        "      span.subtitle \"Food\"",
        "      span.status \"Mar 9\"",
        "     button.menu type=\"button\" aria-label=\"Actions for Corner Bakery\" data-do=\"menu:r1\" \"…\"",
        "    div.record.data.marked",
        "     button.mark type=\"button\" role=\"checkbox\" aria-checked=\"true\" aria-label=\"Mark Paycheck\""
            + " data-do=\"mark:r2\"",
        "     div.first",
    ]);
    // A screen whose rows can only be opened has no menu, and one that is not multi no checkbox.
    const plain = printed(view({screen: on([{...LIST, select: "row"}], {actions: [ACTIONS[0]]})}, 800));
    ok(plain.includes("data-row=\"r1\"") && !plain.includes("button.m"), plain);
});

test("the total rows that end a list are its foot, of two-line records the first of them only, and while "
     + "rows of it are marked a bar above them says how many, with the selection actions and the way to clear "
     + "them", () => {
    const total = text => ({kind: "total", cells: [text, "", "", "", ""]});
    const second = {...LIST, rows: [{...LIST.rows[1], id: "s1"}, total("Subtotal"), {...LIST.rows[2], id: "s2"},
                                    total("Unspent"), total("Left")]};
    const s = on([LIST, second, {...LIST, rows: [{...LIST.rows[1], id: "t1"}]}], {actions: ACTIONS});
    const tree = (width, marked = []) => printed(view({screen: s, marked: new Set(marked)}, width)).split("\n");
    const under = (all, start) => all.filter(line => line.startsWith(start)).map(line => line.trim());
    // A total that does not end its list is a row among the others, and a list without one has no foot.
    equal(under(tree(800), "     tr.total"), Array(4).fill("tr.total"));
    equal(tree(800).filter(line => /^ +(tbody|tfoot|tr\.total)$/.test(line)).map(line => line.trim()),
          ["tbody", "tfoot", "tr.total", "tbody", "tr.total", "tfoot", "tr.total", "tr.total", "tbody"]);
    // On a phone only the first of the totals that end a list stays: the others end the list as rows of it.
    equal(tree(390).filter(line => /^ +div\.(records|foot|record\.total)$/.test(line))
        .map(line => `${line.search(/\S/) - 3}${line.trim().slice(3)}`),
          ["0.records", "1.foot", "2.record.total", "0.records", "1.record.total", "1.foot", "2.record.total",
           "1.record.total", "0.records"]);
    const five = {...LIST, rows: [LIST.rows[1], ...["A", "B", "C", "D", "E"].map(total)]};
    const narrow5 = printed(view({screen: on([five])}, 390)).split("\n");
    equal([narrow5.filter(line => line === "     div.record.total").length,
           narrow5.filter(line => line === "    div.record.total").length,
           printed(view({screen: on([five])}, 800)).split("\n").filter(line => line === "     tr.total").length],
          [1, 4, 5]);
    const bars = marked => tree(800, marked).filter(line => line.includes("div.marks")).length;
    equal([bars([]), bars(["gone"]), bars(["r1", "r2", "gone"]), bars(["r1", "s2"])], [0, 0, 1, 2]);
    const wide = tree(800, ["r1", "s2"]);
    equal(wide.slice(wide.indexOf("    tfoot"), wide.indexOf("    tfoot") + 9), [
        "    tfoot",
        "     tr.bar",
        "      td colspan=\"7\"",
        "       div.marks role=\"group\" aria-label=\"Marked rows\"",
        "        span \"2 marked\"",
        "        button type=\"button\" data-do=\"action:2\" \"Categorize\"",
        "        button type=\"button\" data-do=\"unmark\" \"Clear\"",
        "     tr.total",
        "      td.check",
    ]);
    const narrow = tree(390, ["r1"]);
    equal(narrow.slice(narrow.indexOf("    div.foot"), narrow.indexOf("    div.foot") + 3).concat(
        narrow.filter(line => line.startsWith("    div.foot") || line.includes("div.record.total")).slice(0, 2)), [
        "    div.foot",
        "     div.marks role=\"group\" aria-label=\"Marked rows\"",
        "      span \"1 marked\"",
        "    div.foot",
        "     div.record.total",
    ]);
});

test("the cursor's row is marked as the current one while the cursor is shown, and no other row is", () => {
    const s = on([LIST, {...LIST, select: "none", rows: LIST.rows.map(row => ({...row}))}], {actions: ACTIONS});
    const current = (cursor, width) => lines(view({screen: s, cursor}, width), width < 640 ? "div.record" : "tr")
        .filter(line => line.includes("aria-current"));
    equal([current(null, 800), current("gone", 800), current(undefined, 390)], [[], [], []]);
    equal(current("r1", 800), ["     tr.data.opens data-row=\"r1\" aria-current=\"true\""]);
    // A row without a ref can be the cursor's, though a tap does nothing on it.
    equal(current("r2", 800), ["     tr.data aria-current=\"true\""]);
    equal(current("r1", 390), ["    div.record.data.opens data-row=\"r1\" aria-current=\"true\""]);
});

test("the toolbar shows as many actions as the size allows, the primary first, then More; where all are "
     + "shown its last button is Help", () => {
    const actions = Array.from({length: 8}, (_, n) => action(String(n), `Act ${n}`));
    [actions[5].role, actions[6].role, actions[7].role] = ["primary", "previous", "destructive"];
    actions.push(action("enter", "Open", "row"));
    const bar = (count, width) => {
        const s = on([], {actions: [...actions.slice(0, count), ...actions.slice(8)]});
        return [nodes(view({screen: s}, width)).find(node => node.tag === "nav").children
            .map(node => `${node.attrs.class ?? ""}:${node.children[0]}`), restActions(s, width).map(([, n]) => n)];
    };
    equal(bar(8, 390), [["primary:Act 5", ":Act 0", ":Act 1", "rest:More"], [2, 3, 4, 7]]);
    equal(bar(8, 800), [["primary:Act 5", ":Act 0", ":Act 1", ":Act 2", ":Act 3", ":Act 4", "rest:More"], [7]]);
    equal(bar(8, 1280), [["primary:Act 5", ":Act 0", ":Act 1", ":Act 2", ":Act 3", ":Act 4", "destructive:Act 7",
                          "help:Help"], []]);
    equal([bar(3, 390), bar(4, 390), bar(0, 390)],
          [[[":Act 0", ":Act 1", ":Act 2", "help:Help"], []], [[":Act 0", ":Act 1", ":Act 2", "rest:More"], [3]],
           [["help:Help"], []]]);
});

test("More is a sheet of the actions the toolbar has no room for, in their order, and Help after them", () => {
    const actions = Array.from({length: 5}, (_, n) => action(String(n), `Act ${n}`));
    actions[4].role = "destructive";
    const s = on([], {actions});
    equal(printed(view({screen: s, sheet: REST}, 390)).split("\n").slice(-11, -1), [
        " div.layer",
        "  div.beside data-do=\"escape\" aria-hidden=\"true\"",
        "  section.sheet.menu role=\"dialog\" aria-modal=\"true\" aria-label=\"More actions\" tabindex=\"-1\"",
        "   h2 \"More\"",
        "   div.choices",
        "    button type=\"button\" data-do=\"action:3\" \"Act 3\"",
        "    button.destructive type=\"button\" data-do=\"action:4\" \"Act 4\"",
        "    button type=\"button\" data-do=\"help\" \"Help\"",
        "   div.buttons",
        "    button type=\"button\" data-do=\"back\" \"Cancel\"",
    ]);
    equal([listed(s, REST, new Set(), 390).map(a => a.label), listed(s, REST, new Set(), 800)],
          [["Act 3", "Act 4"], []]);
    // Where the toolbar shows everything there is no such sheet.
    ok(!printed(view({screen: s, sheet: REST}, 800)).includes("div.layer"));
});

test("the help lists the actions of the screen, of a row and of the marked rows with their keys, then the "
     + "page's own keys, then the core's version and the protocol", () => {
    const s = on([LIST], {actions: [...ACTIONS, action("[", "Earlier"), {...action("", "Keyless"), key: undefined}]});
    s.actions[4].role = "previous";
    const tree = view({screen: s, sheet: HELP, version: "1.2.3", message: {level: "info", text: "Saved."}}, 390);
    const all = printed(tree).split("\n");
    equal(all.slice(all.indexOf(" div.layer"), all.indexOf(" div.layer") + 14), [
        " div.layer",
        "  div.beside data-do=\"escape\" aria-hidden=\"true\"",
        "  section.sheet.help role=\"dialog\" aria-modal=\"true\" aria-label=\"Help\" tabindex=\"-1\"",
        "   p.banner.info role=\"status\"",
        "    \"Saved.\"",
        "    button.dismiss type=\"button\" aria-label=\"Dismiss\" data-do=\"dismiss\" \"×\"",
        "   h2 \"Help\"",
        "   h3 \"On this screen\"",
        "   dl.keys",
        "    div.item",
        "     dt \"Sort\"",
        "     dd.keyboard",
        "      kbd \"t\"",
        "    div.item",
    ]);
    equal(lines(tree, "h3").slice(1).map(line => line.trim()),
          ["h3 \"On this screen\"", "h3 \"For a row\"", "h3 \"For the marked rows\"", "h3 \"Moving in a list\"",
           "h3 \"Keys everywhere\""]);
    equal(helped(tree), [["Sort", ["t"]], ["Earlier", ["["]], ["Keyless", []], ["Open", ["Enter"]], ["Exclude", ["x"]],
                         ["Categorize", ["c"]], ...[...MOVING, ...EVERYWHERE].map(([keys, what]) => [what, keys])]);
    // The page's own keys are in one element, which the style sheet shows where there is a keyboard.
    equal(lines(tree, "div.keyboard"), ["   div.keyboard"]);
    equal(all.slice(-4, -1), [
        "   p.about \"budget core 1.2.3 · protocol 1\"",
        "   div.buttons",
        "    button type=\"button\" data-do=\"back\" \"Close\"",
    ]);
    equal(listed(s, HELP).map(a => a.label), ["Open", "Exclude", "Categorize", "Sort", "Earlier", "Keyless"]);
    // A screen without actions has the page's keys and the version, and a core that said none is unknown.
    const bare = view({screen: on([]), sheet: HELP}, 390);
    equal([lines(bare, "h3").length, lines(bare, "p.about")],
          [2, ["   p.about \"budget core unknown · protocol 1\""]]);
});

test("what an action does is the title of its button in the toolbar, beside the title and among the marks, "
     + "and a line under its label in a row's menu, in More and in the help; one that says nothing is drawn "
     + "without", () => {
    const says = (one, hint, role = one.role) => ({...one, hint, role});
    const s = on([LIST], {actions: [
        says(ACTIONS[0], "Shows it."), ACTIONS[1], says(ACTIONS[2], "Files them."), says(ACTIONS[3], "Orders them."),
        action("1", "One"), action("2", "Two"), says(action("3", "Three"), "Does a third thing.", "primary"),
        says(action("4", "Four"), "Does a fourth thing.", "destructive"),
        says(action("[", "Earlier"), "Goes back.", "previous"),
        {...action("]", "Later"), role: "next"}]});
    const buttons = state => printed(view({screen: s, ...state}, 390)).split("\n")
        .filter(line => /^ +(button.*action:|span\.does|dd\.does)/.test(line)).map(line => line.trim());
    const bar = [
        "button.step.previous type=\"button\" data-do=\"action:8\" title=\"Goes back.\" aria-label=\"Earlier\" \"‹\"",
        "button.step.next type=\"button\" data-do=\"action:9\" title=\"Later\" aria-label=\"Later\" \"›\"",
        "button.primary type=\"button\" data-do=\"action:6\" title=\"Does a third thing.\" \"Three\"",
        "button type=\"button\" data-do=\"action:3\" title=\"Orders them.\" \"Sort\"",
        "button type=\"button\" data-do=\"action:4\" \"One\"",
    ];
    equal(buttons({}), bar);
    equal(buttons({marked: new Set(["r1"])}),
          [...bar, "button type=\"button\" data-do=\"action:2\" title=\"Files them.\" \"Categorize\""]);
    equal(buttons({sheet: REST}).slice(bar.length), [
        "button type=\"button\" data-do=\"action:5\" \"Two\"",
        "button.destructive type=\"button\" data-do=\"action:7\"",
        "span.does \"Does a fourth thing.\"",
    ]);
    equal(buttons({sheet: menuOf("r1")}).slice(bar.length), [
        "button type=\"button\" data-do=\"action:0\"",
        "span.does \"Shows it.\"",
        "button.destructive type=\"button\" data-do=\"action:1\" \"Exclude\"",
        "button type=\"button\" data-do=\"action:2\"",
        "span.does \"Files them.\"",
    ]);
    // In a sheet the label is the button's own text and what it does the element after it.
    const menu = printed(view({screen: s, sheet: menuOf("r1")}, 390)).split("\n");
    equal(menu.slice(menu.indexOf("   div.choices") + 1, menu.indexOf("   div.choices") + 4), [
        "    button type=\"button\" data-do=\"action:0\"",
        "     \"Open\"",
        "     span.does \"Shows it.\"",
    ]);
    const help = printed(view({screen: s, sheet: HELP}, 390)).split("\n");
    equal(help.slice(help.indexOf("   dl.keys"), help.indexOf("   dl.keys") + 9), [
        "   dl.keys",
        "    div.item",
        "     dt \"Sort\"",
        "     dd.keyboard",
        "      kbd \"t\"",
        "     dd.does \"Orders them.\"",
        "    div.item",
        "     dt \"One\"",
        "     dd.keyboard",
    ]);
    equal(helped(view({screen: s, sheet: HELP}, 390)).slice(0, 2), [["Sort", ["t"], "Orders them."], ["One", ["1"]]]);
});

test("a row's menu is a sheet of the row actions, the enter action first, and the selection actions while "
     + "nothing is marked; under a sheet the screen is inert", () => {
    const s = on([LIST], {actions: [ACTIONS[1], ACTIONS[2], ACTIONS[0], ACTIONS[3]]});
    equal(menuActions(s).map(([a, n]) => [a.label, n]), [["Open", 2], ["Exclude", 0], ["Categorize", 1]]);
    equal(menuActions(s, new Set(["r2"])).map(([a]) => a.label), ["Open", "Exclude"]);
    const tree = view({screen: s, sheet: menuOf("r1"), message: {level: "error", text: "down"}}, 390);
    equal(printed(tree).split("\n").slice(-14, -2), [
        " div.layer",
        "  div.beside data-do=\"escape\" aria-hidden=\"true\"",
        "  section.sheet.menu role=\"dialog\" aria-modal=\"true\" aria-label=\"Actions for Corner Bakery\""
            + " tabindex=\"-1\"",
        "   p.banner.error role=\"alert\"",
        "    \"down\"",
        "    button.dismiss type=\"button\" aria-label=\"Dismiss\" data-do=\"dismiss\" \"×\"",
        "   h2 \"Corner Bakery\"",
        "   div.choices",
        "    button type=\"button\" data-do=\"action:2\" \"Open\"",
        "    button.destructive type=\"button\" data-do=\"action:0\" \"Exclude\"",
        "    button type=\"button\" data-do=\"action:1\" \"Categorize\"",
        "   div.buttons",
    ]);
    equal([lines(tree, "header"), lines(tree, "nav"), lines(tree, "main"), lines(tree, "p.banner").length],
          [[" header inert=\"inert\""], [" nav.actions aria-label=\"Actions\" inert=\"inert\""],
           [" main inert=\"inert\""], 1]);
    // A row that is not there, or has no ref, has no menu; and a form lies over the screen alone.
    equal(["gone", "r2"].map(row => printed(view({screen: s, sheet: menuOf(row)}, 390)).includes("div.layer")),
          [false, false]);
    equal(listed(s, menuOf("r1"), new Set()).map(a => a.label), ["Open", "Exclude", "Categorize"]);
    const both = printed(view({screen: s, sheet: menuOf("r1"), form: new FormState(form())}, 390));
    ok(both.includes("section.sheet.form") && !both.includes("section.sheet.menu"));
    // Beside a form there is nothing to tap: what was typed is not thrown away by a slip.
    ok(!both.includes("div.beside") && !both.includes("escape"), both);
});

test("without a screen there is what went wrong and a way to try again", () => {
    equal(printed(view({screen: null, message: {level: "error", text: "could not reach the core"}}, 390)),
          "div.app\n p.banner.error role=\"alert\"\n  \"could not reach the core\"\n"
          + "  button.dismiss type=\"button\" aria-label=\"Dismiss\" data-do=\"dismiss\" \"×\"\n p.more\n"
          + "  button type=\"button\" data-do=\"home\" \"Try again\"\n");
});
