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

// Runs the page's tests under the system's JavaScriptCore shell (10 §6); scripts/lib/web.sh says how it is
// called. Prints the number of tests, and fails by an exception that the shell turns into its exit status.

import "./layout.test.js";
import "./controller.test.js";
import "./forms.test.js";
import "./keys.test.js";
import "./views.test.js";
import "./main.test.js";
import "./sources.test.js";
import {run} from "./runner.js";

const {ran, failed} = await run();
if (failed) {
    throw new Error(`${failed} of ${ran} tests failed`);
}
print(ran);
