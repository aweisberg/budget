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

package budget.core.view;

import java.util.Map;

/** A method and the params the core wrote for it (05 §5). */
public record Call(String method, Map<String, Object> params) {
    public Call {
        Need.present(method, "call method");
        params = Need.object(params, "call params");
    }

    public static Call of(String method) {
        return new Call(method, Map.of());
    }

    public static Call of(String method, Map<String, Object> params) {
        return new Call(method, params);
    }

    /** A call whose screen takes the place of the one it is made from. */
    public static Call replacing(String method, Map<String, Object> params) {
        return new Call(method, CallNav.said(params, CallNav.REPLACE));
    }
}
