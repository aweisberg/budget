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

package budget.core.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.model.ChangeKind;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the schema itself refuses, whatever the code over it writes: the words a column takes, what a card
 * payment and money in may not have, the months of a spread, and a reference to a row that is not there. That
 * the log refuses every update and delete is in {@link LogIsAppendOnlyTest}.
 */
class SchemaTest extends WithStore {
    long change;

    /** A shop with a category, a payment of the card and the pay, as the classifier has them. */
    @BeforeEach
    void twoAccountsTwoCategoriesAndThreeTransactionsInTheCache() {
        s.account("chk");
        change = s.change(ChangeKind.DECISION);
        s.write(sql -> sql.update("INSERT INTO account (id, name, type, format_id) VALUES "
                + "('card', 'Card', 'credit_card', 'fmt')"));
        s.write(sql -> sql.update("INSERT INTO category (id, name, kind) VALUES (1, 'Groceries', 'expense'), "
                + "(9, 'Card Payments', 'transfer'), (21, 'Reimbursed', 'excluded')"));
        s.write(sql -> sql.update("INSERT INTO txn_class (txn_key, category_id, merchant, source, paid_account) VALUES "
                + "('tShop', 1, 'Corner Shop', 'manual', NULL), ('tPaid', NULL, 'Autopay', 'payment', 'card'), "
                + "('tPay', NULL, 'Pinegate Payroll', 'money_in', NULL)"));
    }

    private void refused(String constraint, String... statements) {
        for (String statement : statements) {
            StoreException e = assertThrows(StoreException.class, () -> s.write(sql -> sql.update(statement)),
                    statement);
            assertTrue(e.getMessage().contains(constraint + " constraint failed"), statement + ": " + e.getMessage());
        }
    }

    @Test
    void aCategoryIsAnExpenseATransferOrAReasonToExcludeAndItsNameIsItsOwn() {
        refused("CHECK", "INSERT INTO category (name, kind) VALUES ('Salary', 'income')",
                "INSERT INTO category (name, kind) VALUES ('Owed', 'pending')");
        refused("UNIQUE", "INSERT INTO category (name, kind) VALUES ('Groceries', 'excluded')");
        assertEquals(List.of("Card Payments|transfer", "Groceries|expense", "Reimbursed|excluded"),
                s.rows("SELECT name || '|' || kind AS v FROM category ORDER BY name"));
    }

    @Test
    void aChangeIsOfAKindTheLogKnowsAndTheLogKnowsEveryKind() {
        refused("CHECK", "INSERT INTO change_log (at, kind) VALUES ('2026-12-07T15:30:00Z', 'rebuild')");
        for (ChangeKind kind : ChangeKind.values()) {
            s.change(kind);
        }
    }

    @Test
    void aBudgetSaysWhatItKeepsInOneOfThreeWords() {
        String budget = "INSERT INTO budget (category_id, start_month, amount_cents, keeps) VALUES ";
        refused("CHECK", budget + "(1, '2026-12', 100, 1)", budget + "(1, '2026-12', 100, 'never')");
        refused("NOT NULL", budget + "(1, '2026-12', 100, NULL)",
                "INSERT INTO budget (category_id, start_month, amount_cents) VALUES (1, '2026-12', 100)");
        s.write(sql -> sql.update(budget
                + "(1, '2026-10', 100, 'month'), (1, '2026-11', 100, 'always'), (1, '2026-12', 100, 'year')"));
    }

    @Test
    void aPaymentNamesTheCardItPaysAndNeitherItNorMoneyInHasACategoryOrAReason() {
        refused("CHECK", "UPDATE txn_class SET source = 'payment' WHERE txn_key = 'tShop'",
                "UPDATE txn_class SET paid_account = 'card' WHERE txn_key = 'tShop'",
                "UPDATE txn_class SET paid_account = 'card' WHERE txn_key = 'tPay'",
                "UPDATE txn_class SET paid_account = NULL WHERE txn_key = 'tPaid'",
                "UPDATE txn_class SET category_id = 9 WHERE txn_key = 'tPaid'",
                "UPDATE txn_class SET category_id = 1 WHERE txn_key = 'tPay'",
                "UPDATE txn_class SET source = 'money_in' WHERE txn_key = 'tShop'",
                "UPDATE txn_class SET source = 'money_in' WHERE txn_key = 'tPaid'",
                "UPDATE txn_class SET excluded_id = 21 WHERE txn_key = 'tPaid'",
                "UPDATE txn_class SET excluded_id = 21 WHERE txn_key = 'tPay'",
                "UPDATE txn_class SET source = 'transfer' WHERE txn_key = 'tShop'");
        refused("FOREIGN KEY", "UPDATE txn_class SET paid_account = 'closed' WHERE txn_key = 'tPaid'");
        s.write(sql -> sql.update("UPDATE txn_class SET excluded_id = 21 WHERE txn_key = 'tShop'"));
        assertEquals(List.of("'tPaid'|NULL|'Autopay'|'payment'|NULL|'card'|NULL",
                "'tPay'|NULL|'Pinegate Payroll'|'money_in'|NULL|NULL|NULL",
                "'tShop'|1|'Corner Shop'|'manual'|NULL|NULL|21"), s.contents("txn_class"));
    }

    @Test
    void aDecisionSpreadsOverTwoToAHundredAndTwentyMonths() {
        String spread = "INSERT INTO txn_override (txn_key, change_id, spread_months) VALUES ('tShop', " + change
                + ", ";
        refused("CHECK", spread + "-1)", spread + "0)", spread + "1)", spread + "121)");
        s.write(sql -> sql.update(spread + "2), ('tPay', " + change + ", 120)"));
    }

    @Test
    void aRowNamesACategoryAnAccountAndAChangeThatAreThere() {
        refused("FOREIGN KEY",
                "INSERT INTO rule (position, conditions_json, category_id, created_at) VALUES (4, '{}', 7, 'x')",
                "INSERT INTO budget (category_id, start_month, keeps) VALUES (7, '2026-12', 'month')",
                "INSERT INTO txn_override (txn_key, change_id, category_id) VALUES ('tShop', " + change + ", 7)",
                "INSERT INTO txn_override (txn_key, change_id, excluded_id) VALUES ('tShop', " + change + ", 7)",
                "INSERT INTO txn_override (txn_key, change_id) VALUES ('tShop', " + (change + 1) + ")",
                "INSERT INTO txn_class (txn_key, category_id, merchant, source) VALUES ('tC', 7, 'm', 'none')",
                "UPDATE txn_class SET excluded_id = 7 WHERE txn_key = 'tShop'",
                "INSERT INTO import_file_state (file_id, change_id, status, account_id) VALUES (1, " + change
                        + ", 'accepted', 'closed')");
    }
}
