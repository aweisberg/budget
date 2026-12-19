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

package budget.core.ingest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects check results for one parse. Only checks that were passed or failed are reported: one an
 * earlier failure left nothing to look at is left out, never shown as passed. Only the first failure
 * of a check is kept.
 */
public final class CheckList {
    private final Map<String, Severity> declared = new LinkedHashMap<>();
    private final Map<String, Check> results = new LinkedHashMap<>();

    /** Declares the checks, which are reported in the order they are declared in. */
    public CheckList declare(Severity severity, String... ids) {
        for (String id : ids) {
            if (declared.putIfAbsent(id, severity) != null) {
                throw new IllegalArgumentException("check declared twice: " + id);
            }
        }
        return this;
    }

    public void pass(String id) {
        results.putIfAbsent(id, Check.pass(id, severity(id)));
    }

    public void fail(String id, String message, Integer lineNo) {
        Check previous = results.get(id);
        if (previous == null || previous.passed()) {
            results.put(id, Check.fail(id, severity(id), message, lineNo));
        }
    }

    public boolean failed(String id) {
        Check c = results.get(id);
        return c != null && !c.passed();
    }

    public boolean anyErrorFailed() {
        return results.values().stream().anyMatch(c -> !c.passed() && c.severity() == Severity.ERROR);
    }

    /** The evaluated checks, in declaration order. */
    public List<Check> list() {
        List<Check> out = new ArrayList<>();
        for (String id : declared.keySet()) {
            Check c = results.get(id);
            if (c != null) {
                out.add(c);
            }
        }
        return out;
    }

    private Severity severity(String id) {
        Severity s = declared.get(id);
        if (s == null) {
            throw new IllegalArgumentException("check not declared: " + id);
        }
        return s;
    }
}
