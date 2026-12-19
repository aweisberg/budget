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

// Taps, presses and keys → the operations of the page (10 §4): a tap on what names an operation, a tap on a
// row, a finger that rests on a row, what a control of a form now holds, the keys that are no control's own,
// the tab's history, the window's width, and the end of a list coming near.

import {keyOf} from "./keys.js";

const NAMED = "[data-do], [data-row]";
const MORE = '[data-do^="more:"]';
// How long a finger rests on a row before its menu opens, and how far it may stray meanwhile, in CSS pixels.
export const HOLD = 500;
const STRAY = 10;
// Enter and Space on one of these are the element's own: they press it.
const PRESSED = ["button", "a"];
// In one of these every key but Esc is the control's own, and of a field that is typed into Enter is the form's.
const CONTROLS = ["input", "select", "textarea"];

/** Listens under `root` and on the window, and tells `on` what was asked: act(name) for a `data-do`, open(id)
 * for a row and hold(id) for a long press on one, touch() for any pointer that comes down, field(n, value) and
 * files(n, files) for the controls of a form, key(name, repeat) for a key that is no control's own, which
 * answers whether it was the page's, and history(state), resize() and visible(). Gives a function to call after
 * each drawing, which watches for the buttons that fetch more rows coming within a window's height of what is
 * shown (05 §12), and tells near(name) of each that has. */
export function listen({window, document, root, on}) {
    let press = null; // the row a finger rests on: {timer, x, y}
    let pressed = false; // the press opened a menu, and the click that ends it is no tap

    const named = element => {
        const found = element.closest?.(NAMED) ?? null;
        return found !== null && root.contains(found) ? found : null;
    };
    const ask = element => {
        if (element.hasAttribute("data-do")) {
            on.act(element.getAttribute("data-do"));
        } else {
            on.open(element.getAttribute("data-row"));
        }
    };
    const release = () => {
        window.clearTimeout(press?.timer);
        press = null;
    };

    root.addEventListener("click", event => {
        const element = named(event.target);
        if (pressed) {
            pressed = false;
        } else if (element !== null) {
            ask(element);
        }
    });

    // A long press on a row opens its menu. Seen only in Safari: that a finger resting on a row is told as
    // these events are, and that the system's own menu for a long press stays away (app.css).
    root.addEventListener("pointerdown", event => {
        release();
        pressed = false;
        on.touch();
        const row = named(event.target);
        // A slow click of a mouse opens the row: only a finger or a pen rests on it.
        if (row !== null && !row.hasAttribute("data-do") && event.pointerType !== "mouse") {
            const timer = window.setTimeout(() => {
                press = null;
                pressed = true;
                on.hold(row.getAttribute("data-row"));
            }, HOLD);
            press = {timer, x: event.clientX ?? 0, y: event.clientY ?? 0};
        }
    });
    root.addEventListener("pointermove", event => {
        if (press !== null && Math.hypot((event.clientX ?? 0) - press.x, (event.clientY ?? 0) - press.y) > STRAY) {
            release();
        }
    });
    root.addEventListener("pointerup", release);
    root.addEventListener("pointercancel", release);

    // What a control of a form holds now. A picker of files says which were chosen: `files` is the one place
    // the page reads what the system's picker gives.
    const told = event => {
        const control = event.target;
        if (!control.hasAttribute?.("data-field") || control.hasAttribute("data-do")) {
            return;
        }
        const n = Number(control.getAttribute("data-field"));
        if (control.getAttribute("type") !== "file") {
            on.field(n, control.value);
        } else if (event.type === "change") {
            on.files(n, [...control.files]);
        }
    };
    root.addEventListener("input", told);
    root.addEventListener("change", told);

    // The keys (07 §3). None is the page's with Command, Control or Option held, or while something is being
    // composed. A key the page takes is kept from Safari, and any other is Safari's.
    document.addEventListener("keydown", event => {
        if (event.defaultPrevented || event.metaKey || event.ctrlKey || event.altKey || event.isComposing) {
            return;
        }
        const target = event.target;
        const tag = target.tagName?.toLowerCase();
        const key = keyOf(event);
        if (key === "esc") {
            on.act("escape");
        } else if (CONTROLS.includes(tag)) {
            // Enter in a field that is typed into is the form's: it submits, or in the field that narrows a
            // long choice picks from the list first, which is for the page to tell.
            if (key === "enter" && tag === "input" && target.getAttribute("type") !== "file") {
                event.preventDefault();
                on.act(`enter:${target.getAttribute("data-field")}`);
            }
        } else if (key !== null && !(PRESSED.includes(tag) && (key === "enter" || key === " "))
                && on.key(key, event.repeat === true)) {
            event.preventDefault();
        }
    });
    window.addEventListener("popstate", event => on.history(event.state));
    window.addEventListener("resize", () => on.resize());
    document.addEventListener("visibilitychange", () => on.visible());

    const near = "IntersectionObserver" in window ? new window.IntersectionObserver(
        entries => entries.filter(entry => entry.isIntersecting)
            .forEach(entry => on.near(entry.target.getAttribute("data-do"))),
        {rootMargin: "100% 0px"}) : null;
    return () => {
        near?.disconnect();
        root.querySelectorAll(MORE).forEach(button => near?.observe(button));
    };
}
