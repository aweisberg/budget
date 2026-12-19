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

import static budget.core.model.Words.word;

import java.util.Arrays;
import java.util.List;

/**
 * The part of a transaction a condition tests (03 §2.1): its description as the statement has it, the
 * merchant text of its source, or its account's id. Each is spelled as its name in lower case.
 */
public enum Field {
    DESCRIPTION, MERCHANT, ACCOUNT;

    private static final List<String> TEXT_OPERATORS =
            List.of("contains", "equals", "starts_with", "ends_with", "regex");

    public static Field parse(String tag) {
        return Arrays.stream(values()).filter(f -> f.tag().equals(tag)).findFirst()
                .orElseThrow(() -> new InvalidRule("There is no field “" + tag
                        + "”: a condition tests description, merchant or account."));
    }

    public String tag() {
        return word(this);
    }

    /** The operators this field takes, as JSON spells them. */
    public List<String> operators() {
        return this == ACCOUNT ? List.of("equals") : TEXT_OPERATORS;
    }

    /** Refuses an operator that does not exist, and one this field does not take. */
    public void requireOperator(String operator) {
        if (operators().contains(operator)) {
            return;
        }
        throw new InvalidRule((TEXT_OPERATORS.contains(operator)
                ? "The field " + tag() + " does not take “" + operator + "”."
                : "There is no operator “" + operator + "”.")
                + " The field " + tag() + " takes " + String.join(", ", operators()) + ".");
    }

    String text(TxnFacts facts) {
        return switch (this) {
            case DESCRIPTION -> facts.description();
            case MERCHANT -> facts.merchantHint();
            case ACCOUNT -> facts.accountId();
        };
    }
}
