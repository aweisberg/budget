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

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The category that the structure of a statement line says a pattern is (03 §7), by the name the default
 * categories give it. The word lists are the public vocabulary of banks and of the ACH network, and they are
 * all here: no name of an employer, a bank or a broker is known to the core. What decides is a transaction's
 * description, and for an ACH row the type in it; a pattern is what all of its transactions are.
 *
 * <p>Money that comes in is in no pattern (03 §5.5), so nothing here is about pay, interest or a tax refund:
 * what is left to name is money out that is not ordinary spending.
 */
public final class StructuralCategory {
    public static final String TAXES = "Taxes";
    public static final String TRANSFERS = "Account Transfers";

    /** The US Treasury's name on a statement, and the ACH type of a tax payment. */
    public static final String TREASURY = "IRS";
    public static final List<String> TAX_TYPES = List.of("USATAXPYMT");
    public static final List<String> TRANSFER_WORDS = List.of("TRANSFER", "XFER", "ACH TRNSFR");
    /** What a bank charges for a transfer is not one. */
    public static final List<String> FEE_WORDS = List.of("FEE");
    /** What Bank of America writes the detail of an ACH row after, the type first, and its id after. */
    private static final String ACH_DETAIL = " DES:";
    private static final String ACH_ID = " ID:";

    private StructuralCategory() {}

    /** The category every transaction of the pattern is by its structure; empty when they are not all one. */
    public static Optional<String> of(Patterns.Pattern pattern) {
        List<Optional<String>> each = pattern.members().stream().map(m -> of(m.description())).distinct().toList();
        return each.size() == 1 ? each.getFirst() : Optional.empty();
    }

    /**
     * Tested in this order: a tax payment to the Treasury; a transfer, but not the fee for one. Empty when
     * the structure says nothing. The text is the description before its ACH detail, and the type what the
     * detail has between {@code DES:} and {@code ID:}.
     */
    public static Optional<String> of(String description) {
        int detail = description.indexOf(ACH_DETAIL);
        String text = detail < 0 ? description : description.substring(0, detail);
        String type = "";
        if (detail >= 0) {
            int from = detail + ACH_DETAIL.length();
            int id = description.indexOf(ACH_ID, from);
            type = description.substring(from, id < 0 ? description.length() : id);
        }
        String all = text + " " + type;
        if (has(text, List.of(TREASURY)) && has(type, TAX_TYPES)) {
            return Optional.of(TAXES);
        }
        return has(all, TRANSFER_WORDS) && !has(all, FEE_WORDS) ? Optional.of(TRANSFERS) : Optional.empty();
    }

    /** Whether one of the words is in the text as a word of its own, ignoring case. */
    static boolean has(String text, List<String> words) {
        return Pattern.compile("\\b(?:" + words.stream().map(Pattern::quote).collect(Collectors.joining("|"))
                + ")\\b", Pattern.CASE_INSENSITIVE).matcher(text).find();
    }
}
