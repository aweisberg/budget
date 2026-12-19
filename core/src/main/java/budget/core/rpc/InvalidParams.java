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

package budget.core.rpc;

/** Params that bind to their record and still cannot be what the method takes; {@code what} names the param. */
final class InvalidParams extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String what;

    InvalidParams(String what) {
        super(what);
        this.what = what;
    }

    String what() {
        return what;
    }
}
