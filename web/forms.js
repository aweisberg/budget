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

// What is being put into a form (05 §6): a value for each field, which choice lists its options, and the files
// that were read. Pure, and the counterpart of FormState in tui/budget_tui/views.py: the controls of the page
// tell it what the user did, views.js draws it, and values() is what a submit sends.

export const TYPES = new Set(["text", "choice", "toggle", "money", "month", "date", "file", "files"]);
// A choice of more options than this is a list that narrows as the user types; up to it, the system's menu.
// A phone's menu shows about this many without scrolling, and under it typing costs more than it saves.
export const MANY = 10;
const FILES = new Set(["file", "files"]);
// What the system's month and date pickers hold, and so what a value must look like to be shown in one.
const SHAPES = {month: /^\d{4}-\d{2}$/, date: /^\d{4}-\d{2}-\d{2}$/};

const isObject = value => value !== null && typeof value === "object" && !Array.isArray(value);
const objects = value => (Array.isArray(value) ? value.filter(isObject) : []);
const fold = text => String(text ?? "").toLowerCase();

export function optionsOf(field) {
    return objects(field.options);
}

export class FormState {
    /** `previous` is the state of the form that was open when this one came. The files read for it are kept
     * when this is the same form answered again, since the core does not send a file back. */
    constructor(form, previous = null) {
        this.form = form;
        this.fields = objects(form?.fields);
        const again = previous !== null && JSON.stringify(previous.names()) === JSON.stringify(this.names());
        this.entries = this.fields.map((field, n) => {
            const value = field.value;
            const pick = Math.max(0, optionsOf(field).findIndex(option => option.value === value));
            const shape = SHAPES[field.type];
            const text = ["choice", "toggle"].includes(field.type) || value === null || value === undefined
                || FILES.has(field.type) || (shape !== undefined && !shape.test(String(value))) ? "" : String(value);
            return {text, pick, on: value === true, query: "", error: null,
                    files: again && FILES.has(field.type) ? previous.entries[n].files : []};
        });
        this.open = null; // the field whose options are listed
    }

    names() {
        return this.fields.map(field => field.name ?? null);
    }

    /** Whether the page has a control for the field: one of a type it does not know is said in a line, and the
     * form cannot be sent (05 §5.3). */
    known(n) {
        return TYPES.has(this.fields[n].type);
    }

    get sendable() {
        return this.fields.every((_, n) => this.known(n));
    }

    many(n) {
        return this.fields[n].type === "choice" && optionsOf(this.fields[n]).length > MANY;
    }

    /** What is said beside the field: what the page found wrong with its files, else what the core said. */
    error(n) {
        return this.entries[n].error ?? this.fields[n].error ?? null;
    }

    /** The first field that has something wrong, or -1. */
    get firstError() {
        return this.fields.findIndex((_, n) => this.error(n));
    }

    /** The options of field n that the text typed into it narrows to, by index. */
    matching(n) {
        const query = fold(this.entries[n].query);
        return optionsOf(this.fields[n]).map((_, k) => k)
            .filter(k => fold(optionsOf(this.fields[n])[k].label).includes(query));
    }

    picked(n) {
        return optionsOf(this.fields[n])[this.entries[n].pick] ?? null;
    }

    /** What a control of field n now holds: the text of a field that is typed or picked from a calendar, the
     * words that narrow a long choice, or the place of the option chosen in a menu. */
    input(n, value) {
        const entry = this.entries[n];
        if (entry === undefined) {
            return;
        }
        if (this.fields[n].type !== "choice") {
            entry.text = String(value);
        } else if (this.many(n)) {
            // Typing only narrows: a slip of the finger must not change what Save sends. The pick changes by
            // a tap on an option, or by Enter in the field that narrows.
            entry.query = String(value);
        } else {
            this.pick(n, Number(value));
        }
    }

    pick(n, k) {
        if (this.fields[n]?.type === "choice" && Number.isInteger(k) && k >= 0
                && k < optionsOf(this.fields[n]).length) {
            this.entries[n].pick = k;
            this.open = null;
        }
    }

    toggle(n) {
        if (this.fields[n]?.type === "toggle") {
            this.entries[n].on = !this.entries[n].on;
        }
    }

    /** Lists the options of a long choice, or puts the list away when it is the one that shows. */
    list(n) {
        if (n in this.entries && this.many(n)) {
            this.open = this.open === n ? null : n;
            this.entries[n].query = "";
        }
    }

    /** The option that Enter in the field that narrows would pick: the first that the open list shows, once
     * something is typed. Null while nothing is typed (a list opened to look at and closed with Enter keeps
     * its pick), when nothing matches, and when no list is open. */
    get first() {
        if (this.open === null || this.entries[this.open].query === "") {
            return null;
        }
        return this.matching(this.open)[0] ?? null;
    }

    /** Enter in the field that narrows: picks `first`, when there is one, and puts the list away either
     * way. */
    enter() {
        if (this.first !== null) {
            this.entries[this.open].pick = this.first;
        }
        this.open = null;
    }

    /** Puts away the list that shows, with what is picked as it is. */
    shut() {
        this.open = null;
    }

    /** The files chosen for field n as they are sent, or why they cannot be. */
    attach(n, files, error = null) {
        if (FILES.has(this.fields[n]?.type)) {
            this.entries[n].files = files;
            this.entries[n].error = error;
        }
    }

    /** Field name to value for the submit, or null when the form cannot be sent: it has a field the page does
     * not know, or files that cannot be sent. A file field left empty sends nothing. */
    values() {
        if (!this.sendable || this.entries.some(entry => entry.error !== null)) {
            return null;
        }
        const out = {};
        this.fields.forEach((field, n) => {
            const entry = this.entries[n];
            switch (field.type) {
            case "toggle":
                out[field.name] = entry.on;
                break;
            case "choice":
                out[field.name] = optionsOf(field).length ? this.picked(n).value : field.value ?? null;
                break;
            case "file":
            case "files":
                if (entry.files.length) {
                    out[field.name] = field.type === "files" ? entry.files : entry.files[0];
                }
                break;
            default:
                out[field.name] = entry.text;
            }
        });
        return out;
    }
}
