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

// The files a form sends and the file a result brings (05 §4, §6): a name's last part, what is too much for one
// call, a file read into {name, data_b64}, and a download's bytes. The base64 is the language's own
// (Uint8Array.prototype.toBase64 and Uint8Array.fromBase64).

// A body over this is refused by the core with HTTP 413 (05 §2).
export const MAX_BODY = 32 * 1024 * 1024;
// What the request is beyond its files' data: the envelope, the client, and each file's name and punctuation.
const ROOM = 64 * 1024;
const MEGABYTE = 1024 * 1024;

/** The last part of a name that may be written as a path, as text and never as a path: what a file is sent
 * as, and what a download is saved as. */
export function baseName(name) {
    const last = String(name ?? "").split(/[\\/]/).at(-1).trim();
    return ["", ".", ".."].includes(last) ? "download" : last;
}

export function megabytes(size) {
    return `${(size / MEGABYTE).toFixed(1)} MB`;
}

/** Why these files cannot be sent in one call, from their sizes alone, or null when they can: base64 makes
 * four characters of every three bytes. */
export function refusal(files) {
    const sent = files.reduce((sum, file) => sum + 4 * Math.ceil(file.size / 3), 0);
    if (sent <= MAX_BODY - ROOM) {
        return null;
    }
    // What one call can carry of files, rounded down so that it never reads as the size it refuses.
    const room = `${(Math.floor((MAX_BODY - ROOM) * 3 / 4 / MEGABYTE * 10) / 10).toFixed(1)} MB`;
    const sizes = files.map(file => `${baseName(file.name)} (${megabytes(file.size)})`);
    if (files.length === 1) {
        return `${baseName(files[0].name)} is ${megabytes(files[0].size)}, and one call takes ${room} of files.`;
    }
    return `These files are ${megabytes(files.reduce((sum, file) => sum + file.size, 0))} together, and one call `
        + `takes ${room} of files. Choose fewer at a time: ${sizes.join(", ")}.`;
}

/** The files as a `file` or `files` field sends them. Throws an Error that names the file that could not be
 * read. */
export async function read(files) {
    const values = [];
    for (const file of files) {
        let buffer;
        try {
            buffer = await file.arrayBuffer();
        } catch (e) {
            throw new Error(`Cannot read ${baseName(file.name)}: ${e?.message ?? e}`);
        }
        values.push({name: baseName(file.name), data_b64: new Uint8Array(buffer).toBase64()});
    }
    return values;
}

/** The bytes of a download. Throws when its data is not base64. */
export function bytes(download) {
    return Uint8Array.fromBase64(String(download?.data_b64 ?? ""));
}
