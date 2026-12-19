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

import budget.core.view.ClientContext;
import budget.core.view.UiResult;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * A UI method: its name, its params record and the call. The dispatcher binds {@code params} to the record,
 * ignoring fields the record does not name, and passes {@code client} separately.
 */
public interface RpcMethod<P extends Record> {
    String name();

    Class<P> paramsType();

    UiResult call(P params, ClientContext client);

    /** A method whose answer does not depend on the client. */
    static <P extends Record> RpcMethod<P> of(String name, Class<P> type, Function<P, UiResult> body) {
        return of(name, type, (params, client) -> body.apply(params));
    }

    /** A method that sends more or less by the client's size. */
    static <P extends Record> RpcMethod<P> of(String name, Class<P> type,
            BiFunction<P, ClientContext, UiResult> body) {
        return new RpcMethod<>() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Class<P> paramsType() {
                return type;
            }

            @Override
            public UiResult call(P params, ClientContext client) {
                return body.apply(params, client);
            }
        };
    }
}
