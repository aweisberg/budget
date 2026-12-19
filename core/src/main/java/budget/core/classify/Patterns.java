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

package budget.core.classify;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * The patterns (03 §7): the uncategorised transactions of every account grouped by their key
 * ({@link MerchantKey}), so that the one rule suggested for a transaction catches its pattern.
 */
public final class Patterns {
    private Patterns() {}

    /** One uncategorised transaction; {@code amountCents} is of one of the {@code copies} that show. */
    public record Member(String key, LocalDate date, int copies, long amountCents, String accountId,
            String description) {}

    /**
     * {@code key} is that of the earliest member, as its description spells the name; none when the members
     * have no text. {@code members} are in date order, then by key.
     */
    public record Pattern(Optional<MerchantKey> key, List<Member> members) {
        public Pattern {
            members = List.copyOf(members);
        }

        /** How many transactions. */
        public int count() {
            return members.size();
        }

        public LocalDate first() {
            return members.getFirst().date();
        }

        public LocalDate last() {
            return members.getLast().date();
        }

        /** Over every copy that shows. */
        public long totalCents() {
            return members.stream().mapToLong(m -> m.amountCents() * m.copies()).sum();
        }

        /** The accounts the transactions are of. */
        public List<String> accountIds() {
            return members.stream().map(Member::accountId).distinct().toList();
        }

        /** The key's text, empty without one; it also orders patterns of the same total. */
        public String text() {
            return key.map(MerchantKey::key).orElse("");
        }
    }

    /**
     * How far the suggested rules reach past their own patterns: {@code keys} is how many patterns' rule
     * ({@link MerchantKey#condition}) also catches a transaction of another pattern, and {@code transactions}
     * how many of those it catches, over all of the rules.
     */
    public record Wider(int keys, int transactions) {}

    public static Wider wider(List<Pattern> patterns) {
        int keys = 0;
        int transactions = 0;
        for (Pattern p : patterns) {
            if (p.key().isEmpty()) {
                continue;
            }
            Predicate<TxnFacts> rule = p.key().get().condition().compile();
            int others = (int) patterns.stream().filter(other -> !other.text().equals(p.text()))
                    .flatMap(other -> other.members().stream())
                    .filter(m -> rule.test(new TxnFacts(m.description(), "", m.accountId(), m.amountCents())))
                    .count();
            keys += others > 0 ? 1 : 0;
            transactions += others;
        }
        return new Wider(keys, transactions);
    }

    /**
     * The patterns of the uncategorised transactions, the one that spent most first: by total, the lowest
     * first since money out is negative, then by key. Every transaction is in exactly one.
     */
    public static List<Pattern> of(Collection<Member> uncategorised, MerchantNormalizer normalizer) {
        Map<String, List<Member>> groups = new LinkedHashMap<>();
        Map<String, Optional<MerchantKey>> keys = new LinkedHashMap<>();
        for (Member m : uncategorised.stream()
                .sorted(Comparator.comparing(Member::date).thenComparing(Member::key)).toList()) {
            Optional<MerchantKey> key = MerchantKey.of(m.description(), normalizer);
            String text = key.map(MerchantKey::key).orElse("");
            groups.computeIfAbsent(text, k -> new ArrayList<>()).add(m);
            keys.putIfAbsent(text, key);
        }
        return groups.entrySet().stream().map(e -> new Pattern(keys.get(e.getKey()), e.getValue()))
                .sorted(Comparator.comparingLong(Pattern::totalCents).thenComparing(Pattern::text))
                .toList();
    }
}
