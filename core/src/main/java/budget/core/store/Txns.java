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

import budget.core.budget.Part;
import budget.core.classify.CategoryKind;
import budget.core.classify.Classification;
import budget.core.classify.Kind;
import budget.core.classify.NoCategory;
import budget.core.ingest.Status;
import budget.core.model.TxnOp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@code txn}: every version of every transaction; {@code txn_current} is the ledger now, and {@code txn_total}
 * says how many copies of each current transaction count once the hidden ones are taken off (03 §6).
 */
public final class Txns {
    private static final String COLUMNS = "key, change_id, op, prev_id, account_id, status, date, amount_cents, "
            + "count, description, merchant_hint, attrs_json";
    /**
     * Each current transaction with the copies that count, its note, its {@code txn_class} row with the
     * merchant as shown, its category's name and kind, for a card payment whether it is the card's own side,
     * whether it is excluded, and whether it is uncategorised: nothing gives it a category, and it is neither a
     * card payment (03 §5.1) nor money in (03 §5.5) nor excluded, so it counts and waits for a category.
     * Every count of uncategorised transactions reads that column.
     */
    private static final String SHOWN_COLUMNS = "c.*, tt.copies, o.note, k.merchant AS shown_merchant, "
            + "k.category_id, k.excluded_id, k.source, k.rule_id, k.paid_account, g.name AS category_name, "
            + "g.kind AS category_kind, k.paid_account = c.account_id AS card_side, "
            + "k.excluded_id IS NOT NULL AS excluded, "
            + "k.source = 'none' AND k.excluded_id IS NULL AS uncategorized";
    private static final String SHOWN_JOINS = " JOIN txn_total tt ON tt.txn_key = c.key "
            + "LEFT JOIN txn_override_current o ON o.txn_key = c.key "
            + "LEFT JOIN txn_class k ON k.txn_key = c.key "
            + "LEFT JOIN category g ON g.id = k.category_id";
    /** A transaction whole: it counts on its own date for the copies that are not hidden, and is no part. */
    private static final String WHOLE = "SELECT " + SHOWN_COLUMNS + ", c.date AS on_date, "
            + "c.amount_cents * tt.copies AS cents, NULL AS part, NULL AS parts FROM txn_current c" + SHOWN_JOINS;
    private static final String SHOWN = "(" + WHOLE + ") s";
    /** The parts of the transactions that are spread over months (03 §3), which only the view says. */
    private static final String PARTS = "(SELECT * FROM allocation WHERE parts > 1)";
    /**
     * The two halves of {@link #SHOWN} as a list over a period shows it: the transactions without parts, and
     * of those with parts a row for each, with the date the part counts on and what it comes to, in place of
     * the row the transaction has whole. They are apart so that the dates of a list still find the
     * transactions that are whole by their index.
     */
    private static final List<String> HALVES = List.of(
            WHOLE + " WHERE c.key NOT IN (SELECT txn_key FROM " + PARTS + ")",
            "SELECT " + SHOWN_COLUMNS + ", a.date AS on_date, a.amount_cents AS cents, a.part, a.parts FROM "
                    + PARTS + " a CROSS JOIN txn_current c ON c.key = a.txn_key" + SHOWN_JOINS);

    /**
     * What the rows of a list are read from, as the selects whose rows together are the list. While no
     * decision in force spreads anything no row is a part, so it is the transactions whole and the view is
     * not read: preparing a statement that names it costs more than reading a month's rows.
     */
    private static List<String> listed(Sql sql) {
        boolean spread = sql.one("SELECT EXISTS (SELECT 1 FROM txn_override_current "
                + "WHERE spread_months IS NOT NULL) AS spread", r -> r.integer("spread") != 0).orElseThrow();
        return spread ? HALVES : List.of(WHOLE);
    }

    /** {@link #listed} as one source. */
    private static String listedAsOne(Sql sql) {
        return "(" + String.join(" UNION ALL ", listed(sql)) + ") s";
    }
    /** Two of the things that decide a row's kind, as {@link Sum}, a search by kind and that order read them. */
    private static final String EXCLUDED = "COALESCE(excluded, 0)";
    private static final String CREDIT = "(amount_cents > 0)";
    private static final List<CategoryKind> CATEGORY_KINDS = Stream.concat(Stream.of((CategoryKind) null),
            Stream.of(CategoryKind.values())).toList();

    /** The place {@link #current} gives a transaction among those of its date. */
    private static final String PLACE = "(SELECT MIN(f.id) FROM txn f WHERE f.key = s.key)";

    /**
     * The test that a row is of the kind. {@link Kind#of} stays the one place that decides a kind: this lists
     * every way the four things it reads can be for it to answer {@code kind}, and a row passes when it is
     * one of them. The words are the constants' own, so they are written into the statement.
     */
    private static String ofKind(Kind kind) {
        List<String> ways = new ArrayList<>();
        for (Classification.Source source : Classification.Source.values()) {
            for (CategoryKind category : CATEGORY_KINDS) {
                for (int excluded = 0; excluded < 2; excluded++) {
                    for (int credit = 0; credit < 2; credit++) {
                        if (Kind.of(source, category, excluded == 1, credit == 1) == kind) {
                            ways.add("('" + Text.of(source) + "', '" + (category == null ? "" : Text.of(category))
                                    + "', " + excluded + ", " + credit + ")");
                        }
                    }
                }
            }
        }
        return "(COALESCE(source, 'none'), COALESCE(category_kind, ''), " + EXCLUDED + ", " + CREDIT
                + ") IN (VALUES " + String.join(", ", ways) + ")";
    }

    /** Where a row's kind stands among the kinds, in the order {@link Kind} lists them. */
    private static String kindPlace() {
        return Stream.of(Kind.values()).map(kind -> "WHEN " + ofKind(kind) + " THEN " + kind.ordinal())
                .collect(Collectors.joining(" ", "CASE ", " END"));
    }

    /**
     * Where a row stands by whether it has a category: those that have one first, then those that have none
     * by the reason, in the order {@link NoCategory} lists them. Whatever is none of the others reads
     * uncategorised, an excluded transaction without a category among them.
     */
    private static String noCategoryPlace() {
        return Stream.of(NoCategory.values()).filter(why -> why != NoCategory.UNCATEGORIZED)
                .map(why -> " WHEN source = '" + Text.of(why.source()) + "' THEN " + (why.ordinal() + 1))
                .collect(Collectors.joining("", "CASE WHEN category_name IS NOT NULL THEN 0", " ELSE "
                        + (NoCategory.UNCATEGORIZED.ordinal() + 1) + " END"));
    }

    /** Rows of {@code shown} with what {@code order} sorts them by. */
    private static String select(String shown, Order order) {
        return "SELECT id, " + COLUMNS + ", copies, note, category_id, excluded_id, shown_merchant AS merchant, "
                + "source, rule_id, paid_account, on_date, cents, part, parts, " + PLACE + " AS place"
                + order.columns() + " FROM " + shown;
    }
    public long append(Sql sql, TxnVersion t) {
        return sql.insert("INSERT INTO txn (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                t.key(), t.changeId(), Text.of(t.op()), t.prevId(), t.accountId(), Text.of(t.status()),
                Text.of(t.date()), t.amountCents(), t.count(), t.description(), t.merchantHint(), t.attrsJson());
    }

    /**
     * The account's current transactions in display order: date, then the id of the key's first version, so a
     * transaction keeps its place for ever, also after a removal and return.
     */
    public List<Stored<TxnVersion>> current(Sql sql, String accountId) {
        return sql.query("SELECT id, " + COLUMNS + " FROM txn_current c WHERE account_id = ? "
                        + "ORDER BY date, (SELECT MIN(f.id) FROM txn f WHERE f.key = c.key)",
                Txns::map, accountId);
    }

    /**
     * The order of a list of transactions (05 §12): what it is by, and whether that is the other way round.
     * After what {@code by} names, either way, every order goes on by the date a row counts on, the newest
     * first, and then by the place of {@link #current}, the latest first: no two rows tie, since the parts of
     * a transaction are on different dates, so a list can be read a page at a time. The date the other way
     * round is the list turned over: the oldest first, and of one date the earliest place.
     */
    public record Order(By by, boolean reversed) {
        /** Newest first. */
        public static final Order DATE = new Order(By.DATE, false);

        /** What an order is by. Text is compared ignoring case, as {@link Db#FOLD} folds it. */
        public enum By {
            /** Newest first. */
            DATE,
            /** By what the row comes to, the largest charge first. */
            TOTAL("cents"),
            /** By the merchant as shown. */
            MERCHANT(Db.FOLD + "(shown_merchant)"),
            /** By the source's own merchant text, or the description where it gives none. */
            STATEMENT_TEXT(Db.FOLD + "(CASE WHEN TRIM(merchant_hint) = '' THEN description ELSE merchant_hint END)"),
            /** By kind (03 §5.5), in the order the kinds are listed. */
            KIND(kindPlace()),
            /** By the category's name, and after the named ones what has none, by the reason. */
            CATEGORY(noCategoryPlace(), Db.FOLD + "(COALESCE(category_name, ''))"),
            /** By the account's name. */
            ACCOUNT(Db.FOLD + "((SELECT a.name FROM account a WHERE a.id = s.account_id))"),
            DESCRIPTION(Db.FOLD + "(description)");

            /** What the order names, none when it is the date alone. */
            private final List<String> first;

            By(String... first) {
                this.first = List.of(first);
            }
        }

        /** What {@code by} names, as columns of {@link #select} for {@link #sql} to put in order. */
        private String columns() {
            StringBuilder columns = new StringBuilder();
            for (int i = 0; i < by.first.size(); i++) {
                columns.append(", ").append(by.first.get(i)).append(" AS sorted_").append(i);
            }
            return columns.toString();
        }

        private String sql() {
            if (by == By.DATE) {
                return reversed ? " ORDER BY on_date, place" : " ORDER BY on_date DESC, place DESC";
            }
            StringBuilder sql = new StringBuilder(" ORDER BY ");
            for (int i = 0; i < by.first.size(); i++) {
                sql.append("sorted_").append(i).append(reversed ? " DESC, " : ", ");
            }
            return sql.append("on_date DESC, place DESC").toString();
        }
    }

    /** Every current transaction of every account, in no particular order. */
    public List<Stored<TxnVersion>> currentAll(Sql sql) {
        return sql.query("SELECT id, " + COLUMNS + " FROM txn_current", Txns::map);
    }

    /**
     * What narrows {@link #shown}: dates from {@code from} to {@code to} inclusive, which in a list are the
     * dates its rows count on; one account; one category,
     * or one of the reasons a transaction has none. Each is null where it does not narrow. A category lets
     * through the transactions in it, the excluded ones among them, and one of kind excluded those excluded
     * for it; the uncategorised are those nothing gives a category, the excluded ones among them. {@code withHidden}
     * lets in the transactions whose every copy is hidden, which are otherwise left out.
     */
    public record Filter(LocalDate from, LocalDate to, String accountId, Long categoryId, NoCategory noCategory,
            boolean withHidden) {
        /** Every transaction with a copy showing. */
        public static final Filter ALL = new Filter(null, null, null, null, null, false);

        /** The uncategorised transactions of an account, of every account when it is null. */
        public static Filter uncategorized(String accountId) {
            return new Filter(null, null, accountId, null, NoCategory.UNCATEGORIZED, false);
        }
    }

    /**
     * What narrows a list beyond its {@link Filter}, each null where it does not: {@code text}, which the
     * merchant as shown, the source's merchant text, the description, the category name or the note holds,
     * ignoring case; one {@code kind} (03 §5.5); and the amount as the list shows it, the copies that are not
     * hidden together or the part, without its sign, from {@code least} to {@code most} cents.
     */
    public record Find(String text, Kind kind, Long least, Long most) {
        public static final Find ANY = new Find(null, null, null, null);
    }

    /**
     * A current transaction as lists show it: {@code copies} of its count are not hidden, and
     * {@code classification} is its {@code txn_class} row, null while it has none. {@code part} is null
     * unless this is a row of a list that is one part of a transaction spread over months.
     */
    public record Shown(TxnVersion txn, int copies, String note, Classification classification, Part part) {}

    /** The current transactions the filter lets through, in display order. */
    public List<Shown> shown(Sql sql, Filter f) {
        Where where = new Where(f, Find.ANY, null);
        return sql.query(select(SHOWN, Order.DATE) + where.sql + " ORDER BY date, place", Txns::shown,
                where.args.toArray());
    }

    /**
     * Of the rows of a list that the filter lets through and {@code find} narrows to, in {@code order},
     * those after the first {@code after}, at most {@code size}. A row is a current transaction, or a part of
     * one that is spread over months. The halves of {@link #listed} are narrowed each on its own and put in
     * order together, which SQLite does by merging them: a list by date then reads no further than the page.
     */
    public List<Shown> page(Sql sql, Filter f, Find find, Order order, int after, int size) {
        Where where = new Where(f, find, null);
        List<String> halves = listed(sql);
        List<Object> args = new ArrayList<>();
        halves.forEach(half -> args.addAll(where.args));
        args.add(size);
        args.add(after);
        return sql.query(halves.stream().map(half -> select("(" + half + ") s", order) + where.sql)
                .collect(Collectors.joining(" UNION ALL ")) + order.sql() + " LIMIT ? OFFSET ?",
                Txns::shown, args.toArray());
    }

    /** Of the rows that {@link #page} reads from, those of a transaction with one of these keys, newest first. */
    public List<Shown> ofKeys(Sql sql, Filter f, Find find, Collection<String> keys) {
        Where where = new Where(f, find, keys);
        return sql.query(select(listedAsOne(sql), Order.DATE) + where.sql + Order.DATE.sql(), Txns::shown,
                where.args.toArray());
    }

    /**
     * How many of the rows that {@link #page} reads from have in common what decides their kind
     * (03 §5.5), and what they come to: what their category came from, the kind of that category, null
     * without one, whether they are excluded, whether the amount is above zero, and for a card payment whether
     * it is the card's own side.
     */
    public record Sum(Classification.Source source, CategoryKind category, boolean excluded, boolean credit,
            boolean cardSide, int count, long cents) {}

    /** Every row that {@link #page} reads from, summed by what decides its kind. */
    public List<Sum> sums(Sql sql, Filter f, Find find) {
        Where where = new Where(f, find, null);
        return sql.query("SELECT source, category_kind, " + EXCLUDED + " AS excluded, "
                        + CREDIT + " AS credit, COALESCE(card_side, 0) AS card_side, COUNT(*) AS n, "
                        + "SUM(cents) AS cents "
                        + "FROM " + listedAsOne(sql) + where.sql + " GROUP BY 1, 2, 3, 4, 5 ORDER BY 1, 2, 3, 4, 5",
                r -> new Sum(Text.parse(Classification.Source.class, r.str("source")),
                        Text.parse(CategoryKind.class, r.str("category_kind")), r.integer("excluded") != 0,
                        r.integer("credit") != 0, r.integer("card_side") != 0, r.integer("n"), r.lng("cents")),
                where.args.toArray());
    }

    /** The newest date among the current transactions the filter lets through; empty when there are none. */
    public Optional<LocalDate> newest(Sql sql, Filter f) {
        Where where = new Where(f, Find.ANY, null);
        return sql.one("SELECT MAX(date) AS newest FROM " + SHOWN + where.sql,
                r -> Optional.ofNullable(r.dateOrNull("newest")), where.args.toArray()).orElseThrow();
    }

    /**
     * A filter, what to find, and the keys to keep to if any, as a {@code WHERE} clause over {@link #SHOWN}
     * or {@link #listed}, empty when it lets everything through.
     */
    private static final class Where {
        private static final List<String> SEARCHED = List.of("shown_merchant", "merchant_hint", "description",
                "category_name", "note");
        final String sql;
        final List<Object> args = new ArrayList<>();

        Where(Filter f, Find find, Collection<String> keys) {
            List<String> tests = new ArrayList<>();
            if (f.from() != null) {
                tests.add("on_date >= ?");
                args.add(Text.of(f.from()));
            }
            if (f.to() != null) {
                tests.add("on_date <= ?");
                args.add(Text.of(f.to()));
            }
            if (f.accountId() != null) {
                tests.add("account_id = ?");
                args.add(f.accountId());
            }
            if (f.categoryId() != null) {
                tests.add("(category_id = ? OR excluded_id = ?)");
                args.add(f.categoryId());
                args.add(f.categoryId());
            }
            if (f.noCategory() != null) {
                tests.add("source = ?");
                args.add(Text.of(f.noCategory().source()));
            }
            if (!f.withHidden()) {
                tests.add("copies > 0");
            }
            if (find.text() != null) {
                tests.add(SEARCHED.stream().map(column -> "instr(" + Db.FOLD + "(" + column + "), ?) > 0")
                        .collect(Collectors.joining(" OR ", "(", ")")));
                SEARCHED.forEach(column -> args.add(Db.fold(find.text())));
            }
            if (find.kind() != null) {
                tests.add(ofKind(find.kind()));
            }
            if (find.least() != null) {
                tests.add("ABS(cents) >= ?");
                args.add(find.least());
            }
            if (find.most() != null) {
                tests.add("ABS(cents) <= ?");
                args.add(find.most());
            }
            if (keys != null) {
                tests.add("key IN (" + String.join(", ", Collections.nCopies(keys.size(), "?")) + ")");
                args.addAll(keys);
            }
            sql = tests.isEmpty() ? "" : " WHERE " + String.join(" AND ", tests);
        }
    }

    public Optional<Shown> shownByKey(Sql sql, String key) {
        return sql.one(select(SHOWN, Order.DATE) + " WHERE key = ?", Txns::shown, key);
    }

    /**
     * Per account with transactions to show: how many, how many of them are uncategorised, and the first and
     * last date. A transaction whose every copy is hidden is counted only {@code withHidden}.
     */
    public List<Summary> summary(Sql sql, boolean withHidden) {
        return sql.query("SELECT account_id, COUNT(*) AS n, SUM(uncategorized) AS uncategorized, "
                        + "MIN(date) AS first, MAX(date) AS last FROM " + SHOWN
                        + (withHidden ? "" : " WHERE copies > 0") + " GROUP BY account_id ORDER BY account_id",
                r -> new Summary(r.str("account_id"), r.integer("n"), r.integer("uncategorized"),
                        r.dateOrNull("first"), r.dateOrNull("last")));
    }

    public record Summary(String accountId, int count, int uncategorized, LocalDate first, LocalDate last) {}

    /**
     * Of the transactions that a change of one of the files added, its import or the account it was assigned:
     * how many are current, posted, have a copy showing and are uncategorised now. A reparse names no file, so
     * what one adds is none of these.
     */
    public int uncategorizedAddedBy(Sql sql, Collection<Long> fileIds) {
        return sql.one("SELECT COUNT(*) AS n FROM " + SHOWN + " WHERE uncategorized AND status = 'posted' "
                + "AND copies > 0 AND key IN (SELECT t.key FROM txn t JOIN change_log l ON l.id = t.change_id "
                + "WHERE t.op = 'add' AND l.file_id IN ("
                + String.join(", ", Collections.nCopies(fileIds.size(), "?")) + "))",
                r -> r.integer("n"), fileIds.toArray()).orElseThrow();
    }

    /**
     * The current, posted transactions with a copy showing that are uncategorised now, of those that a change
     * of one of the files wrote a version of and those with one of the keys: newest first.
     */
    public List<Shown> uncategorizedOf(Sql sql, Collection<Long> fileIds, Collection<String> keys) {
        List<Object> args = new ArrayList<>(fileIds);
        args.addAll(keys);
        return sql.query(select(SHOWN, Order.DATE) + " WHERE uncategorized AND status = 'posted' AND copies > 0 "
                + "AND (key IN (SELECT t.key FROM txn t JOIN change_log l ON l.id = t.change_id "
                + "WHERE l.file_id IN (" + String.join(", ", Collections.nCopies(fileIds.size(), "?")) + ")) "
                + "OR key IN (" + String.join(", ", Collections.nCopies(keys.size(), "?")) + "))"
                + Order.DATE.sql(), Txns::shown, args.toArray());
    }

    /** The current, posted transactions with a copy showing that are uncategorised now, newest first. */
    public List<Shown> uncategorized(Sql sql) {
        return sql.query(select(SHOWN, Order.DATE) + " WHERE uncategorized AND status = 'posted' AND copies > 0"
                + Order.DATE.sql(), Txns::shown);
    }

    /** Whether {@link #uncategorized} would find any. */
    public boolean anyUncategorized(Sql sql) {
        return sql.one("SELECT EXISTS (SELECT 1 FROM " + SHOWN + " WHERE uncategorized AND status = 'posted' "
                + "AND copies > 0) AS found", r -> r.integer("found")).orElseThrow() == 1;
    }

    /** The newest of the transactions {@link #holding} found, and how many it found in all. */
    public record Held(List<Shown> newest, int inAll) {}

    /**
     * The current, posted transactions with a copy showing, dated {@code from} or later, whose description
     * or source's merchant text holds {@code text}, ignoring case as a search does; but none with one of
     * the keys. The newest {@code most} of them, newest first.
     */
    public Held holding(Sql sql, String text, LocalDate from, Collection<String> but, int most) {
        String where = " WHERE status = 'posted' AND copies > 0 AND date >= ? AND (instr(" + Db.FOLD
                + "(description), ?) > 0 OR instr(" + Db.FOLD + "(merchant_hint), ?) > 0) AND key NOT IN ("
                + String.join(", ", Collections.nCopies(but.size(), "?")) + ")";
        List<Object> args = new ArrayList<>(List.of(Text.of(from), Db.fold(text), Db.fold(text)));
        args.addAll(but);
        int inAll = sql.one("SELECT COUNT(*) AS n FROM " + SHOWN + where, r -> r.integer("n"), args.toArray())
                .orElseThrow();
        args.add(most);
        return new Held(sql.query(select(SHOWN, Order.DATE) + where + Order.DATE.sql() + " LIMIT ?", Txns::shown,
                args.toArray()), inAll);
    }

    /**
     * How many transactions with a copy showing each category holds, by category id; none for an empty one.
     * As a list narrowed to the category holds them: an excluded transaction is in its category and in its
     * reason.
     */
    public Map<Long, Integer> categoryCounts(Sql sql) {
        Map<Long, Integer> out = new HashMap<>();
        for (String column : List.of("category_id", "excluded_id")) {
            sql.query("SELECT " + column + " AS id, COUNT(*) AS n FROM " + SHOWN + " WHERE copies > 0 AND " + column
                            + " IS NOT NULL GROUP BY 1",
                    r -> out.merge(r.lng("id"), r.integer("n"), Integer::sum));
        }
        return out;
    }

    /** Every account id that any version of any transaction names, removed ones included. */
    public List<String> accountIds(Sql sql) {
        return sql.query("SELECT DISTINCT account_id FROM txn ORDER BY account_id", r -> r.str("account_id"));
    }

    public Optional<Stored<TxnVersion>> currentByKey(Sql sql, String key) {
        return sql.one("SELECT id, " + COLUMNS + " FROM txn_current WHERE key = ?", Txns::map, key);
    }

    /** Every version of the key, oldest first. */
    public List<Stored<TxnVersion>> history(Sql sql, String key) {
        return sql.query("SELECT id, " + COLUMNS + " FROM txn WHERE key = ? ORDER BY id", Txns::map, key);
    }

    /** The key's newest version, whatever its op. */
    public Optional<Stored<TxnVersion>> latest(Sql sql, String key) {
        return sql.one("SELECT id, " + COLUMNS + " FROM txn WHERE key = ? ORDER BY id DESC LIMIT 1", Txns::map, key);
    }

    /** Every version of every transaction, oldest first. */
    public List<Stored<TxnVersion>> all(Sql sql) {
        return sql.query("SELECT id, " + COLUMNS + " FROM txn ORDER BY id", Txns::map);
    }

    private static Shown shown(Row r) {
        return new Shown(map(r).value(), r.integer("copies"), r.str("note"),
                r.str("source") == null ? null : TxnClasses.map(r), r.intOrNull("parts") == null ? null
                        : new Part(r.integer("part"), r.integer("parts"), r.dateOrNull("on_date"), r.lng("cents")));
    }

    private static Stored<TxnVersion> map(Row r) {
        return new Stored<>(r.lng("id"), new TxnVersion(r.str("key"), r.lng("change_id"),
                Text.parse(TxnOp.class, r.str("op")), r.lngOrNull("prev_id"), r.str("account_id"),
                Text.parse(Status.class, r.str("status")), r.dateOrNull("date"), r.lng("amount_cents"),
                r.integer("count"), r.str("description"), r.str("merchant_hint"), r.str("attrs_json")));
    }
}
