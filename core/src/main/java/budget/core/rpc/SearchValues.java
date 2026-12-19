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

import static budget.core.rpc.UiMethods.text;

import budget.core.app.BrowseService.Search;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.budget.Period;
import budget.core.classify.Kind;
import budget.core.classify.NoCategory;
import budget.core.model.Money;
import budget.core.view.forms.RangeForm;
import budget.core.view.forms.TxnSearchForm;
import budget.core.view.forms.TxnSearchForm.Draft;
import budget.core.view.screens.TransactionsScreen;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.stream.Stream;

/**
 * What the search form submits, the typed fields as they were typed. {@code category} is empty for any,
 * {@link TransactionsScreen#param} of a reason to have none, or a category id; {@code kind} is empty for any or
 * the word of a kind (03 §5.5).
 */
public record SearchValues(String q, String account, String category, String kind, String amountFrom,
        String amountTo, String from, String to, Boolean allDates, Boolean hidden) {
    public SearchValues {
        q = text(q);
        account = text(account);
        category = text(category);
        kind = text(kind);
        amountFrom = text(amountFrom);
        amountTo = text(amountTo);
        from = text(from);
        to = text(to);
        if (!category.isEmpty() && reason(category) == null) {
            Long.parseLong(category);
        }
        if (!kind.isEmpty()) {
            UiMethods.named(Kind.values(), kind);
        }
    }

    private static NoCategory reason(String category) {
        return Stream.of(NoCategory.values()).filter(why -> TransactionsScreen.param(why).equals(category))
                .findFirst().orElse(null);
    }

    Draft draft() {
        return new Draft(q, account, category, kind, amountFrom, amountTo, from, to, Boolean.TRUE.equals(allDates),
                Boolean.TRUE.equals(hidden));
    }

    /**
     * The list the values ask for, in the order and with the merchant column of {@code shown}, the screen the
     * form was opened from; null, with what is wrong by field in {@code errors}, when an amount or a date
     * cannot be read or a pair of them is the wrong way round. With all dates the period is what
     * {@code everything} answers for the account and whether hidden ones show, from the first transaction to
     * the last, and neither date is read; without any transaction it is the period of {@code shown}. Values
     * that narrow by nothing ask for the period as any list shows it, which is no search.
     */
    TxnQuery found(TxnQuery shown, BiFunction<String, Boolean, Optional<Period>> everything,
            Map<String, String> errors) {
        Long least = cents(amountFrom, TxnSearchForm.AMOUNT_FROM, errors);
        Long most = cents(amountTo, TxnSearchForm.AMOUNT_TO, errors);
        if (least != null && most != null && most < least) {
            errors.put(TxnSearchForm.AMOUNT_TO, TxnSearchForm.WRONG_WAY);
        }
        String accountId = account.isEmpty() ? null : account;
        boolean withHidden = Boolean.TRUE.equals(hidden);
        Period period;
        if (Boolean.TRUE.equals(allDates)) {
            period = everything.apply(accountId, withHidden).orElse(shown.period());
        } else {
            LocalDate first = RangeValues.date(from, TxnSearchForm.FROM, errors);
            LocalDate last = RangeValues.date(to, TxnSearchForm.TO, errors);
            if (first != null && last != null && last.isBefore(first)) {
                errors.put(TxnSearchForm.TO, RangeForm.WRONG_WAY);
            }
            period = errors.containsKey(TxnSearchForm.FROM) || errors.containsKey(TxnSearchForm.TO) ? null
                    : new Period(first, last);
        }
        if (!errors.isEmpty()) {
            return null;
        }
        NoCategory noCategory = reason(category);
        TxnQuery found = new TxnQuery(period, accountId,
                category.isEmpty() || noCategory != null ? null : Long.valueOf(category), noCategory, withHidden,
                q.isEmpty() ? null : q, shown.sort(), shown.reversed(), shown.statementText(),
                new Search(kind.isEmpty() ? null : UiMethods.named(Kind.values(), kind), least, most));
        return found.narrowed() ? found : found.cleared();
    }

    /** The amount typed, in cents; null when none is typed, and with the field's error when it is no amount. */
    private static Long cents(String typed, String field, Map<String, String> errors) {
        if (typed.isEmpty()) {
            return null;
        }
        try {
            long cents = Money.parseTyped(typed);
            if (cents >= 0) {
                return cents;
            }
        } catch (IllegalArgumentException e) {
            // said beside the field, as an amount with a sign is
        }
        errors.put(field, TxnSearchForm.BAD_AMOUNT);
        return null;
    }
}
