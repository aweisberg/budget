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

// Wires the modules together (10 §4). One operation runs at a time, and after each the page is brought in step
// with the controller: the tab's history, what is drawn, where the window is scrolled, and the screen's refresh.

import {Controller, PROTOCOL, clientContext, cursorRows, enterAction, error, hasMore,
        unfinished} from "./controller.js";
import {drawer, keep, pageRows, reveal, save, scroll} from "./dom.js";
import {baseName, bytes, read, refusal} from "./files.js";
import {FormState} from "./forms.js";
import {listen} from "./input.js";
import {PAGES, SCROLLS, STEPS, actionFor, moves, nextList, target} from "./keys.js";
import {sizeFor} from "./layout.js";
import {RpcError, TransportError, call} from "./rpc.js";
import {hasMenu, listed, restActions, view} from "./views.js";

/** Starts the page in a window: `system.hello`, then `ui.home` (10 §5). Gives the controller and a promise of
 * everything asked so far being done, which the tests wait for. */
export function start({window, document, call}) {
    const root = document.getElementById("app");
    const draw = drawer(document, root);
    const c = new Controller(call, clientContext(sizeFor(window.innerWidth)), download => {
        // The name comes from the core: only its last part is used, as the terminal client takes it.
        try {
            save(window, document, baseName(download?.name), String(download?.media_type || "application/octet-stream"),
                 bytes(download));
        } catch (e) {
            c.message = error(`${c.message?.text ? `${c.message.text} ` : ""}The download was not saved: `
                + `${e?.message ?? e}`);
        }
    });
    let queue = Promise.resolve();
    let busy = 0;
    let form = null; // the state of the form that is open
    let key = 0; // which form that is, counted: the form the core answers next is another
    let fresh = false; // the form has not been drawn yet
    // The sheet of the page's own that is open: a row's menu {kind: "menu", row}, what the toolbar has no room
    // for {kind: "rest"}, or the help {kind: "help"}.
    let sheet = null;
    let faced = null; // the sheet that was given the focus
    let pointing = false; // the cursor's row is shown: a key has used it, and no tap has come since (10 §5)
    let seek = false; // the cursor has moved, and its row is to be brought into view
    let version = null; // the core's, as its hello said
    let at = 1; // where the tab's history is: an entry for each screen, and one more for a form or a sheet
    let shown = null; // the stack's entry that the window was last scrolled for
    let waited = null; // the screen whose refresh is waited for, or has failed
    let timer = null;
    let due = false;
    let width = window.innerWidth; // as the last resize left it
    let unfetched = null; // the list whose rows did not come: the button fetches them, the scrolling no longer

    const show = () => draw(view({screen: c.screen, message: c.message, form, key, sheet, marked: c.marked,
                                  cursor: pointing ? c.top?.cursor ?? null : null, depth: c.stack.length,
                                  busy: busy > 0, version}, window.innerWidth));

    /** Whether the row with this id is one of the screen on top that has a menu. */
    const offers = id => hasMenu(c.screen) && cursorRows(c.screen).some(row => row.id === id && "ref" in row);

    /** Whether the sheet still has something to show: a menu is of a row that is here, and the rest of the
     * toolbar is none in a window that has room for all of it. */
    const holds = () => c.screen !== null && (sheet.kind === "menu" ? offers(sheet.row)
        : sheet.kind !== "rest" || restActions(c.screen, window.innerWidth).length > 0);

    /** The state beside the controller in step with it: a form the core sent has a state of its own, and one
     * that came in answer to the form before keeps the files read for that; a sheet of the page's own has
     * something to show, and is not open under a form. */
    function follow() {
        if (c.form !== (form?.form ?? null)) {
            form = c.form === null ? null : new FormState(c.form, form);
            key += 1;
            fresh = form !== null;
        }
        if (sheet !== null && (form !== null || !holds())) {
            sheet = null;
        }
    }

    /** How far from the first screen the page is: the screens, and a form or a sheet over the last. */
    const steps = () => Math.max(1, c.stack.length) + (c.form !== null || sheet !== null ? 1 : 0);

    /** One step back: the sheet is put away or the form is closed, without a call; otherwise the stack pops. */
    async function stepBack() {
        if (sheet !== null) {
            sheet = null;
            return true;
        }
        return c.back();
    }

    /** The page's steps mirrored in the tab's history, so that Back takes one (10 §5): an entry for each
     * screen above the first, and one for a form or a sheet, which is its own step back. Where the history is
     * ahead, as after Forward or when the core has closed a form, it is taken back. */
    function mirror() {
        const want = steps();
        for (; at < want; at++) {
            window.history.pushState({at: at + 1}, "");
        }
        if (at > want) {
            window.history.go(want - at);
            at = want;
        }
    }

    /** The refresh of the screen on top (05 §5): made once its seconds have passed with no form open, not
     * while the tab is hidden, and after a call that failed not again until the screen is loaded anew. */
    function arm() {
        const screen = c.screen;
        const refresh = c.form === null && sheet === null ? screen?.refresh : null;
        if (typeof refresh?.after !== "number" || typeof refresh.call?.method !== "string") {
            window.clearTimeout(timer);
            waited = null;
            due = false;
        } else if (waited !== screen) {
            window.clearTimeout(timer);
            waited = screen;
            due = false;
            timer = window.setTimeout(poll, refresh.after * 1000);
        }
    }

    function poll() {
        if (document.hidden) {
            due = true;
            return;
        }
        const screen = waited;
        run(async () => {
            if (screen !== null && c.screen === screen && c.form === null && sheet === null && await c.poll()) {
                waited = null;
            }
        });
    }

    function settle() {
        follow();
        mirror();
        show();
        if (fresh || (sheet !== null && sheet !== faced)) {
            // A form opens on its first field that has an error, else on its first field (07 §3). A sheet
            // without fields takes the focus itself, so that the keys that scroll are its own.
            fresh = false;
            reveal(window, root, "[aria-invalid]", "[data-field]", "[aria-modal]");
        }
        faced = sheet;
        if (c.top !== shown) {
            shown = c.top;
            window.scrollTo(0, shown?.scroll ?? 0);
        }
        if (seek) {
            seek = false;
            keep(root);
        }
        arm();
        watch();
    }

    /** Runs an operation after those asked before it, and brings the page in step when it is done. */
    function run(operation) {
        queue = queue.then(async () => {
            c.setScroll(window.scrollY);
            busy += 1;
            show();
            try {
                await operation();
            } catch (e) {
                c.message = error(`The page failed: ${e?.name}: ${e?.message}`);
            }
            busy -= 1;
            settle();
        });
        return queue;
    }

    async function load() {
        let hello;
        try {
            hello = await call("system.hello", {});
        } catch (e) {
            if (!(e instanceof RpcError || e instanceof TransportError)) {
                throw e;
            }
            c.message = error(e.message);
            return;
        }
        version = typeof hello?.core_version === "string" ? hello.core_version : null;
        const speaks = Array.isArray(hello?.protocol) ? hello.protocol : [];
        if (!speaks.includes(PROTOCOL)) {
            c.message = error(`The core (${hello?.core_version ?? "unknown version"}) speaks protocol `
                + `${speaks.join(", ") || "none"}, and this page speaks only ${PROTOCOL}. Load the page again.`);
            return;
        }
        await c.openHome();
    }

    /** An operation on the screen that is shown now, which does nothing if another has taken its place by the
     * time its turn comes: a second tap must not act on a screen the user has not seen. */
    const here = operation => {
        const screen = c.screen;
        return run(async () => {
            if (c.screen === screen) {
                await operation(screen);
            }
        });
    };

    /** Something the user did that makes no call, in its turn among the operations. */
    function local(change) {
        queue = queue.then(() => {
            change();
            settle();
        });
        return queue;
    }

    /** Something the user did to the screen that is shown now, which makes no call. */
    const seen = change => {
        const screen = c.screen;
        return local(() => {
            if (c.screen === screen) {
                change(screen);
            }
        });
    };

    /** An operation on the form that is open now, which does nothing once the core has answered it. With no
     * form open it is no operation at all: nothing is drawn for a key that does nothing. */
    const filling = operation => {
        const state = form;
        return state === null ? queue : run(async () => {
            if (form === state) {
                await operation(state);
            }
        });
    };

    /** A change to the form that is open now, by the field it names where it names one: `toggle:2`,
     * `pick:3:14`. */
    const fill = (change, numbers = "") => {
        const state = form;
        return state === null ? queue : local(() => {
            if (form === state) {
                change(state, ...numbers.split(":").map(Number));
            }
        });
    };

    /** The next rows of a list (05 §12). After a call that failed the list waits to be asked: what comes near
     * by itself would otherwise ask a core that is down again and again. */
    const more = (n, asked) => here(async screen => {
        const block = screen.blocks[n];
        if (hasMore(block) && (asked || block !== unfetched)) {
            unfetched = await c.more(block) ? null : block;
        }
    });

    /** The cursor goes to this row, where there is one, by a key: it is shown from now on, and in view. */
    function point(row) {
        if (row !== null) {
            c.moveCursor(row);
            pointing = true;
            seek = true;
        }
        return row !== null;
    }

    /** Whether the cursor's row is not shown though there is one. A key that needs the row then acts on
     * nothing: nothing is done to a row the user cannot see marked. */
    const unseen = () => !pointing && c.top.cursor !== null;

    /** Whether a key that needs the cursor's row may act. Where the row is not shown it may not: the key shows
     * the row where it is and keeps it in view, and the next such key acts. */
    function aimed() {
        if (unseen()) {
            point(c.top.cursor);
            return false;
        }
        return true;
    }

    /** A key that moves (07 §3). Where the cursor has no row to go to the window scrolls: by Safari itself
     * for a key Safari scrolls with, which is then not the page's, and by the page for the others. The key
     * to the last row fetches what is left of the list first. */
    function move(name) {
        const page = pageRows(window, root);
        const fetches = !unseen() && STEPS[name] === Infinity && unfinished(c.screen).length > 0;
        if (!unseen() && SCROLLS.has(name) && !fetches && target(c.screen, c.top.cursor, name, page) === null) {
            return false;
        }
        const step = screen => {
            if (aimed() && !point(target(screen, c.top.cursor, name, page))) {
                scroll(window, document, STEPS[name] ?? 0, PAGES[name] ?? 0);
            }
        };
        if (fetches) {
            here(async screen => {
                await c.loadRest();
                step(screen);
            });
        } else {
            seen(step);
        }
        return true;
    }

    /** Whether an action is for the cursor's row: one of a row, and one of the marked rows while none is
     * marked. */
    const ofCursor = action => action.scope === "row" || (action.scope === "selection"
        && !cursorRows(c.screen).some(row => c.marked.has(row.id)));

    /** An action by its key, which puts away the sheet that listed it. One for the cursor's row needs that
     * row shown, but from a row's menu, which names its row: there it acts at once. */
    const press = action => here(() => {
        const named = sheet?.kind === "menu";
        sheet = null;
        if (ofCursor(action)) {
            if (!named && !aimed()) {
                return false;
            }
            pointing = true;
        }
        return c.runAction(action);
    });

    const watch = listen({window, document, root, on: {
        /** A key that is no control's own, by its name (07 §3). Answers whether it is the page's: the page's
         * own keys first, then the screen's actions by theirs. Under a form only Enter is, which submits it;
         * under a sheet of the page's own, the keys of the actions it lists. */
        key(name, repeat = false) {
            const screen = c.screen;
            // A key that is held down acts once; only the keys that move go on.
            const once = operation => {
                if (!repeat) {
                    operation();
                }
                return true;
            };
            const pressed = action => action !== null && once(() => press(action));
            if (form !== null) {
                return name === "enter" && once(() => this.act("submit"));
            }
            if (screen === null) {
                return name === "r" && once(() => this.act("home"));
            }
            if (sheet !== null) {
                return pressed(actionFor(listed(screen, sheet, c.marked, window.innerWidth), name));
            }
            if (moves(name)) {
                return move(name);
            }
            switch (name) {
            case "q":
                return once(() => this.act("back"));
            case "r":
                return once(() => here(() => c.reload()));
            case "?":
                return once(() => this.act("help"));
            case "tab":
                if (nextList(screen, c.top.cursor) === null) {
                    return false;
                }
                seen(now => aimed() && point(nextList(now, c.top.cursor)));
                return true;
            case " ":
                // Where the cursor's row cannot be marked Space is Safari's, which scrolls with it.
                return cursorRows(screen, "multi").some(row => row.id === c.top.cursor) && once(() => seen(() => {
                    if (aimed()) {
                        c.toggleMark(c.top.cursor);
                    }
                }));
            default:
                return pressed(actionFor(screen.actions, name));
            }
        },
        /** A pointer came down: the cursor's row is shown no longer, so a phone never sees one. */
        touch() {
            if (pointing) {
                pointing = false;
                show();
            }
        },
        act(name) {
            // What follows the first colon is a place in a list or a row's id, which may hold colons itself.
            const colon = name.indexOf(":");
            const [what, n] = colon < 0 ? [name, ""] : [name.slice(0, colon), name.slice(colon + 1)];
            switch (what) {
            case "action":
                // From a row's menu the action is for that row, which is where the cursor went when it opened.
                return here(screen => {
                    sheet = null;
                    return screen.actions[n] && c.runAction(screen.actions[n]);
                });
            case "rest":
            case "help":
                return seen(() => {
                    if (form === null) {
                        sheet = {kind: what};
                    }
                });
            case "more":
                return more(n, true);
            case "sort": {
                // A header names its field by the place of its block, then its own among the block's fields.
                const [block, field] = n.split(":");
                return here(screen => c.sort(screen.blocks[block], field));
            }
            case "back":
                return here(stepBack);
            case "escape":
                // Esc puts away the list of a long choice first; that list is no step in the tab's history.
                return (form?.open ?? null) !== null ? fill(state => state.shut()) : here(stepBack);
            case "enter":
                // Enter in the field that narrows picks from its list and does not submit.
                return form?.open === Number(n) ? fill(state => state.enter()) : this.act("submit");
            case "home":
                return here(load);
            case "submit":
                return filling(async state => {
                    const values = state.values();
                    if (values !== null) {
                        await c.submitForm(values);
                    }
                });
            case "toggle":
                return fill((state, field) => state.toggle(field), n);
            case "list":
                return fill((state, field) => state.list(field), n);
            case "pick":
                return fill((state, field, option) => state.pick(field, option), n);
            case "menu":
                return this.hold(n);
            case "mark":
                return local(() => c.toggleMark(n));
            case "unmark":
                return local(() => { c.marked = new Set(); });
            case "dismiss":
                return local(() => { c.message = null; });
            default:
                return queue;
            }
        },
        near(name) {
            return more(name.split(":")[1], false);
        },
        /** A tap on a row: its `enter` action, and on a screen without one the row's menu. */
        open(id) {
            return here(async screen => {
                const enter = enterAction(screen);
                c.moveCursor(id);
                if (enter !== null) {
                    await c.runAction(enter);
                } else if (offers(id)) {
                    sheet = {kind: "menu", row: id};
                }
            });
        },
        /** The menu of a row, which is where the cursor now is (10 §5). */
        hold(id) {
            return local(() => {
                if (form === null && offers(id)) {
                    c.moveCursor(id);
                    sheet = {kind: "menu", row: id};
                }
            });
        },
        /** What a control holds is the state's at once; only a choice that narrows is drawn again for it. */
        field(n, value) {
            form?.input(n, value);
            return form?.many(n) ? local(() => {}) : queue;
        },
        /** The files chosen for a field are read here, unless they are more than the core takes (05 §2). */
        files(n, files) {
            return filling(async state => {
                const refused = refusal(files);
                try {
                    state.attach(n, refused === null ? await read(files) : [], refused);
                } catch (e) {
                    state.attach(n, [], e.message);
                }
            });
        },
        history(state) {
            // The user went Back or Forward in the tab: the page follows to where the history now is.
            at = Number.isInteger(state?.at) ? state.at : 1;
            return run(async () => {
                while (at < steps() && await stepBack()) {
                    // a form or a sheet first, then one screen at a time, each fetched again as it is returned to
                }
            });
        },
        resize() {
            // Safari on a phone says this whenever its bars come and go, and a Mac many times while a window
            // is dragged. Only a width that crosses a size is an operation, with its call (07 §3).
            const was = width;
            width = window.innerWidth;
            if (sizeFor(width) !== sizeFor(was)) {
                return run(() => c.setSize(sizeFor(width)));
            }
            if (width !== was) {
                show();
            }
            return queue;
        },
        visible() {
            if (!document.hidden && due) {
                due = false;
                poll();
            }
        },
    }});

    // The page puts the window where each screen was left. Safari's own memory of that, by the entries of the
    // tab's history, would move the window a second time, and after Forward to a place of an entry gone by.
    window.history.scrollRestoration = "manual";
    window.history.replaceState({at: 1}, "");
    run(load);
    return {controller: c, done: () => queue};
}

if (typeof document !== "undefined") {
    start({window, document, call});
}
