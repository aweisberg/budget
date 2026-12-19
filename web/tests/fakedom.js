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

// As much of a window and its document as dom.js, input.js and main.js use, so that the three are tested without
// a browser. What only Safari shows is the user's to check at the gate (10 §6).

class Target {
    listeners = {};

    addEventListener(type, listener) {
        (this.listeners[type] ??= []).push(listener);
    }

    /** Tells the listeners of this target, and for an element those of what it is in, as an event bubbles. */
    dispatch(type, extra = {}) {
        const event = {type, target: this, defaultPrevented: false, ...extra,
                       preventDefault() { event.defaultPrevented = true; }};
        for (let at = this; at; at = at.parentNode ?? at.ownerDocument) {
            (at.listeners[type] ?? []).forEach(listener => listener(event));
        }
        return event;
    }
}

class Text {
    parentNode = null;

    constructor(data) {
        this.textContent = data;
    }
}

/** A selector as input.js and dom.js write them: `[name]`, `[name^="start"]` or a tag, and several with
 * commas between. */
function matcher(selector) {
    const tests = selector.split(",").map(one => {
        const [, tag, name, start] = /^(?:([a-z]+)|\[([a-z-]+)(?:\^="([^"]*)")?\])$/.exec(one.trim());
        return element => (tag ? element.tagName === tag
            : element.hasAttribute(name) && element.getAttribute(name).startsWith(start ?? ""));
    });
    return element => tests.some(test => test(element));
}

class Element extends Target {
    parentNode = null;
    childNodes = [];
    attributes = new Map();
    offsetHeight = 40; // every element is as high as a row
    typed = null; // what the user put into a control, which then no longer shows its attribute
    files = []; // what the system's picker gave a control for files

    constructor(tagName, ownerDocument) {
        super();
        this.tagName = tagName;
        this.ownerDocument = ownerDocument;
    }

    setAttribute(name, value) {
        this.attributes.set(name, String(value));
        this.ownerDocument.changes.push(`${name}=${value}`);
    }

    removeAttribute(name) {
        this.attributes.delete(name);
        this.ownerDocument.changes.push(`no ${name}`);
    }

    getAttribute(name) {
        return this.attributes.get(name) ?? null;
    }

    hasAttribute(name) {
        return this.attributes.has(name);
    }

    appendChild(child) {
        child.parentNode = this;
        this.childNodes.push(child);
        this.ownerDocument.changes.push("child");
        return child;
    }

    replaceChild(child, old) {
        child.parentNode = this;
        old.parentNode = null;
        this.childNodes[this.childNodes.indexOf(old)] = child;
        this.ownerDocument.changes.push("child");
    }

    removeChild(old) {
        old.parentNode = null;
        this.childNodes.splice(this.childNodes.indexOf(old), 1);
        this.ownerDocument.changes.push("no child");
    }

    replaceChildren(...children) {
        [...this.childNodes].forEach(child => this.removeChild(child));
        children.forEach(child => this.appendChild(child));
    }

    contains(other) {
        return other === this || (other?.parentNode ? this.contains(other.parentNode) : false);
    }

    closest(selector) {
        const matches = matcher(selector);
        let at = this;
        while (at instanceof Element && !matches(at)) {
            at = at.parentNode;
        }
        return at instanceof Element ? at : null;
    }

    querySelector(selector) {
        return this.querySelectorAll(selector)[0] ?? null;
    }

    querySelectorAll(selector) {
        const matches = matcher(selector);
        const under = element => element.childNodes.filter(child => child instanceof Element)
            .flatMap(child => [...(matches(child) ? [child] : []), ...under(child)]);
        return under(this);
    }

    get textContent() {
        return this.childNodes.map(child => child.textContent).join("");
    }

    /** What a control holds: what was put into it, and until then what its attribute says. */
    get value() {
        return this.typed ?? this.getAttribute("value") ?? "";
    }

    /** The user puts this into the control: typed, picked from a calendar or chosen in a menu. */
    type(value) {
        this.typed = String(value);
        this.dispatch("input");
    }

    /** The user chooses these files in the system's picker. */
    choose(...files) {
        this.files = files;
        this.dispatch("input");
        this.dispatch("change");
    }

    /** By the standard the window is scrolled too for what is brought into view: here by the document's
     * `drift`, which a test sets. */
    scrollIntoView() {
        this.ownerDocument.revealed.push(this);
        this.ownerDocument.defaultView.scrollY += this.ownerDocument.drift;
    }

    focus() {
        this.ownerDocument.activeElement = this;
    }

    /** A link that says `download` hands its file to the browser; anything else is tapped. */
    click() {
        if (this.tagName === "a" && this.hasAttribute("download")) {
            this.ownerDocument.downloads.push({name: this.getAttribute("download"), url: this.getAttribute("href")});
        } else {
            this.dispatch("click");
        }
    }
}

class History {
    entries = [null];
    at = 0;

    constructor(window) {
        this.window = window;
    }

    get state() {
        return this.entries[this.at];
    }

    get length() {
        return this.entries.length;
    }

    pushState(state) {
        this.entries.splice(this.at + 1, Infinity, state);
        this.at += 1;
    }

    replaceState(state) {
        this.entries[this.at] = state;
    }

    /** As in a browser, the entry changes and `popstate` is told after what is running now. */
    go(by) {
        this.at = Math.max(0, Math.min(this.entries.length - 1, this.at + by));
        return Promise.resolve().then(() => this.window.dispatch("popstate", {state: this.state}));
    }

    back() {
        return this.go(-1);
    }
}

export class Window extends Target {
    innerHeight = 800;
    scrollY = 0;
    timers = [];
    observed = [];
    made = [];

    constructor(innerWidth = 800) {
        super();
        const window = this;
        this.innerWidth = innerWidth;
        this.history = new History(this);
        this.document = Object.assign(new Target(), {
            hidden: false,
            changes: [], // every change made to an element of the document, in order
            revealed: [], // the elements scrolled into view, in order
            drift: 0, // how far the window moves with each of them
            defaultView: window,
            downloads: [], // the files handed to the browser, as {name, url}
            activeElement: null,
            root: new Element("div", null),
            getElementById: id => (id === "app" ? window.document.root : null),
            createTextNode: data => new Text(data),
            createElement(tag) {
                window.made.push(tag);
                return new Element(tag, window.document);
            },
        });
        this.document.root.ownerDocument = this.document;
        // The root element, which the page's own is not under. 5000 pixels is how high the whole page is.
        this.document.documentElement = Object.assign(new Element("html", this.document), {scrollHeight: 5000});
        this.blobs = [];
        this.revoked = [];
        this.Blob = class {
            constructor(parts, {type}) {
                Object.assign(this, {parts, type});
            }
        };
        this.URL = {
            createObjectURL: blob => `blob:${window.blobs.push(blob)}`,
            revokeObjectURL: url => window.revoked.push(url),
        };
        this.IntersectionObserver = class {
            constructor(seen) {
                window.near = element => seen([{isIntersecting: true, target: element}]);
            }

            observe(element) {
                window.observed.push(element);
            }

            disconnect() {
                window.observed = [];
            }
        };
    }

    scrollTo(x, y) {
        this.scrollY = y;
    }

    scrollBy(x, y) {
        this.scrollY = Math.max(0, this.scrollY + y);
    }

    setTimeout(run, after) {
        this.timers.push({run, after});
        return this.timers.at(-1);
    }

    clearTimeout(timer) {
        this.timers = this.timers.filter(one => one !== timer);
    }

    /** Lets the one timer that waits run, as when its time has come. */
    tick() {
        const [timer] = this.timers.splice(0, 1);
        timer.run();
    }

    resize(innerWidth) {
        this.innerWidth = innerWidth;
        this.dispatch("resize");
    }

    /** The elements under the root that have this attribute, or this attribute starting so. */
    all(selector) {
        return this.document.root.querySelectorAll(selector);
    }

    text() {
        return this.document.root.textContent;
    }
}
