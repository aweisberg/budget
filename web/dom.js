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

// Turns the tree of views.js into elements and keeps them in step with it. The only code that touches the
// document. An element is made only of a tag listed here, an attribute is set only under a name listed here,
// and every string becomes a text node: nothing the core sent is ever parsed as markup (10 §4).

export const TAGS = new Set(["div", "header", "main", "footer", "nav", "section", "h1", "h2", "h3", "p", "span",
                             "button", "table", "thead", "tbody", "tfoot", "tr", "th", "td", "dl", "dt", "dd",
                             "progress", "label", "input", "select", "option", "kbd"]);
export const ATTRIBUTES = new Set([
    "class", "type", "role", "title", "scope", "colspan", "tabindex", "max", "value", "placeholder", "inputmode",
    "autocomplete", "autocapitalize", "autocorrect", "multiple", "selected", "disabled", "inert",
    "aria-label", "aria-hidden", "aria-busy", "aria-modal", "aria-checked", "aria-selected", "aria-expanded",
    "aria-invalid", "aria-required", "aria-current", "aria-sort", "data-do", "data-row", "data-field", "data-key"]);
// An element whose node says another key than the node it was drawn from is made anew, with what is in it: the
// controls of a form the core has answered must not keep what was typed into those of the form before.
const KEY = "data-key";
// The height of a row where none can be measured, which is also how far a key scrolls the window that moves a
// row at a time and has no row to go to, in CSS pixels.
const ROW = 40;
// How many rows' height the lines that stay in view take of a window: the title, a list's header, its total.
const PINNED = 4;
// What the document's root element says while a sheet is drawn, which is what app.css stops the window
// scrolling by; and what a sheet is known by in what is drawn.
export const SHEET = "data-sheet";
const SHEETS = "[aria-modal]";
// What the box of a table says while the table is wider than it, which is what app.css lets the box scroll
// sideways by.
export const WIDE = "data-wide";

function create(document, node) {
    if (typeof node === "string") {
        return document.createTextNode(node);
    }
    if (!TAGS.has(node.tag)) {
        throw new Error(`the page does not make an element of the tag ${node.tag}`);
    }
    const element = document.createElement(node.tag);
    setAttributes(element, {}, node.attrs);
    for (const child of node.children) {
        element.appendChild(create(document, child));
    }
    return element;
}

function setAttributes(element, was, now) {
    for (const name of Object.keys(was)) {
        if (!(name in now)) {
            element.removeAttribute(name);
        }
    }
    for (const [name, value] of Object.entries(now)) {
        if (!ATTRIBUTES.has(name)) {
            throw new Error(`the page does not set the attribute ${name}`);
        }
        if (was[name] !== value) {
            element.setAttribute(name, value);
        }
    }
}

/** Makes the children of `parent`, which were drawn from `was`, those of `now`: what is alike stays, so that
 * the focus, and the place the window is scrolled to, survive a new drawing of the same screen. */
function step(document, parent, was, now) {
    const elements = [...parent.childNodes];
    now.forEach((node, i) => {
        const [old, element] = [was[i], elements[i]];
        if (element === undefined) {
            parent.appendChild(create(document, node));
        } else if (typeof node === "string" || typeof old === "string" || old.tag !== node.tag
                || old.attrs[KEY] !== node.attrs[KEY]) {
            if (node !== old) {
                parent.replaceChild(create(document, node), element);
            }
        } else {
            setAttributes(element, old.attrs, node.attrs);
            step(document, element, old.children, node.children);
        }
    });
    for (const element of elements.slice(now.length)) {
        parent.removeChild(element);
    }
}

/** Brings the first element under `root` that one of the selectors names into view, and gives it the focus
 * without a second scroll. The window stays where it is: what is brought into view lies on a sheet, and by the
 * standard every box around it is scrolled for it, the window too. Seen only in Safari: that the sheet scrolls
 * to it, and that a phone leaves its keyboard down for a focus the user did not ask for with a tap. */
export function reveal(window, root, ...selectors) {
    for (const selector of selectors) {
        const element = root.querySelector(selector);
        if (element !== null) {
            const at = window.scrollY;
            element.scrollIntoView({block: "center"});
            if (window.scrollY !== at) {
                window.scrollTo(0, at);
            }
            element.focus({preventScroll: true});
            return;
        }
    }
}

/** Brings the row the cursor is on into view, where it is not. Seen only in Safari: that the row stops clear
 * of the lines that stay in view, by the margins app.css gives it. */
export function keep(root) {
    root.querySelector("[aria-current]")?.scrollIntoView({block: "nearest"});
}

/** How many rows a page is to a key that moves by one: those of a window's height, less the lines that stay in
 * view. Seen only in Safari: how high a row is. */
export function pageRows(window, root) {
    const height = root.querySelector("[data-row]")?.offsetHeight || ROW;
    return Math.max(1, Math.floor(window.innerHeight / height) - PINNED);
}

/** Scrolls the window for a key that has no row to take the cursor to (07 §3): by rows, by pages of nine
 * tenths of the window's height, or to an end for rows without number. */
export function scroll(window, document, rows, pages) {
    if (Number.isFinite(rows)) {
        window.scrollBy(0, rows * ROW + pages * Math.round(window.innerHeight * 0.9));
    } else {
        window.scrollTo(0, rows < 0 ? 0 : document.documentElement.scrollHeight);
    }
}

/** Hands a file to the browser as a download under this name (10 §5): a link to the bytes, followed once.
 * Seen only in Safari: that it offers to save the file, under this name, from a link that is not in the page;
 * the link is let go of a minute later, when the browser has what it points to. */
export function save(window, document, name, type, bytes) {
    const url = window.URL.createObjectURL(new window.Blob([bytes], {type}));
    const link = document.createElement("a");
    link.setAttribute("href", url);
    link.setAttribute("download", name);
    link.click();
    window.setTimeout(() => window.URL.revokeObjectURL(url), 60000);
}

/** Says of each table whether it is wider than its box, which is the section views.js draws it in. A table
 * is as wide as its box unless the columns that are shown whole need more (app.css); its box then scrolls
 * sideways, and the window does not. Seen only in Safari: how wide a table is. */
function fit(root) {
    const wide = new Set([...root.querySelectorAll("table")].map(table => [table, table.parentNode])
        .filter(([table, box]) => table.offsetWidth > box.clientWidth).map(([, box]) => box));
    // An element that was such a box is drawn as something else by now.
    root.querySelectorAll(`[${WIDE}]`).forEach(box => wide.has(box) || box.removeAttribute(WIDE));
    wide.forEach(box => box.hasAttribute(WIDE) || box.setAttribute(WIDE, "table"));
}

/** A function that draws a tree into `root`, which nothing else writes to. After each drawing the document's
 * root element says whether a sheet is drawn, from what is in the document then: what it says cannot outlive
 * the sheet, as a style that looks for the sheet could where a browser is late to look again. */
export function drawer(document, root) {
    let shown = [];
    root.replaceChildren();
    return tree => {
        step(document, root, shown, [tree]);
        shown = [tree];
        fit(root);
        const html = document.documentElement;
        const sheet = root.querySelector(SHEETS) !== null;
        if (sheet && !html.hasAttribute(SHEET)) {
            html.setAttribute(SHEET, "open");
        } else if (!sheet && html.hasAttribute(SHEET)) {
            html.removeAttribute(SHEET);
        }
    };
}
