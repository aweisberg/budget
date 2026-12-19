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

package budget.core.view.screens;

import static budget.core.view.screens.Labels.field;
import static budget.core.view.screens.Labels.right;

import budget.core.app.BrowseService.AccountList;
import budget.core.app.BrowseService.AccountSummary;
import budget.core.model.AccountType;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code screen.accounts}: every account with what the ledger holds for it and how fresh it is. An account that
 * is no longer configured is muted. Opening a row lists the account's transactions. Nothing is edited here:
 * accounts come from {@code core.yaml}.
 */
public final class AccountsScreen {
    public static final String METHOD = "screen.accounts";

    private final ZoneId zone;

    public AccountsScreen(ZoneId zone) {
        this.zone = zone;
    }

    public static String type(AccountType type) {
        return switch (type) {
            case CHECKING -> "Checking";
            case SAVINGS -> "Savings";
            case CREDIT_CARD -> "Credit card";
        };
    }

    /** {@code 1 file needs attention}, {@code 3 files need attention}. */
    static String needAttention(int files) {
        return ImportsScreen.files(files) + " " + Formatters.oneOrMany(files, "needs", "need") + " attention";
    }

    public Screen build(AccountList list, Instant now) {
        LocalDate today = LocalDate.ofInstant(now, zone);
        List<Row> rows = new ArrayList<>();
        for (AccountSummary a : list.accounts()) {
            Style dim = a.active() ? null : Style.MUTED;
            Instant last = a.lastImport();
            rows.add(Row.data(a.id(), HomeScreen.account(a.id()), List.of(
                    Cell.of(a.name() + (a.active() ? "" : " (inactive)"), dim),
                    Cell.of(type(a.type()), dim),
                    Cell.of(Formatters.number(a.transactions()), dim),
                    last == null ? Cell.of("Never", Style.MUTED)
                            : Cell.of(Formatters.age(LocalDate.ofInstant(last, zone), today), dim),
                    a.attention() == 0 ? Cell.of("") : Cell.of(needAttention(a.attention()), Style.WARN),
                    a.first() == null ? Cell.of("No transactions", Style.MUTED)
                            : Cell.of(Formatters.dateRange(a.first(), a.last()), dim),
                    last == null ? Labels.none() : Cell.of(Labels.time(last, zone), dim),
                    Cell.of(a.formatId(), dim))));
        }
        List<Block> blocks = new ArrayList<>();
        blocks.add(new ListBlock(List.of(
                field("account", "Account", Role.TITLE, 1),
                field("type", "Type", Role.META, 5),
                right("transactions", "Transactions", Role.VALUE, 2),
                field("imported", "Imported", Role.STATUS, 4),
                field("attention", "Files", Role.SUBTITLE, 3),
                field("dates", "Dates", Role.META, 6),
                field("last_import", "Last import", Role.META, 7),
                field("format", "Format", Role.META, 8)),
                rows, ListBlock.Select.ROW, "No accounts are configured."));
        List<Cell> notes = new ArrayList<>();
        if (list.unassigned() > 0) {
            notes.add(Cell.of(needAttention(list.unassigned()) + " and "
                    + Formatters.oneOrMany(list.unassigned(), "belongs to no account. Imports lists it.",
                            "belong to no account. Imports lists them."), Style.WARN));
        }
        notes.add(Cell.of("Accounts are set in core.yaml on the machine that runs the core.", Style.MUTED));
        blocks.add(new Text(notes));
        List<Action> actions = List.of(
                TransactionsScreen.ofRow("Transactions"),
                Labels.imports());
        long inactive = list.accounts().stream().filter(a -> !a.active()).count();
        int n = list.accounts().size();
        String status = Formatters.counted(n, "account", "accounts")
                + (inactive == 0 ? "" : ", " + Formatters.number(inactive) + " inactive");
        return new Screen(Call.of(METHOD), "Accounts", null, blocks, actions, status);
    }
}
