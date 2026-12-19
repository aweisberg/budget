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

// The form's state, with the cases of the terminal client's FormState that apply to a page (tui/tests), and
// the files a form sends.

import {baseName, bytes, megabytes, read, refusal} from "../files.js";
import {FormState, MANY, TYPES, optionsOf} from "../forms.js";
import {equal, ok, test} from "./runner.js";
import {field, form, goldens, options} from "./support.js";

const forms = () => goldens().filter(([, result]) => "form" in result).map(([name, result]) => [name, result.form]);

test("a form opens with the values the core sent, and sent untouched it sends them back", () => {
    let [fields, odd] = [0, 0];
    for (const [name, sent] of forms()) {
        const state = new FormState(sent);
        const expected = {};
        for (const f of sent.fields) {
            ok(TYPES.has(f.type), `${name}: ${f.type}`);
            if (f.type === "choice") {
                const values = f.options.map(option => option.value);
                expected[f.name] = values.includes(f.value) ? f.value : values[0] ?? f.value ?? null;
            } else if (f.type === "toggle") {
                expected[f.name] = f.value === true;
            } else if (f.type !== "file" && f.type !== "files") {
                // A month or a date on file that is none ("soon", "12 Aug") was typed into a terminal: a
                // calendar cannot show it, so the field is empty beside the core's error.
                const shape = {month: /^\d{4}-\d{2}$/, date: /^\d{4}-\d{2}-\d{2}$/}[f.type];
                expected[f.name] = shape === undefined || shape.test(f.value) ? f.value : "";
                odd += f.value !== expected[f.name];
            }
            fields += 1;
        }
        equal(state.values(), expected, name);
    }
    ok(fields > 600 && odd === 4, `${fields} fields, ${odd} that are no month or date`);
});

test("a choice of more than ten options only narrows as the user types: a tap on an option picks, and so "
     + "does Enter in the field, which takes the first shown once something is typed", () => {
    const state = new FormState(form([field("c", "choice", {value: "v3", options: options(12)}),
                                      field("few", "choice", {options: options(MANY)})]));
    equal([state.many(0), state.many(1), state.entries[0].pick, state.matching(0).length], [true, false, 3, 12]);
    state.list(0);
    // A list opened to look at and closed with Enter keeps its pick: while nothing is typed there is no first.
    equal([state.open, state.first], [0, null]);
    state.enter();
    equal([state.open, state.entries[0].pick], [null, 3]);
    state.list(0);
    state.input(0, "o");
    state.input(0, "");
    equal([state.matching(0).length, state.first], [12, null]);
    state.input(0, "OPTION 1");
    equal([state.matching(0), state.first, state.entries[0].pick, state.picked(0).value], [[1, 10, 11], 1, 3, "v3"]);
    state.enter();
    equal([state.open, state.first, state.values()], [null, null, {c: "v1", few: "v0"}]);
    // Enter where nothing matches picks nothing, and puts the list away all the same.
    state.list(0);
    state.input(0, "zebra");
    equal([state.matching(0), state.first], [[], null]);
    state.enter();
    equal([state.open, state.entries[0].pick], [null, 1]);
    // A tap picks whatever is typed, and puts the list away.
    state.list(0);
    state.input(0, "option 1");
    state.pick(0, 10);
    equal([state.open, state.values()], [null, {c: "v10", few: "v0"}]);
    // The list is put away by asking for it again or by Esc, with the pick as it is, and opens without what
    // was typed before. With no list open Enter and Esc are nothing to the state.
    state.list(0);
    state.input(0, "9");
    state.shut();
    state.enter();
    state.shut();
    equal([state.open, state.entries[0].pick], [null, 10]);
    state.list(0);
    state.input(0, "9");
    state.list(0);
    state.list(0);
    equal([state.open, state.entries[0].query, state.entries[0].pick], [0, "", 10]);
});

test("a short choice is picked by its place in the menu, and a place it has not is left alone", () => {
    const state = new FormState(form([field("c", "choice", {value: "v1", options: options(3)}),
                                      field("none", "choice", {value: "kept", options: []})]));
    state.list(0);
    equal(state.open, null);
    state.input(0, "2");
    equal(state.values(), {c: "v2", none: "kept"});
    for (const odd of ["7", "-1", "x", "1.5"]) {
        state.input(0, odd);
    }
    state.pick(1, 0);
    equal(state.values(), {c: "v2", none: "kept"});
});

test("text, money, a month and a date are sent as typed, and a toggle as a boolean", () => {
    const state = new FormState(form([field("q", "text", {value: "market"}), field("a", "money"),
                                      field("m", "month", {value: "2026-03"}), field("d", "date", {value: "soon"}),
                                      field("on", "toggle", {value: true}), field("off", "toggle")]));
    equal(state.values(), {q: "market", a: "", m: "2026-03", d: "", on: true, off: false});
    state.input(0, "corner bakery");
    state.input(1, "12.50");
    state.input(3, "2026-03-09");
    state.toggle(4);
    state.toggle(5);
    state.toggle(0);
    state.input(9, "no such field");
    equal(state.values(), {q: "corner bakery", a: "12.50", m: "2026-03", d: "2026-03-09", on: false, off: true});
});

test("the first field with an error is found, and what the page says of a field's files comes first", () => {
    const state = new FormState(form([field("a", "text"), field("f", "files", {error: "Choose a file."}),
                                      field("b", "money", {error: "Not an amount."})]));
    equal([state.firstError, state.error(0), state.error(1)], [1, null, "Choose a file."]);
    state.attach(1, [], "This is too much to send at once.");
    equal([state.error(1), state.values()], ["This is too much to send at once.", null]);
    state.attach(1, [{name: "a.csv", data_b64: "eA=="}]);
    equal([state.error(1), state.values()], ["Choose a file.", {a: "", f: [{name: "a.csv", data_b64: "eA=="}], b: ""}]);
    equal(new FormState(form([field("a", "text")])).firstError, -1);
});

test("one file is sent as itself, several as a list, and none as nothing", () => {
    const state = new FormState(form([field("one", "file"), field("several", "files")]));
    equal(state.values(), {});
    const [a, b] = [{name: "a.yaml", data_b64: "eA=="}, {name: "b.csv", data_b64: "eQ=="}];
    state.attach(0, [a]);
    state.attach(1, [a, b]);
    state.attach(5, [a]);
    equal(state.values(), {one: a, several: [a, b]});
});

test("the files read are kept when the same form comes back, and not for another form", () => {
    const sent = form([field("files", "files"), field("note", "text")]);
    const first = new FormState(sent);
    first.attach(0, [{name: "a.csv", data_b64: "eA=="}]);
    first.input(1, "typed");
    const again = new FormState(form([field("files", "files", {error: "Not a bank's export."}),
                                      field("note", "text", {value: "as the core sent it back"})]), first);
    equal(again.values(), {files: [{name: "a.csv", data_b64: "eA=="}], note: "as the core sent it back"});
    equal(new FormState(form([field("files", "files")]), first).values(), {});
});

test("a form with a field of a type the page does not know cannot be sent", () => {
    const state = new FormState(form([field("a", "text"), field("c", "colour", {value: "red"})]));
    equal([state.known(0), state.known(1), state.sendable, state.values()], [true, false, false, null]);
    const odd = new FormState({fields: [null, 4, {}]});
    equal([odd.fields.length, odd.sendable, new FormState(null).values(), optionsOf({options: 4})], [1, false, {}, []]);
});

// files.js

const file = (name, data, size = data.length) => ({
    name, size, arrayBuffer: async () => new Uint8Array([...data].map(c => c.charCodeAt(0))).buffer});

test("a file's name is its last part, as text", () => {
    equal(["budget.yaml", "a/b/c.csv", "C:\\Users\\x\\d.csv", " spaced.csv ", "", ".", "x/..", null, "dir/"]
        .map(baseName), ["budget.yaml", "c.csv", "d.csv", "spaced.csv", "download", "download", "download",
                         "download", "download"]);
});

test("files are read into their names and base64, and one that cannot be read is named", async () => {
    equal(await read([file("a.csv", "x"), file("folder/b.csv", "date,amount\n")]),
          [{name: "a.csv", data_b64: "eA=="}, {name: "b.csv", data_b64: "ZGF0ZSxhbW91bnQK"}]);
    const gone = {name: "gone.csv", size: 1, arrayBuffer: async () => { throw new Error("The file is not there"); }};
    let said = null;
    try {
        await read([file("a.csv", "x"), gone]);
    } catch (e) {
        said = e.message;
    }
    equal(said, "Cannot read gone.csv: The file is not there");
});

test("files that are more than the core takes in one call are refused by their sizes, before any is read", () => {
    const mb = 1024 * 1024;
    equal(refusal([]), null);
    equal(refusal([file("a.csv", "", 23 * mb), file("b.csv", "", 900 * 1024)]), null);
    // What it says is the files' own sizes against what one call carries of files, which is three quarters of
    // the 32 MB less the room for the rest of the request.
    equal(refusal([file("a.csv", "", 20 * mb), file("x/b.csv", "", 4 * mb)]),
          "These files are 24.0 MB together, and one call takes 23.9 MB of files. Choose fewer at a time: "
          + "a.csv (20.0 MB), b.csv (4.0 MB).");
    equal(refusal([file("x/big.yaml", "", 30 * mb)]), "big.yaml is 30.0 MB, and one call takes 23.9 MB of files.");
    equal([refusal([file("a.csv", "", 24 * mb - 48 * 1024)]) === null,
           refusal([file("a.csv", "", 24 * mb - 48 * 1024 + 1)]) === null], [true, false]);
    equal(megabytes(1536 * 1024), "1.5 MB");
});

test("a download's bytes are what its base64 says, and data that is no base64 is an error", () => {
    equal([...bytes({data_b64: "ZGF0ZSxhbW91bnQK"})].map(c => String.fromCharCode(c)).join(""), "date,amount\n");
    equal([bytes({}).length, bytes(null).length], [0, 0]);
    let failed = false;
    try {
        bytes({data_b64: "not base64!"});
    } catch (e) {
        failed = true;
    }
    ok(failed);
});
