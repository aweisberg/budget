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

import budget.core.app.BrowseService.Sort;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.view.ListBlock.Field.Sorted;
import java.util.Locale;

/**
 * How the orders of the transactions list are said (05 §12): each column is one, has a first direction, which
 * a first click on its header gives, and the other way round. The header, the form that chooses an order, the
 * status and a header's hint all say an order in these words.
 */
public final class TxnOrder {
    private TxnOrder() {}

    /** The column's header: the merchant's holds the statement's text while that is shown. */
    public static String title(Sort sort, boolean statementText) {
        return switch (sort) {
            case MERCHANT -> statementText ? "Statement text" : "Merchant";
            case AMOUNT -> "Amount";
            case KIND -> "Kind";
            case CATEGORY -> "Category";
            case DATE -> "Date";
            case ACCOUNT -> "Account";
            case DESCRIPTION -> "Description";
        };
    }

    /**
     * Which way the order runs, in words: of the first direction, or of the other. What has no category
     * comes after the named ones from A to Z, and so before them the other way round.
     */
    public static String way(Sort sort, boolean reversed) {
        return switch (sort) {
            case MERCHANT, CATEGORY, ACCOUNT, DESCRIPTION -> reversed ? "Z to A" : "A to Z";
            case AMOUNT -> reversed ? "largest charge last" : "largest charge first";
            case KIND -> reversed ? "money in first" : "spends first";
            case DATE -> reversed ? "oldest first" : "newest first";
        };
    }

    /**
     * The order of a list as its status says it: by date the way alone, any other column by its name, and
     * the way where it is not the first.
     */
    static String status(TxnQuery query) {
        String way = way(query.sort(), query.reversed());
        return query.sort() == Sort.DATE ? way
                : "by " + name(query) + (query.reversed() ? ", " + way : "");
    }

    /** What sorting by the column that way does, as a header's hint says it (05 §5.4). */
    static String hint(TxnQuery sorted) {
        return "Sorts the list by " + name(sorted) + ", " + way(sorted.sort(), sorted.reversed()) + ".";
    }

    /**
     * Which way the values of the column run down a list in that order, as they are shown: the dates of the
     * newest first fall, and every other first direction rises, the amounts from the largest charge, which is
     * the least of them.
     */
    static Sorted sorted(Sort sort, boolean reversed) {
        return (sort == Sort.DATE) == reversed ? Sorted.ASCENDING : Sorted.DESCENDING;
    }

    private static String name(TxnQuery query) {
        return title(query.sort(), query.statementText()).toLowerCase(Locale.ROOT);
    }
}
