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

// What the page's tests share: the golden answers of the protocol, a scripted core, and builders of what a core
// sends. The builders are those of the terminal client's tests (tui/tests/support.py), so that the cases ported
// from them read alike.

import {clientContext} from "../controller.js";

// all.js is run as: jsc -m all.js -- <repository> <check|update> <kind:name>...
const [ROOT, MODE, ...NAMED] = globalThis.arguments;
const named = kind => NAMED.filter(name => name.startsWith(kind + ":")).map(name => name.slice(kind.length + 1));

export const UPDATE = MODE === "update";
export const CLIENT = clientContext("regular");
export const SOURCES = named("web");
export const SNAPSHOTS = named("snapshot");

const GOLDEN = named("golden");
const cache = new Map();

export function read(path) {
    return readFile(`${ROOT}/${path}`);
}

export function write(path, text) {
    writeFile(`${ROOT}/${path}`, text);
}

function file(name) {
    if (!cache.has(name)) {
        cache.set(name, JSON.parse(read(`protocol/golden/${name}`)));
    }
    return cache.get(name);
}

/** Every golden answer that is a UiResult, as [file name, result]. */
export function goldens() {
    return GOLDEN.filter(name => name.endsWith(".response.json"))
        .map(name => [name, file(name).result])
        .filter(([, result]) => result !== null && typeof result === "object" && "nav" in result);
}

/** Each `more` call on file: the name of its file, the request, and the result of its golden answer. */
export function goldenPages() {
    return GOLDEN.filter(name => name.endsWith(".more.request.json"))
        .map(name => [name, file(name), file(name.replace(".request.", ".response.")).result]);
}

export const copy = value => JSON.parse(JSON.stringify(value));

/** A scripted core, which keeps the calls it was sent. It answers a call with the next of its script; when
 * that has run out, with what it has for the method, and failing that with `otherwise`. An answer is a result,
 * an error to throw, or a function of the params. */
export class Core {
    constructor(...script) {
        this.script = script;
        this.answers = {};
        this.otherwise = new Error("the test has no answer for a call");
        this.calls = [];
        this.call = (method, params) => {
            this.calls.push([method, params]);
            let answer = this.script.length ? this.script.shift() : this.answers[method] ?? this.otherwise;
            if (typeof answer === "function") {
                answer = answer(params);
            }
            if (answer instanceof Error) {
                throw answer;
            }
            return copy(answer);
        };
    }

    next(...script) {
        this.script.push(...script);
        return this;
    }

    methods() {
        return this.calls.map(([method]) => method);
    }
}

export function call(method, params = {}) {
    return {method, params};
}

export function action(key, method, scope = "screen", params = {}) {
    return {id: key, label: method, role: "normal", key, scope, call: call(method, params)};
}

export function row(id, {ref = true, kind = "data"} = {}) {
    return {id, kind, cells: [`Row ${id}`], ...(ref ? {ref: {r: id}} : {})};
}

/** A list of one column. */
export function listing(rows = [], select = "row") {
    return {type: "list", select, rows: [...rows],
            fields: [{name: "m", title: "M", role: "title", priority: 1, align: "left"}]};
}

export function screen(method, blocks = [], {actions = [], ...params} = {}) {
    return {source: call(method, params), title: method, blocks: [...blocks], actions: [...actions]};
}

export function push(s, extra = {}) {
    return {nav: "push", screen: s, ...extra};
}

/** A list as the core sends it `size` rows at a time (05 §12): the list with its first page, its total rows and
 * its `more`, and what answers a `more` call from its params. */
export function pages(whole, size, params = {}, method = "ui.home.more") {
    const rows = whole.rows.filter(r => r.kind !== "total");
    const more = after => (after < rows.length ? {more: call(method, {...params, after})} : {});
    const answer = sent => copy({nav: "none", rows: {rows: rows.slice(sent.after, sent.after + size),
                                                     ...more(sent.after + size)}});
    const first = {...whole, rows: [...rows.slice(0, size), ...whole.rows.filter(r => r.kind === "total")],
                   ...more(size)};
    return [copy(first), answer];
}

/** A form's field as the core sends one. */
export function field(name, type, extra = {}) {
    return {name, label: `The ${name}`, type, required: false, ...extra};
}

/** The options of a choice: `Option 0` with the value `v0`, and so on. */
export function options(count) {
    return Array.from({length: count}, (_, k) => ({value: `v${k}`, label: `Option ${k}`}));
}

export function form(fields = [], extra = {}) {
    return {title: "A form", fields, submit: call("form.submit"), submit_label: "Save", ...extra};
}

export const LIST = {
    type: "list", select: "multi", empty_text: "Nothing yet.",
    fields: [{name: "m", title: "Merchant", role: "title", priority: 1},
             {name: "a", title: "Amount", role: "value", priority: 2, align: "right"},
             {name: "c", title: "Category", role: "subtitle", priority: 3},
             {name: "d", title: "Date", role: "status", priority: 4},
             {name: "n", title: "Note", role: "meta", priority: 5}],
    rows: [{kind: "group", cells: ["March", "", "", "", ""]},
           {id: "r1", kind: "data", cells: ["Corner Bakery", {text: "-$12.50", style: "bad"}, "Food", "Mar 9",
                                            "a note"], ref: {t: 1}},
           {id: "r2", kind: "data", cells: ["Paycheck", "$2,500.00", "Money in", "Mar 9", ""]},
           {kind: "total", cells: ["Total", "$2,487.50", "", "", ""]}],
};
