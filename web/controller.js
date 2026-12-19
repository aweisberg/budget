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

// Navigation state of 07 §3 and the three merges of 05 §8: the terminal client's controller
// (tui/budget_tui/controller.py), ported method for method. Pure: every request goes through `call`.

import {RpcError, TransportError} from "./rpc.js";

export const PROTOCOL = 1;

export function clientContext(size) {
    return {protocol: PROTOCOL, kind: "web", size};
}

export function error(text) {
    return {level: "error", text};
}

const isObject = value => value !== null && typeof value === "object" && !Array.isArray(value);
const list = value => (Array.isArray(value) ? value : []);
const copy = value => JSON.parse(JSON.stringify(value));

export function isList(block) {
    return isObject(block) && block.type === "list";
}

/** Whether this is a list with rows still to fetch (05 §12). */
export function hasMore(block) {
    return isList(block) && isObject(block.more);
}

export function unfinished(screen) {
    return list(screen?.blocks).filter(hasMore);
}

/** How many rows of the list are here. Its total rows do not count: they are over all of it from the start. */
export function loaded(block) {
    return list(block.rows).filter(row => (row.kind ?? "data") !== "total").length;
}

/** Rows the cursor can rest on: data rows with an id in lists that allow selection, or only in those that allow
 * the one given. */
export function cursorRows(screen, select = null) {
    return list(screen?.blocks)
        .filter(block => isList(block) && (block.select ?? "none") !== "none"
            && (select === null || select === block.select))
        .flatMap(block => list(block.rows))
        .filter(row => (row.kind ?? "data") === "data" && "id" in row);
}

export function firstCursor(screen) {
    const rows = cursorRows(screen);
    return rows.length ? rows[0].id : null;
}

/** The screen's action that a tap or Enter on a row makes: the row action keyed `enter`. */
export function enterAction(screen) {
    return list(screen?.actions).find(action => action?.scope === "row" && action.key === "enter") ?? null;
}

/** Puts the rows that the list's `more` call answered after its last row that is no total, and the answer's
 * `more` in place of the list's (05 §12). An answer without rows ends the list, so that no call is made twice
 * for nothing. False, with the list as it was, when the result is no such answer. */
export function takeRows(block, result) {
    const answer = isObject(result) ? result.rows : null;
    if (!isObject(answer) || !Array.isArray(answer.rows)) {
        return false;
    }
    const mine = block.rows ??= [];
    let tail = mine.length;
    while (tail && mine[tail - 1].kind === "total") {
        tail -= 1;
    }
    mine.splice(tail, 0, ...answer.rows);
    if (answer.rows.length && isObject(answer.more)) {
        block.more = answer.more;
    } else {
        delete block.more;
    }
    return true;
}

/** The params a call the core wrote is sent with: its own, the merges of 05 §8, and the client. */
export function request(call, client, merges = {}) {
    return {...copy(call.params ?? {}), ...copy(merges), client: {...client}};
}

/** Whether this is a screen the stack can hold: one that says how to load it again. */
export function reloadable(screen) {
    return isObject(screen) && isObject(screen.source);
}

/** One level of the stack. The screen is kept for when it is gone back to: what the reload then goes by, and
 * what is shown if that call fails. */
export class Entry {
    constructor(screen, cursor, scroll = 0) {
        this.screen = screen;
        this.cursor = cursor;
        this.scroll = scroll;
    }

    static opened(screen) {
        return new Entry(screen, firstCursor(screen));
    }

    get source() {
        return this.screen.source;
    }
}

export class Controller {
    #call;
    #unfetched = null; // what the last `more` that failed said, while it is the message

    constructor(call, client, onDownload = null) {
        this.#call = call;
        this.client = {...client};
        this.onDownload = onDownload;
        this.stack = [];
        this.form = null;
        this.message = null;
        this.marked = new Set();
    }

    get top() {
        return this.stack.at(-1) ?? null;
    }

    get screen() {
        return this.top?.screen ?? null;
    }

    cursorRow() {
        const top = this.top;
        return top === null ? null : cursorRows(top.screen).find(row => row.id === top.cursor) ?? null;
    }

    moveCursor(rowId) {
        if (this.top !== null && cursorRows(this.top.screen).some(row => row.id === rowId)) {
            this.top.cursor = rowId;
        }
    }

    setScroll(offset) {
        if (this.top !== null) {
            this.top.scroll = Math.max(0, offset);
        }
    }

    toggleMark(rowId) {
        if (this.top !== null && cursorRows(this.top.screen, "multi").some(row => row.id === rowId)) {
            if (!this.marked.delete(rowId)) {
                this.marked.add(rowId);
            }
        }
    }

    async openHome() {
        const result = await this.#send({method: "ui.home", params: {}});
        if (result !== null) {
            this.stack = [];
            await this.apply(result);
        }
    }

    async apply(result) {
        if (!isObject(result)) {
            this.message = error("The core sent something that is not a result.");
            return;
        }
        const nav = result.nav ?? "none";
        const screen = result.screen;
        if ((nav === "push" || nav === "replace") && !reloadable(screen)) {
            this.message = error(`The core sent ${nav} without a screen.`);
            return;
        }
        this.message = result.message ?? null;
        this.form = result.form ?? null;
        if (nav !== "none") {
            this.marked = new Set();
        }
        if (nav === "replace" && this.stack.length) {
            this.stack[this.stack.length - 1] = Entry.opened(screen);
        } else if (nav === "push" || nav === "replace") {
            this.stack.push(Entry.opened(screen));
        } else if ((nav === "pop" || nav === "reload") && this.stack.length) {
            if (nav === "pop" && this.stack.length > 1) {
                this.stack.pop();
            }
            await this.#refresh();
        }
        if ((result.download ?? null) !== null && this.onDownload !== null) {
            this.onDownload(result.download);
        }
    }

    /** Sends the action's call with its merges. Answers false when the action does not apply. */
    async runAction(action) {
        const merges = {};
        const scope = action.scope ?? "screen";
        if (scope === "row") {
            const row = this.cursorRow();
            if (row === null || !("ref" in row)) {
                return false;
            }
            merges.ref = row.ref;
        } else if (scope === "selection") {
            let rows = this.top === null ? [] : cursorRows(this.top.screen).filter(row => this.marked.has(row.id));
            const row = this.cursorRow();
            if (!rows.length && row !== null) {
                rows = [row];
            }
            const refs = rows.filter(r => "ref" in r).map(r => r.ref);
            if (!refs.length) {
                return false;
            }
            merges.refs = refs;
        }
        const result = await this.#send(action.call, merges);
        if (result !== null) {
            await this.apply(result);
        }
        return true;
    }

    /** Sorts a list by the field at that place among its fields, with the call the field carries (05 §5.2),
     * which needs nothing merged. Answers false for a field that has none. */
    async sort(block, place) {
        const field = (Array.isArray(block?.fields) ? block.fields : []).filter(isObject)[place];
        if (!isObject(field?.sort) || !isObject(field.sort.call)) {
            return false;
        }
        const result = await this.#send(field.sort.call);
        if (result !== null) {
            await this.apply(result);
        }
        return true;
    }

    async submitForm(values) {
        if (this.form === null) {
            return;
        }
        const result = await this.#send(this.form.submit, {values});
        if (result !== null) {
            await this.apply(result);
        }
    }

    /** Makes the `refresh` call of the screen on top (05 §5) and applies what it answers as any other result,
     * but that an answer which changes nothing leaves the message that is shown. False when the call failed,
     * which the message then says. */
    async poll() {
        const said = this.message;
        const result = await this.#send(this.top.screen.refresh.call);
        if (result === null) {
            return false;
        }
        await this.apply(result);
        if (isObject(result) && !("message" in result) && !("form" in result)) {
            this.message = said;
        }
        return true;
    }

    cancelForm() {
        this.form = null;
    }

    /** Closes the form, without a call. Otherwise pops, and fetches the screen it returns to again as a reload
     * does, so that it shows what was changed from the screen above it; when that call fails the screen stays
     * as it was. Answers false at the first screen, which there is nothing behind. */
    async back() {
        if (this.form !== null) {
            this.form = null;
            return true;
        }
        if (this.stack.length <= 1) {
            return false;
        }
        this.stack.pop();
        this.marked = new Set();
        this.message = null;
        await this.#refresh();
        return true;
    }

    async reload() {
        if (this.stack.length) {
            this.message = null;
            await this.#refresh();
        }
    }

    async setSize(size) {
        if (size !== this.client.size) {
            this.client.size = size;
            if (this.stack.length) {
                await this.#refresh();
            }
        }
    }

    /** Fetches the next page of a list of the top screen (05 §12). False when nothing came: the list is whole,
     * or the call failed, which the message then says and which leaves the list as it is. */
    async more(block) {
        if (!hasMore(block)) {
            return false;
        }
        let result = await this.#send(block.more);
        if (result !== null && !takeRows(block, result)) {
            this.message = error("The core sent no rows for the rest of a list.");
            result = null;
        }
        if (result === null) {
            this.#unfetched = this.message;
        } else if (this.#unfetched !== null) {
            if (this.message === this.#unfetched) {
                this.message = null;
            }
            this.#unfetched = null;
        }
        return result !== null;
    }

    /** Fetches what is left of the list the cursor is in, and without a cursor of every list (07 §3). */
    async loadRest() {
        const top = this.top;
        if (top === null) {
            return;
        }
        for (const block of unfinished(top.screen)) {
            if (top.cursor === null || cursorRows({blocks: [block]}).some(row => row.id === top.cursor)) {
                while (await this.more(block)) {
                    // page by page to the end
                }
            }
        }
    }

    async #send(call, merges = {}) {
        try {
            return await this.#call(call.method, request(call, this.client, merges));
        } catch (e) {
            if (e instanceof RpcError || e instanceof TransportError) {
                this.message = error(e.message);
                return null;
            }
            throw e;
        }
    }

    /** After a reload (07 §3): fetches pages of each list until the row the cursor was on is back, or as many
     * rows are here as were before. */
    async #catchUp(was, now, cursor) {
        const [before, after] = [was, now].map(screen => list(screen.blocks).filter(isList));
        for (let i = 0; i < Math.min(before.length, after.length); i++) {
            const block = after[i];
            while (loaded(block) < loaded(before[i]) && list(block.rows).every(row => row.id !== cursor)
                    && await this.more(block)) {
                // until the row is back
            }
        }
    }

    /** Calls the top's source again and swaps the screen in, keeping the cursor where it can. */
    async #refresh() {
        const top = this.top;
        const result = await this.#send(top.source);
        if (result === null) {
            return;
        }
        const screen = isObject(result) ? result.screen : null;
        if (!reloadable(screen)) {
            this.message = error("The core sent no screen on reload.");
            return;
        }
        await this.#catchUp(top.screen, screen, top.cursor);
        const old = cursorRows(top.screen).map(row => row.id);
        const now = cursorRows(screen).map(row => row.id);
        if (!now.includes(top.cursor)) {
            const index = Math.max(0, old.indexOf(top.cursor));
            top.cursor = now.length ? now[Math.min(index, now.length - 1)] : null;
        }
        top.screen = screen;
        this.marked = new Set([...this.marked].filter(id => now.includes(id)));
        if (this.message === null) {
            this.message = result.message ?? null;
        }
    }
}
