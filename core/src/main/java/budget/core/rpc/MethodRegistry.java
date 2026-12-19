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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** UI methods by name. {@code system.hello} belongs to the dispatcher and cannot be registered. */
public final class MethodRegistry {
    private final Map<String, RpcMethod<?>> methods;

    public MethodRegistry(List<? extends RpcMethod<?>> list) {
        Map<String, RpcMethod<?>> byName = new LinkedHashMap<>();
        for (RpcMethod<?> m : list) {
            if (m.name().equals(JsonRpcDispatcher.HELLO)) {
                throw new IllegalArgumentException("method name " + JsonRpcDispatcher.HELLO + " is the dispatcher's");
            }
            if (byName.putIfAbsent(m.name(), m) != null) {
                throw new IllegalArgumentException("method name registered twice: " + m.name());
            }
        }
        methods = Collections.unmodifiableMap(byName);
    }

    public Optional<RpcMethod<?>> find(String name) {
        return Optional.ofNullable(methods.get(name));
    }

    /** The name of every method, in the order they were registered. */
    public Set<String> names() {
        return methods.keySet();
    }
}
