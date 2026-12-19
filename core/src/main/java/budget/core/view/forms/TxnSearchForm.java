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

package budget.core.view.forms;

import static budget.core.model.Words.word;

import budget.core.app.BrowseService.AccountChoice;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.classify.Category;
import budget.core.classify.Kind;
import budget.core.classify.NoCategory;
import budget.core.model.Money;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Form.Option;
import budget.core.view.screens.Labels;
import budget.core.view.screens.TransactionsScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code txn.search.form {screen, values}}: what to find among the transactions. Text, which the merchant as
 * shown, the bank's merchant text, the description, the category name or the note holds; an account; a
 * category or a reason to have none; a kind (03 §5.5); the amount without its sign, from one and to another,
 * either or both; the dates, which open on the period of the screen it is opened from, or all of them; and
 * whether hidden transactions show. The submit is the form's own call, which answers the list of what is
 * found, {@code screen.transactions}, in the order and with the merchant column of the screen.
 */
public final class TxnSearchForm {
    public static final String Q = "q";
    public static final String ACCOUNT = "account";
    public static final String CATEGORY = "category";
    public static final String KIND = "kind";
    public static final String AMOUNT_FROM = "amount_from";
    public static final String AMOUNT_TO = "amount_to";
    public static final String FROM = "from";
    public static final String TO = "to";
    public static final String ALL_DATES = "all_dates";
    public static final String HIDDEN = "hidden";
    public static final String BAD_AMOUNT = "Type an amount without a sign, such as 12.50 or 12.";
    public static final String WRONG_WAY = "This is less than the first amount.";

    private TxnSearchForm() {}

    /**
     * What is in the fields, the typed ones as typed. {@code category} is empty for any, a category's id, or
     * {@link TransactionsScreen#param} of a reason to have none; {@code kind} is empty for any or a kind's word.
     */
    public record Draft(String q, String account, String category, String kind, String amountFrom, String amountTo,
            String from, String to, boolean allDates, boolean hidden) {
        /** The form of a screen that shows {@code shown}. */
        public static Draft of(TxnQuery shown) {
            Kind kind = shown.search() == null ? null : shown.search().kind();
            return new Draft(shown.q() == null ? "" : shown.q(), shown.accountId() == null ? "" : shown.accountId(),
                    shown.noCategory() != null ? TransactionsScreen.param(shown.noCategory())
                            : shown.categoryId() == null ? "" : Long.toString(shown.categoryId()),
                    kind == null ? "" : word(kind),
                    shown.search() == null ? "" : decimal(shown.search().least()),
                    shown.search() == null ? "" : decimal(shown.search().most()),
                    shown.period().first().toString(), shown.period().last().toString(), false,
                    shown.withHidden());
        }

        private static String decimal(Long cents) {
            return cents == null ? "" : Money.toDecimal(cents);
        }
    }

    /** {@code categories} are those to offer, in order; {@code errors} are by field name. */
    public static Form build(Draft draft, Call submit, List<AccountChoice> accounts, List<Category> categories,
            Map<String, String> errors) {
        List<Option> account = new ArrayList<>();
        account.add(new Option("", "All accounts", null));
        accounts.forEach(a -> account.add(new Option(a.id(), a.name(), null)));
        List<Option> category = new ArrayList<>();
        category.add(new Option("", "Any", null));
        for (NoCategory why : NoCategory.values()) {
            category.add(new Option(TransactionsScreen.param(why), Labels.noCategory(why), null));
        }
        categories.forEach(c -> category.add(new Option(Long.toString(c.id()), c.name(), c.group())));
        List<Option> kind = new ArrayList<>();
        kind.add(new Option("", "Any", null));
        for (Kind k : Kind.values()) {
            kind.add(new Option(word(k), Labels.kind(k), null));
        }
        return new Form("Search transactions",
                List.of(Cell.of("Amounts are without a sign. All dates is from the first transaction to the last, "
                        + "whatever the two dates say.")),
                List.of(new Field(Q, "Text", Field.Type.TEXT, draft.q(), null, false, null),
                        new Field(ACCOUNT, "Account", Field.Type.CHOICE, draft.account(), account, false, null),
                        new Field(CATEGORY, "Category", Field.Type.CHOICE, draft.category(), category, false, null),
                        new Field(KIND, "Kind", Field.Type.CHOICE, draft.kind(), kind, false, null),
                        new Field(AMOUNT_FROM, "Amount from", Field.Type.MONEY, draft.amountFrom(), null, false,
                                errors.get(AMOUNT_FROM)),
                        new Field(AMOUNT_TO, "Amount to", Field.Type.MONEY, draft.amountTo(), null, false,
                                errors.get(AMOUNT_TO)),
                        new Field(FROM, "From date", Field.Type.DATE, draft.from(), null, false, errors.get(FROM)),
                        new Field(TO, "To date", Field.Type.DATE, draft.to(), null, false, errors.get(TO)),
                        new Field(ALL_DATES, "All dates", Field.Type.TOGGLE, draft.allDates(), null, false, null),
                        new Field(HIDDEN, "Show hidden", Field.Type.TOGGLE, draft.hidden(), null, false, null)),
                submit, "Search", false);
    }
}
