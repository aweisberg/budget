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

package budget.core.budget;

/**
 * The numbers of 03 §4 for a category in a month that has a target, in cents; also their sums over several
 * categories. {@code carryIn} and {@code spent} can be negative: overspending carries, and refunds reduce
 * spending.
 */
public record BudgetFigures(long target, long carryIn, long spent) {
    public static final BudgetFigures ZERO = new BudgetFigures(0, 0, 0);

    public long available() {
        return target + carryIn;
    }

    public long remaining() {
        return available() - spent;
    }

    public BudgetFigures plus(BudgetFigures other) {
        return new BudgetFigures(target + other.target, carryIn + other.carryIn, spent + other.spent);
    }
}
