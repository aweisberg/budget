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

// A screen and the state beside it → a tree of plain nodes {tag, attrs, children}, whose children are nodes or
// strings (10 §4). Pure. Every text from the core ends up as a string child or as an attribute's value, which
// dom.js sets as text: nothing here can say markup. What the user can do is named in `data-do`, `data-row` and
// `data-field`, which input.js reads; a node carries no function.
//
// A control of a form is drawn with the value the state holds. Once it is an element the user changes it and
// input.js tells the state; a form that the core answers is drawn under a new key, so dom.js makes its
// controls anew (10 §5).

import {PROTOCOL, cursorRows, enterAction, isList, loaded, unfinished} from "./controller.js";
import {optionsOf} from "./forms.js";
import {EVERYWHERE, MOVING, written} from "./keys.js";
import {columns, heading, roles, toolbar} from "./layout.js";

const STYLES = new Set(["normal", "muted", "strong", "accent", "good", "warn", "bad", "payment", "transfer",
                        "money_in", "excluded", "struck"]);
const LEVELS = new Set(["info", "warn", "error"]);
const KINDS = new Set(["data", "group", "total"]);
const SORTED = new Set(["ascending", "descending"]);

const isObject = value => value !== null && typeof value === "object" && !Array.isArray(value);
const list = value => (Array.isArray(value) ? value : []);
const objects = value => list(value).filter(isObject);
const text = value => (value === null || value === undefined ? "" : String(value));
const known = (set, word, otherwise) => (set.has(word) ? word : otherwise);

/** A node. Children that are nothing are left out, lists of children are taken apart, and whatever else is no
 * node becomes a string. */
export function h(tag, attrs = {}, ...children) {
    const kept = Object.fromEntries(Object.entries(attrs)
        .filter(([, value]) => value !== null && value !== undefined && value !== false && value !== "")
        .map(([name, value]) => [name, String(value)]));
    return {tag, attrs: kept,
            children: children.flat(Infinity)
                .filter(child => child !== null && child !== undefined && child !== false && child !== "")
                .map(child => (isObject(child) && typeof child.tag === "string" ? child : String(child)))};
}

const classes = (...names) => names.filter(Boolean).join(" ");
// How many elastic columns of a table the style sheet has a share of the width for.
const SHARES = 6;

export function cellText(cell) {
    return isObject(cell) ? text(cell.text) : text(cell);
}

function styleOf(cell) {
    return isObject(cell) ? known(STYLES, cell.style, "normal") : "normal";
}

const styleClass = cell => (styleOf(cell) === "normal" ? "" : `s-${styleOf(cell)}`);

/** A cell's meter as a bar: full, and marked as overspent, above 1.0 (05 §5.1). The cell's text says the
 * same. The mark is the meter's own word: no rule for anything else may match it. */
function meter(cell) {
    if (!isObject(cell) || typeof cell.meter !== "number" || !Number.isFinite(cell.meter)) {
        return null;
    }
    const value = Math.round(Math.min(1, Math.max(0, cell.meter)) * 1000) / 1000;
    return h("progress", {class: classes("meter", cell.meter > 1 && "overspent"), max: 1, value,
                          "aria-hidden": "true"});
}

/** An element that holds one cell: its text in its style, and its meter. */
function cell(tag, value, attrs = {}) {
    return h(tag, {...attrs, class: classes(attrs.class, styleClass(value))}, cellText(value), meter(value));
}

/** What a cell of an elastic column says, which the style sheet cuts to the width the column has (05 §5.2). */
const cut = said => said && h("span", {class: "cut"}, said);

/** A cell of a table's column. One of an elastic column is cut where it is a data row's, and then says its
 * whole text as its title, which Safari shows while the pointer rests on it; a group's or a total's wraps. */
function columnCell(field, value, kind) {
    const align = field.align === "right" && "right";
    if (field.elastic !== true) {
        return cell("td", value, {class: align});
    }
    const said = cellText(value);
    return kind !== "data" ? cell("td", value, {class: classes(align, "elastic")})
        : h("td", {class: classes(align, "elastic", styleClass(value)), title: said}, cut(said), meter(value));
}

/** The header of a table's column. Where the field carries what sorts the list by it (05 §5.2) the header is a
 * button that takes that call, which it names by the places of its block and of its field; its title is what a
 * click does, as the core says it. The header of the field the list is sorted by says which way. */
function columnHeader(field, n, i) {
    const said = field.elastic === true ? cut(text(field.title)) : text(field.title);
    const sorts = isObject(field.sort) && isObject(field.sort.call);
    return h("th", {scope: "col", "aria-sort": sorts && known(SORTED, field.sorted, null),
                    class: classes(field.align === "right" && "right", field.elastic === true && "elastic")},
             sorts ? h("button", {type: "button", "data-do": `sort:${n}:${i}`, title: text(field.sort.hint)}, said)
                 : said);
}

// Blocks

/** What the rows of a screen can do (10 §5). `opens`: the rows a tap acts on, by the action keyed `enter` or,
 * without one, by opening the menu. `menus`: the rows that have a menu, and so a control at their end. `marks`:
 * the rows of a `multi` list, which have a checkbox. `marked`: the ids of those that are checked, and `bar`
 * what is said of them. `current`: the row the cursor is shown on, when it is shown. */
function rowsOf(screen, marked, cursor) {
    const rows = cursorRows(screen);
    const refs = rows.filter(row => "ref" in row);
    const menus = new Set(hasMenu(screen) ? refs : []);
    return {opens: new Set(enterAction(screen) === null ? menus : refs), menus,
            marks: new Set(cursorRows(screen, "multi")), marked, bar: marks(screen, marked),
            current: cursor === null ? null : rows.find(row => row.id === cursor) ?? null};
}

function listBlock(block, n, can, width) {
    const fields = objects(block.fields);
    const rows = objects(block.rows);
    if (!rows.length || !fields.length) {
        return h("section", {class: "list"}, h("p", {class: "empty"}, text(block.empty_text) || "Nothing here."));
    }
    const shown = columns(fields, width);
    const title = roles(fields).title;
    const checks = rows.some(row => can.marks.has(row));
    const ends = rows.some(row => can.menus.has(row));
    // The total rows that end the list, and before them what is said of its marked rows, stay at the lower
    // edge of the window while the list is scrolled (07 §3): they are its foot. Of two-line records only the
    // first of those totals stays, so that a phone keeps its screen for the rows; the others end the list.
    const last = rows.length - rows.findLastIndex(row => row.kind !== "total") - 1;
    const bar = rows.some(row => can.marks.has(row) && can.marked.has(row.id)) ? can.bar : null;
    const drawn = rows.map(row => {
        const kind = known(KINDS, row.kind ?? "data", "data");
        const cells = fields.map((_, i) => list(row.cells)[i] ?? "");
        const name = cellText(cells[title]);
        const marked = can.marks.has(row) && can.marked.has(row.id);
        const attrs = {class: classes(kind, can.opens.has(row) && "opens", marked && "marked"),
                       "data-row": can.opens.has(row) && row.id, "aria-current": row === can.current && "true"};
        if (heading(row, fields, cellText)) {
            const said = cells.map(cellText).filter(Boolean).join("  ");
            return shown === null ? h("h3", {class: "group"}, said) : h("tr", {class: "group"},
                h("th", {colspan: shown.length + checks + ends, scope: "colgroup"}, said));
        }
        const mark = can.marks.has(row) && h("button", {
            type: "button", class: "mark", role: "checkbox", "aria-checked": String(marked),
            "aria-label": `Mark ${name}`, "data-do": `mark:${row.id}`});
        const end = can.menus.has(row) && h("button", {
            type: "button", class: "menu", "aria-label": `Actions for ${name}`, "data-do": `menu:${row.id}`}, "…");
        return shown === null ? record(fields, cells, kind, attrs, mark, end) : h("tr", attrs,
            checks && h("td", {class: "check"}, mark),
            shown.map(i => columnCell(fields[i], cells[i], kind)),
            ends && h("td", {class: "end"}, end));
    });
    const elastic = (shown ?? []).filter(i => fields[i].elastic === true).length;
    const [body, foot] = [drawn.slice(0, rows.length - last), drawn.slice(rows.length - last)];
    const footed = bar !== null || foot.length > 0;
    const whole = shown === null
        ? h("div", {class: "records"}, body, footed && h("div", {class: "foot"}, bar, foot.slice(0, 1)), foot.slice(1))
        // The table says how many elastic columns share the width the others leave.
        : h("table", {class: elastic > 0 && `elastic-${Math.min(elastic, SHARES)}`},
            h("thead", {}, h("tr", {}, checks && h("th", {class: "check"}),
                             shown.map(i => columnHeader(fields[i], n, i)),
                             ends && h("th", {class: "end"}))),
            h("tbody", {}, body),
            footed && h("tfoot", {}, bar && h("tr", {class: "bar"},
                                              h("td", {colspan: shown.length + checks + ends}, bar)), foot));
    const more = isObject(block.more) && h("p", {class: "more"},
        h("button", {type: "button", "data-do": `more:${n}`}, "Load more rows"));
    // A table's section is its box, which dom.js lets scroll sideways where the table is wider than it.
    return h("section", {class: "list"}, whole, more);
}

/** A row of a narrow list as a two-line record: title and value, then subtitle and status (05 §5.2). A row that
 * is no data row has its second line only when that says something. Its checkbox comes before the lines and the
 * control of its menu after them. */
function record(fields, cells, kind, attrs, mark, end) {
    const places = roles(fields);
    const line = (name, left, right) => h("div", {class: name}, [left, right].filter(role => role in places).map(
        role => cell("span", cells[places[role]], {class: role})));
    const second = ["subtitle", "status"].filter(role => role in places);
    const said = second.some(role => cellText(cells[places[role]]));
    return h("div", {...attrs, class: classes("record", attrs.class)}, mark, line("first", "title", "value"),
             second.length && (kind === "data" || said) ? line("second", "subtitle", "status") : null, end);
}

function detailBlock(block) {
    return h("section", {class: "detail"}, objects(block.groups).map(group => [
        group.title ? h("h2", {}, text(group.title)) : null,
        h("dl", {}, objects(group.items).map(
            item => h("div", {class: "item"}, h("dt", {}, text(item.label)), cell("dd", item.value)))),
    ]));
}

/** The tiles of a stats block. What a tile's figure counts, as the core says it (05 §5.2), is its title. */
function statsBlock(block) {
    return h("section", {class: "stats"}, h("dl", {class: "tiles"}, objects(block.items).map(
        item => h("div", {class: "tile", title: text(item.hint)}, h("dt", {}, text(item.label)),
                  cell("dd", item.value),
                  item.note ? h("dd", {class: "note"}, text(item.note)) : null))));
}

function textBlock(block) {
    return h("section", {class: "text"}, list(block.lines).map(
        line => cell("p", line, {class: !cellText(line) && "blank"})));
}

function blockOf(block, n, can, width) {
    if (!isObject(block)) {
        return null;
    }
    switch (block.type) {
    case "list":
        return listBlock(block, n, can, width);
    case "detail":
        return detailBlock(block);
    case "stats":
        return statsBlock(block);
    case "text":
        return textBlock(block);
    default:
        // 05 §5.3: a block of a type this page does not know is said where it would be.
        return h("section", {class: "unknown"},
                 h("p", {}, `This page cannot draw a block of the type "${text(block.type)}".`));
    }
}

// The screen

/** The actions of a screen with their places in it, which is how a tap names one. */
function actionsOf(screen, ...scopes) {
    return list(screen?.actions).map((action, n) => [action, n])
        .filter(([action]) => isObject(action) && scopes.includes(action.scope ?? "screen"));
}

/** What the toolbar offers (10 §5): the screen's actions but the steps beside the title, the primary first. */
function offered(screen) {
    const actions = actionsOf(screen, "screen");
    return [...actions.filter(([action]) => action.role === "primary"),
            ...actions.filter(([action]) => !["primary", "previous", "next"].includes(action.role))];
}

/** The actions that are behind `More` at this width. */
export function restActions(screen, width) {
    return toolbar(offered(screen), width)[1];
}

/** What a row's menu offers (10 §5): the screen's row actions, the one keyed `enter` first, and while no row is
 * marked its selection actions, for that row alone. */
export function menuActions(screen, marked = new Set()) {
    const row = actionsOf(screen, "row");
    return [...row.filter(([action]) => action.key === "enter"), ...row.filter(([action]) => action.key !== "enter"),
            ...(marked.size ? [] : actionsOf(screen, "selection"))];
}

/** Whether a row has anything to choose from: an action beyond the one a tap on it makes. */
export function hasMenu(screen) {
    return menuActions(screen).some(([action]) => !(action.scope === "row" && action.key === "enter"));
}

/** An action's button. What the action does, as the core says it (05 §5.4), is its title, which a pointer at
 * rest on the button shows. */
function button(action, n, attrs = {}, ...children) {
    return h("button", {type: "button", "data-do": `action:${n}`, title: text(action.hint), ...attrs},
             children.length ? children : text(action.label));
}

/** What an action does, under its label: where there is room for the line, which is how a phone reads it. */
const does = (tag, action) => h(tag, {class: "does"}, text(action.hint));

/** An action in a sheet's list. A title would say again what is written. */
const sheetButton = ([action, n]) => button(action, n, {class: role(action), title: null}, text(action.label),
                                            text(action.hint) && does("span", action));

const role = action => known(new Set(["primary", "destructive"]), action.role, "");

/** The screen's status, and before it how many rows are here of a list that has more to come (07 §3). */
function status(screen) {
    const first = unfinished(screen)[0];
    const count = first ? `${loaded(first).toLocaleString("en-US")} loaded so far` : null;
    return count || screen.status ? h("p", {class: "status"}, count && h("span", {class: "loaded"}, count),
                                      screen.status && h("span", {}, text(screen.status))) : null;
}

/** The message, which stays until the next call or until it is dismissed. */
function banner(message) {
    if (!isObject(message) || !message.text) {
        return null;
    }
    const level = known(LEVELS, message.level, "info");
    return h("p", {class: classes("banner", level), role: level === "error" ? "alert" : "status"},
             text(message.text),
             h("button", {type: "button", class: "dismiss", "aria-label": "Dismiss", "data-do": "dismiss"}, "×"));
}

/** While rows are marked: how many, the screen's selection actions, and the way to clear the marks. It is
 * drawn in the foot of each list that has a marked row, above the list's total. */
function marks(screen, marked) {
    const count = cursorRows(screen, "multi").filter(row => marked.has(row.id)).length;
    return count ? h("div", {class: "marks", role: "group", "aria-label": "Marked rows"},
                     h("span", {}, `${count} marked`),
                     actionsOf(screen, "selection").map(([action, n]) => button(action, n, {class: role(action)})),
                     h("button", {type: "button", "data-do": "unmark"}, "Clear")) : null;
}

// What lies over the screen: a form, a row's menu, the actions the toolbar has no room for, or the help

/** A sheet on the layer that dims the screen. `shuts`: a tap beside the sheet puts it away as Esc does, which
 * is so for the sheets of the page's own and not for a form: what was typed is not thrown away by a slip. */
function sheet({label, names, key, message, shuts = false}, ...children) {
    return h("div", {class: "layer"},
             shuts && h("div", {class: "beside", "data-do": "escape", "aria-hidden": "true"}),
             h("section", {class: classes("sheet", names), role: "dialog", "aria-modal": "true", "aria-label": label,
                           tabindex: -1, "data-key": key}, banner(message), children));
}

function hinted(option) {
    return [text(option.label), option.hint ? h("span", {class: "hint"}, text(option.hint)) : null];
}

/** The control of a field, in a label where the label can hold it. */
function fieldOf(state, n) {
    const field = state.fields[n];
    const entry = state.entries[n];
    const error = state.error(n);
    const label = text(field.label);
    const said = [h("span", {class: "label"}, label, field.required === true && h("span", {class: "required"},
                                                                                 "required")),
                  error && h("span", {class: "error"}, text(error))];
    const held = {"data-field": n, "aria-invalid": error && "true", "aria-required": field.required === true && "true"};
    // What is typed is matched as it is: Safari neither corrects it nor offers what it knows of the user.
    const typed = {type: "text", autocomplete: "off", autocapitalize: "off", autocorrect: "off", value: entry.text};
    const labelled = control => h("label", {class: classes("field", error && "invalid")}, said[0], control, said[1]);
    const grouped = (...controls) => h("div", {class: classes("field", error && "invalid"), role: "group",
                                               "aria-label": label}, said[0], controls, said[1]);
    switch (field.type) {
    case "text":
        return labelled(h("input", {...typed, ...held}));
    case "money":
        return labelled(h("input", {...typed, inputmode: "decimal", ...held}));
    case "month":
        return labelled(h("input", {type: "month", placeholder: "YYYY-MM", value: entry.text, ...held}));
    case "date":
        return labelled(h("input", {type: "date", placeholder: "YYYY-MM-DD", value: entry.text, ...held}));
    case "toggle":
        return grouped(h("button", {type: "button", class: "switch", role: "switch", "aria-checked": String(entry.on),
                                    "aria-label": label, "data-do": `toggle:${n}`, ...held}, entry.on ? "Yes" : "No"));
    case "file":
    case "files":
        return labelled([h("input", {type: "file", multiple: field.type === "files" && "multiple", ...held}),
                         entry.files.length ? h("span", {class: "chosen"}, "Chosen: ",
                                                entry.files.map(file => text(file.name)).join(", ")) : null]);
    case "choice":
        return choice(state, n, held, labelled, grouped);
    default:
        // 05 §5.3: a field of a type this page does not know is said where it would be.
        return h("p", {class: "unknown"}, `This page cannot draw the field "${label}", which is of the type `
                 + `"${text(field.type)}", so this form cannot be sent from here.`);
    }
}

/** A choice: the system's menu of a few options, each with its hint; of many, the one picked, which lists them
 * all under a field that narrows them when it is tapped. In the list the picked option is `on`, and the one
 * that Enter in that field would pick, once something is typed, is `first`. */
function choice(state, n, held, labelled, grouped) {
    const options = optionsOf(state.fields[n]);
    const pick = state.entries[n].pick;
    if (!options.length) {
        return grouped(h("p", {class: "empty"}, "There is nothing to choose from."));
    }
    if (!state.many(n)) {
        return labelled(h("select", held, options.map((option, k) => h(
            "option", {value: k, selected: k === pick && "selected"}, text(option.label),
            option.hint ? [" — ", text(option.hint)] : null))));
    }
    const open = state.open === n;
    const shown = state.matching(n);
    const first = open ? state.first : null;
    return grouped(
        h("button", {type: "button", class: "picked", "aria-expanded": String(open), "data-do": `list:${n}`, ...held},
          hinted(options[pick])),
        open && [h("input", {type: "text", autocomplete: "off", autocapitalize: "off", autocorrect: "off",
                             placeholder: "Type to narrow", "aria-label": `Narrow ${text(state.fields[n].label)}`,
                             "data-field": n}),
                 h("div", {class: "options", role: "listbox"}, shown.map(k => h(
                     "button", {type: "button", class: classes("option", k === pick && "on", k === first && "first"),
                                role: "option",
                                "aria-selected": String(k === pick), "data-do": `pick:${n}:${k}`},
                     hinted(options[k])))),
                 !shown.length && h("p", {class: "empty"}, "No option matches.")]);
}

/** A form as a sheet (05 §6): its title, its text, its fields, the button that submits and Cancel. Without
 * fields it is a confirmation. While a call is under way, and with a field the page cannot draw, it cannot be
 * submitted. */
export function formSheet(state, {busy = false, key = 0, message = null} = {}) {
    const form = isObject(state.form) ? state.form : {};
    const destructive = form.destructive === true;
    return sheet({label: text(form.title), names: classes("form", destructive && "destructive"), key, message},
        form.title ? h("h2", {}, text(form.title)) : null,
        list(form.text).map(line => cell("p", line, {class: classes("says", !cellText(line) && "blank")})),
        state.fields.map((_, n) => fieldOf(state, n)),
        h("div", {class: "buttons"},
          h("button", {type: "button", class: classes("primary", destructive && "destructive"), "data-do": "submit",
                       disabled: (busy || !state.sendable) && "disabled"}, text(form.submit_label) || "OK"),
          h("button", {type: "button", "data-do": "back"}, "Cancel")));
}

const closing = word => h("div", {class: "buttons"}, h("button", {type: "button", "data-do": "back"}, word));

/** The menu of the row with this id: what the row is called, and each thing that can be done with it. Nothing
 * for a row the screen has not, or has nothing to offer for. */
function menuSheet(screen, id, marked, message) {
    const block = list(screen.blocks).filter(isList).find(
        one => cursorRows({blocks: [one]}).some(row => "ref" in row && String(row.id) === String(id)));
    const actions = menuActions(screen, marked);
    if (block === undefined || !actions.length) {
        return null;
    }
    const row = block.rows.find(one => isObject(one) && String(one.id) === String(id));
    const name = cellText(list(row.cells)[roles(objects(block.fields)).title]);
    return sheet({label: `Actions for ${name}`, names: "menu", message, shuts: true},
        h("h2", {}, name),
        h("div", {class: "choices"}, actions.map(sheetButton)),
        closing("Cancel"));
}

/** The actions the toolbar has no room for at this width, in their order, and the help after them. */
function restSheet(screen, width, message) {
    const rest = restActions(screen, width);
    return rest.length ? sheet({label: "More actions", names: "menu", message, shuts: true},
        h("h2", {}, "More"),
        h("div", {class: "choices"}, rest.map(sheetButton), h("button", {type: "button", "data-do": "help"}, "Help")),
        closing("Cancel")) : null;
}

/** The help (10 §5): every action of the screen by its label, with its key and under them what it does; the
 * page's own keys; and the core's version, which is the page's too, since they ship as one, with the protocol.
 * What is `keyboard` the style sheet shows only where there is a pointer as fine as a Mac's. */
function helpSheet(screen, version, message) {
    const entry = (what, keys, said) => h(
        "div", {class: "item"}, h("dt", {}, what),
        h("dd", {class: "keyboard"}, keys.filter(Boolean).map(key => h("kbd", {}, key))), said);
    const part = (title, entries) => (entries.length ? [h("h3", {}, title), h("dl", {class: "keys"}, entries)] : null);
    const of = scope => actionsOf(screen, scope).map(([action]) => entry(
        text(action.label), [written(action.key)], text(action.hint) && does("dd", action)));
    const own = keys => keys.map(([names, what]) => entry(what, names));
    return sheet({label: "Help", names: "help", message, shuts: true},
        h("h2", {}, "Help"),
        part("On this screen", of("screen")),
        part("For a row", of("row")),
        part("For the marked rows", of("selection")),
        h("div", {class: "keyboard"}, part("Moving in a list", own(MOVING)), part("Keys everywhere", own(EVERYWHERE))),
        h("p", {class: "about"}, `budget core ${text(version) || "unknown"} · protocol ${PROTOCOL}`),
        closing("Close"));
}

/** The actions that a sheet of the page's own lists, and whose keys it takes. */
export function listed(screen, sheet, marked, width) {
    switch (sheet?.kind) {
    case "menu":
        return menuActions(screen, marked).map(([action]) => action);
    case "rest":
        return restActions(screen, width).map(([action]) => action);
    case "help":
        return objects(screen?.actions);
    default:
        return [];
    }
}

function sheetOf(screen, sheet, {marked, message, width, version}) {
    switch (sheet?.kind) {
    case "menu":
        return menuSheet(screen, sheet.row, marked, message);
    case "rest":
        return restSheet(screen, width, message);
    case "help":
        return helpSheet(screen, version, message);
    default:
        return null;
    }
}

/** The whole page for the state of the controller at this width of the window, in CSS pixels. `form` is the
 * state of the form that is open and `key` its number; `sheet` the sheet of the page's own that is open: a
 * row's menu `{kind: "menu", row}`, the rest of the toolbar `{kind: "rest"}` or the help `{kind: "help"}`;
 * `cursor` the id of the cursor's row while it is shown; `marked` the ids of the marked rows; `depth` how many
 * screens the stack holds, `busy` whether a call is under way, and `version` the core's.
 * Without a screen there is only what went wrong and a way to try again. */
export function view({screen, message = null, form = null, key = 0, sheet = null, cursor = null, marked = new Set(),
                      depth = 1, busy = false, version = null}, width) {
    const app = {class: classes("app", busy && "busy"), "aria-busy": busy && "true"};
    if (!isObject(screen)) {
        return h("div", app, banner(message), busy ? h("p", {class: "loading"}, "Loading…")
            : h("p", {class: "more"}, h("button", {type: "button", "data-do": "home"}, "Try again")));
    }
    const over = form !== null ? formSheet(form, {busy, key, message})
        : sheetOf(screen, sheet, {marked, message, width, version});
    // Under a sheet the screen neither takes the focus nor a tap.
    const inert = over !== null && "inert";
    const actions = actionsOf(screen, "screen");
    const step = (name, sign) => actions.filter(([action]) => action.role === name).map(([action, n]) => button(
        action, n, {class: classes("step", name), title: text(action.hint) || text(action.label),
                    "aria-label": text(action.label)}, sign));
    const [bar, rest] = toolbar(offered(screen), width);
    const can = rowsOf(screen, marked, cursor);
    return h("div", app,
        h("header", {inert},
          depth > 1 && h("button", {type: "button", class: "back", "data-do": "back"}, "Back"),
          step("previous", "‹"),
          h("div", {class: "titles"}, h("h1", {}, text(screen.title)),
            screen.subtitle ? h("p", {class: "subtitle"}, text(screen.subtitle)) : null),
          step("next", "›")),
        over === null && banner(message),
        // The help is the last of what `More` lists, and where nothing is behind it the toolbar's last button.
        h("nav", {class: "actions", "aria-label": "Actions", inert},
          bar.map(([action, n]) => button(action, n, {class: role(action)})),
          rest.length ? h("button", {type: "button", class: "rest", "data-do": "rest"}, "More")
              : h("button", {type: "button", class: "help", "data-do": "help"}, "Help")),
        h("main", {inert}, list(screen.blocks).map((block, n) => blockOf(block, n, can, width))),
        h("footer", {inert}, status(screen)),
        over);
}
