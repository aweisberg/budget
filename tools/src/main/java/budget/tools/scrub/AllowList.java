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

package budget.tools.scrub;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Letter runs kept as they are: the listed tokens, compared ignoring case, and any run of upper-case
 * {@code X}.
 */
public final class AllowList {
    static final String RESOURCE = "/scrub/allow-list.txt";

    private final Set<String> lowerTokens;

    private AllowList(Set<String> tokens) {
        Set<String> lower = new HashSet<>();
        for (String t : tokens) {
            lower.add(t.toLowerCase(Locale.ROOT));
        }
        this.lowerTokens = Set.copyOf(lower);
    }

    /** The list shipped in {@value #RESOURCE}. */
    public static AllowList standard() {
        try (InputStream in = AllowList.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("allow-list resource missing");
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("allow-list resource unreadable", e);
        }
    }

    /** One token per line, LF line ends; every line a single letter run; no blanks or repeats, ignoring case. */
    static AllowList parse(String text) {
        Set<String> tokens = new HashSet<>();
        String[] lines = text.split("\n", -1);
        int n = text.endsWith("\n") ? lines.length - 1 : lines.length;
        for (int i = 0; i < n; i++) {
            String line = lines[i];
            var runs = Runs.split(line);
            if (runs.size() != 1 || runs.get(0).kind() != Runs.Kind.LETTERS) {
                throw new IllegalStateException("allow-list line " + (i + 1) + " is not a single letter run");
            }
            if (!tokens.add(line.toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException("allow-list line " + (i + 1) + " repeats an earlier line");
            }
        }
        return new AllowList(tokens);
    }

    public static AllowList of(Collection<String> tokens) {
        return new AllowList(Set.copyOf(tokens));
    }

    public boolean contains(String run) {
        return lowerTokens.contains(run.toLowerCase(Locale.ROOT)) || allX(run);
    }

    /** For the leak check, which compares ignoring case. */
    boolean containsIgnoringCase(String run) {
        String lower = run.toLowerCase(Locale.ROOT);
        return lowerTokens.contains(lower) || allX(lower.toUpperCase(Locale.ROOT));
    }

    Set<String> lowerTokens() {
        return lowerTokens;
    }

    private static boolean allX(String run) {
        return !run.isEmpty() && run.chars().allMatch(c -> c == 'X');
    }
}
