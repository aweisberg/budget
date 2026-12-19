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

// The project's own test runner for the system's JavaScriptCore shell: tests register themselves as their
// modules load, and all.js runs them.

const tests = [];

export function test(name, body) {
    tests.push({name, body});
}

/** A value as text, the same for values that are equal: keys in order, a Set as its sorted members. */
export function show(value) {
    return JSON.stringify(value === undefined ? "<undefined>" : value, (_, v) => {
        if (v instanceof Set) {
            return [...v].sort();
        }
        if (v !== null && typeof v === "object" && !Array.isArray(v)) {
            return Object.fromEntries(Object.keys(v).sort().map(key => [key, v[key]]));
        }
        return v;
    }, 1);
}

export function equal(actual, expected, note = "") {
    const [a, e] = [show(actual), show(expected)];
    if (a !== e) {
        throw new Error(`${note && note + ": "}expected ${e}\nbut got ${a}`);
    }
}

export function ok(value, note = "expected something true") {
    if (!value) {
        throw new Error(typeof note === "function" ? note() : note);
    }
}

/** Runs every test; prints what failed and gives how many tests ran and how many failed. */
export async function run() {
    let failed = 0;
    for (const {name, body} of tests) {
        try {
            await body();
        } catch (e) {
            failed += 1;
            print(`FAILED ${name}\n${e instanceof Error ? `${e.message}\n${e.stack}` : e}\n`);
        }
    }
    return {ran: tests.length, failed};
}
