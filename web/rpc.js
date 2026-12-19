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

// call(method, params): one request to /rpc of the origin the page came from (05 §2). The only code that touches
// the network. The browser adds the client certificate; nothing here knows of it.

/** A JSON-RPC error answer. For code -32000 the message is fit to show the user. */
export class RpcError extends Error {
    constructor(code, message) {
        super(message);
        this.code = code;
    }
}

/** Anything else that went wrong between the page and the core. */
export class TransportError extends Error {}

const PATH = "/rpc";
let sent = 0;

export async function call(method, params) {
    const id = ++sent;
    let response;
    try {
        response = await fetch(PATH, {
            method: "POST",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify({jsonrpc: "2.0", id, method, params}),
            credentials: "same-origin",
            cache: "no-store",
            redirect: "error",
            referrerPolicy: "no-referrer",
        });
    } catch (e) {
        throw new TransportError(`could not reach the core for ${method}: ${e.message}`);
    }
    if (!response.ok) {
        throw new TransportError(`the core answered HTTP ${response.status} to ${method}`);
    }
    let answer;
    try {
        answer = await response.json();
    } catch (e) {
        answer = null;
    }
    return result(answer, id, method);
}

/** The result of a JSON-RPC answer to the request of this id, or its error thrown. */
export function result(answer, id, method) {
    if (answer !== null && typeof answer === "object" && answer.id === id) {
        if ("result" in answer) {
            return answer.result;
        }
        const error = answer.error;
        if (error !== null && typeof error === "object" && Number.isInteger(error.code)
                && typeof error.message === "string") {
            throw new RpcError(error.code, error.message);
        }
    }
    throw new TransportError(`the core answered ${method} with something that is not a JSON-RPC answer`);
}
