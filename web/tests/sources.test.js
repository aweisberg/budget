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

// What the page's files must never say, and what the page names (10 §3, §4).

import {equal, ok, test} from "./runner.js";
import {SOURCES, read} from "./support.js";

const PAGE = "index.html";
// Put together here, so that this file does not say them.
const MARKUP = ["inner" + "HTML", "outer" + "HTML", "insertAdjacent" + "HTML", "document" + ".write", "ev" + "al"];

test("no file of the page says a way to turn text into markup or into code", () => {
    ok(SOURCES.length > 12 && SOURCES.includes("tests/sources.test.js"), `only ${SOURCES}`);
    const found = SOURCES.flatMap(file => MARKUP.filter(
        word => new RegExp(`(^|[^A-Za-z0-9_])${word.replace(".", "\\.")}([^A-Za-z0-9_]|$)`).test(read(`web/${file}`)))
        .map(word => `${file}: ${word}`));
    equal(found, []);
});

test("the page has no script or style of its own, and names only files that are beside it", () => {
    const page = read(`web/${PAGE}`);
    const tags = page.match(/<[a-z][^>]*>/g);
    equal(tags.filter(tag => /^<style|\sstyle\s*=|\son[a-z]+\s*=|^<script(?![^>]*\ssrc=)|javascript:/i.test(tag)), []);
    ok(!/<script[^>]*>[^<]/.test(page), "a script with text in it");
    const named = tags.flatMap(tag => [...tag.matchAll(/\s(?:src|href)="([^"]*)"/g)].map(found => found[1]));
    equal(named.filter(url => !url.startsWith("/web/")), []);
    const files = SOURCES.filter(file => !file.startsWith("tests/") && file !== PAGE).map(file => `/web/${file}`);
    equal(named.filter(url => !url.endsWith(".png")).filter(url => !files.includes(url)), []);
    ok(named.includes("/web/main.js") && named.includes("/web/app.css"));
});

test("a module of the page imports only modules of the page, by a path beside it", () => {
    const modules = SOURCES.filter(file => file.endsWith(".js") && !file.startsWith("tests/"));
    equal(modules.length, 10);
    for (const file of modules) {
        const source = read(`web/${file}`);
        const imported = [...source.matchAll(/^import\s[^"']*["']([^"']+)["']/gm)].map(found => found[1]);
        equal(imported.filter(path => !modules.includes(path.replace(/^\.\//, ""))), [], file);
        ok(!/\bimport\s*\(/.test(source), `${file} imports while it runs`);
    }
});
