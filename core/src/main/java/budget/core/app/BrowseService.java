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

package budget.core.app;

import budget.core.budget.CategoryTotals;
import budget.core.budget.MonthView;
import budget.core.budget.Part;
import budget.core.budget.Period;
import budget.core.budget.WhatIfMonth;
import budget.core.classify.CardPayments;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.Classification;
import budget.core.classify.Kind;
import budget.core.classify.NoCategory;
import budget.core.classify.Reasons;
import budget.core.classify.Rule;
import budget.core.classify.RuleEngine;
import budget.core.ingest.Check;
import budget.core.ingest.Excerpt;
import budget.core.ingest.Status;
import budget.core.model.AccountType;
import budget.core.model.ChangeKind;
import budget.core.model.FileStatus;
import budget.core.model.TxnOp;
import budget.core.store.Account;
import budget.core.store.Accounts;
import budget.core.store.Allocations;
import budget.core.store.ArchiveStore;
import budget.core.store.Categories;
import budget.core.store.ChangeDetail;
import budget.core.store.ChangeEntry;
import budget.core.store.ChangeLog;
import budget.core.store.CurrentFile;
import budget.core.store.Db;
import budget.core.store.FileState;
import budget.core.store.ImportFile;
import budget.core.store.ImportFiles;
import budget.core.store.Overrides;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.Stores;
import budget.core.store.TxnClasses;
import budget.core.store.TxnSources;
import budget.core.store.TxnVersion;
import budget.core.store.Txns;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The read side: accounts, transactions and files as plain records for the screens. Enum values such as a file's
 * status, a version's operation or a change's kind are the schema's lower-case words.
 *
 * <p>It is also the one place that says a transaction is marked what if (03 §4.4): {@link Txn#whatIf} of every
 * transaction it gives is read from the {@link WhatIfMarks}, and whatever shows a mark or sums the marked
 * reads it there. No figure here or anywhere else is changed by a mark.
 */
public final class BrowseService {
    private static final System.Logger LOG = System.getLogger(BrowseService.class.getName());

    private final Db db;
    private final ArchiveStore archive;
    private final ChangeLog changes;
    private final LedgerService ledger;
    private final Categorizer categorizer;
    private final Accounts accounts;
    private final Categories categories;
    private final Txns txns;
    private final TxnClasses classes;
    private final TxnSources sources;
    private final Overrides overrides;
    private final ImportFiles files;
    private final Allocations allocations;
    private final WhatIfMarks whatIf;

    public BrowseService(Db db, Stores stores, ArchiveStore archive, LedgerService ledger, Categorizer categorizer,
            WhatIfMarks whatIf) {
        this.db = db;
        this.archive = archive;
        this.changes = stores.changes();
        this.ledger = ledger;
        this.categorizer = categorizer;
        this.accounts = stores.accounts();
        this.categories = stores.categories();
        this.txns = stores.txns();
        this.classes = stores.classes();
        this.sources = stores.sources();
        this.overrides = stores.overrides();
        this.files = stores.files();
        this.allocations = stores.allocations();
        this.whatIf = whatIf;
    }

    /**
     * What a list of transactions is in the order of: one of its columns. Each has a first direction: the date
     * newest first, the amount the largest charge first, the kind as the kinds are listed (03 §5.5), and the
     * rest from A to Z, the category with what has none after the named ones.
     */
    public enum Sort { MERCHANT, AMOUNT, KIND, CATEGORY, DATE, ACCOUNT, DESCRIPTION }

    /**
     * {@code first}, {@code last} and {@code lastImport} are null when the account has none. A transaction whose
     * every copy is hidden is not counted, here or in the overview. {@code attention} is how many of its files
     * failed their checks.
     */
    public record AccountSummary(String id, String name, AccountType type, String formatId, boolean active,
            int transactions, LocalDate first, LocalDate last, Instant lastImport, int attention) {}

    /**
     * Files needing attention are those {@code failed}, {@code unrecognized} or in {@code needs_account}.
     * {@code accounts} leaves out an account that is no longer configured and holds nothing.
     */
    public record Overview(List<AccountSummary> accounts, int transactions, int uncategorized, int files,
            int needingAttention) {}

    /**
     * Every account, those no longer configured included. {@code unassigned} is how many files need attention
     * and belong to no account: the unrecognized ones and those waiting for an account.
     */
    public record AccountList(List<AccountSummary> accounts, int unassigned) {}

    public record AccountChoice(String id, String name, String formatId) {}

    /**
     * {@code copies} of its {@code count} are not hidden (03 §6). {@code classification} is the transaction's
     * {@code txn_class} row: its merchant as shown, what decided the category and the rule behind it.
     * {@code category} is the category it names, null for uncategorised, for money in without one and for a
     * card payment, which has {@code paying} instead: the card it pays. {@code excluded} is the reason it is
     * excluded for, beside its category, null when it is not excluded. {@code note} is null without one.
     * {@code whatIf} says it is marked what if (03 §4.4), which only a transaction that {@link #canBeMarked}
     * is: a mark on one that has stopped being a spend shows nowhere while that lasts. {@code part} is null
     * unless this is a row of a list over a period that is one part of a transaction spread over months
     * (03 §3): the row is then on the part's date for the part's amount, and everything else is the
     * transaction's.
     */
    public record Txn(String key, String accountId, String accountName, Status status, LocalDate date,
            long amountCents, int count, int copies, String description, String merchantHint,
            Classification classification, Category category, Category excluded, PaidCard paying, String note,
            boolean whatIf, Part part) {
        /** The name to show (03 §2): the manual one, else a matching rule's, else the normalised hint. */
        public String merchant() {
            return classification.merchant();
        }

        /** The source's own merchant text exactly as the file gave it; the description where it gives none. */
        public String statementText() {
            return merchantHint.isBlank() ? description : merchantHint;
        }

        public int hidden() {
            return count - copies;
        }

        /** Of the copies that are not hidden. */
        public long totalCents() {
            return amountCents * copies;
        }

        /** The date it counts on as a row of a list: a part's own, and otherwise the transaction's. */
        public LocalDate countsOn() {
            return part == null ? date : part.date();
        }

        /** What it comes to as a row of a list: the part, and otherwise {@link #totalCents}. */
        public long cents() {
            return part == null ? totalCents() : part.cents();
        }

        /** What it is (03 §5.5). */
        public Kind kind() {
            return Kind.of(classification.source(), category == null ? null : category.kind(),
                    classification.excluded(), amountCents > 0);
        }

        /**
         * Whether it can be marked what if (03 §4.4): it is a spend, so it counts as spending in every view,
         * and a copy of it that is not hidden has an amount.
         */
        public boolean canBeMarked() {
            return kind() == Kind.SPEND && totalCents() < 0;
        }

        /** Whether it can be spread over months (03 §3): a spend with an amount, as for a mark. */
        public boolean canBeSpread() {
            return canBeMarked();
        }

        private Txn marked() {
            return new Txn(key, accountId, accountName, status, date, amountCents, count, copies, description,
                    merchantHint, classification, category, excluded, paying, note, true, part);
        }
    }

    /**
     * What only a search narrows a list by, each null where it does not: one kind (03 §5.5), and the amount as
     * the list shows it, a part's for a part, without its sign, from {@code least} to {@code most} cents.
     */
    public record Search(Kind kind, Long least, Long most) {
        /** A search by what any list can be narrowed by. */
        public static final Search PLAIN = new Search(null, null, null);

        public Search {
            if ((least != null && least < 0) || (most != null && most < 0)) {
                throw new IllegalArgumentException("an amount to search for has no sign");
            }
        }
    }

    /**
     * The transactions of one period (03 §4.3), and of those spread over months (03 §3) the parts dated in it
     * in place of the transaction. {@code accountId}, {@code categoryId} and
     * {@code q} are null when not narrowing by them; {@code noCategory} keeps the transactions that have no
     * category for that reason, so it and {@code categoryId} exclude each other. {@code withHidden} lets in
     * the transactions whose every copy is hidden. {@code q} matches the merchant as shown, the source's
     * merchant text, the description, the category name and the note. {@code statementText} says the merchant
     * column holds the source's text, which a sort by merchant then follows. {@code reversed} says the order
     * is the other way round from the first direction of {@code sort}. {@code search} is null unless
     * the list is what a search found: then it says so, and has what only a search narrows by.
     */
    public record TxnQuery(Period period, String accountId, Long categoryId, NoCategory noCategory,
            boolean withHidden, String q, Sort sort, boolean reversed, boolean statementText, Search search) {
        public TxnQuery {
            if (categoryId != null && noCategory != null) {
                throw new IllegalArgumentException("a category and a reason to have none exclude each other");
            }
        }

        /** Every transaction of the period, newest first. */
        public static TxnQuery of(Period period) {
            return new TxnQuery(period, null, null, null, false, null, Sort.DATE, false, false, null);
        }

        public TxnQuery withPeriod(Period other) {
            return new TxnQuery(other, accountId, categoryId, noCategory, withHidden, q, sort, reversed,
                    statementText, search);
        }

        /** In the first direction of {@code other}. */
        public TxnQuery withSort(Sort other) {
            return withSort(other, false);
        }

        public TxnQuery withSort(Sort other, boolean otherWay) {
            return new TxnQuery(period, accountId, categoryId, noCategory, withHidden, q, other, otherWay,
                    statementText, search);
        }

        public TxnQuery withStatementText(boolean other) {
            return new TxnQuery(period, accountId, categoryId, noCategory, withHidden, q, sort, reversed, other,
                    search);
        }

        /** The same period, order and merchant column with nothing that narrows: what clearing a search shows. */
        public TxnQuery cleared() {
            return of(period).withSort(sort, reversed).withStatementText(statementText);
        }

        /** Whether anything but the period narrows it. */
        public boolean narrowed() {
            return accountId != null || oneKind() || withHidden || q != null
                    || (search != null && !search.equals(Search.PLAIN));
        }

        /**
         * Whether a card payment counts in this view (03 §5.2). The view is the account the list is narrowed
         * to, or all of them; the side that paid counts exactly when the card it pays is not in the view, and
         * the card's own side never does.
         */
        public boolean counts(PaidCard paying) {
            return counts(paying.cardSide());
        }

        private boolean counts(boolean cardSide) {
            return accountId != null && !cardSide;
        }

        private Txns.Filter filter() {
            return new Txns.Filter(period.first(), period.last(), accountId, categoryId, noCategory, withHidden);
        }

        private Txns.Find find() {
            return search == null ? new Txns.Find(q, null, null, null)
                    : new Txns.Find(q, search.kind(), search.least(), search.most());
        }

        /** Whether it is narrowed to one category, or to one of the reasons to have none. */
        public boolean oneKind() {
            return categoryId != null || noCategory != null;
        }
    }

    /**
     * What a list of transactions comes to, over everything it holds (05 §12): how many rows there are;
     * {@code counted}, the sum of what counts, which is spending (03 §5.5): the spends less the refunds, and
     * the card payments that count in this view (03 §5.2); and {@code notCounted}, the sums of the rest by
     * kind, absent where the list holds none of that kind: of the card payments, what the cards of the view
     * were paid, which is their own sides. Under a query narrowed to one category, to the
     * uncategorised or to the card payments, everything is in {@code counted} but what is excluded: an
     * excluded transaction is listed in its category and under its reason, and is in no list's
     * {@code counted}. Each amount is of the copies that are not hidden, or of the parts the list holds.
     * {@code payingSides} is how many rows are the side that paid a card of the view: each is listed and is
     * in no amount, since the card's own side is the same money. {@code marked} is what the list holds that
     * is marked what if (03 §4.4): it is in {@code counted}, which no mark changes.
     */
    public record TxnTotals(int count, long counted, Map<Kind, Long> notCounted, int payingSides, Marked marked) {
        /** What the list would have spent without what is marked. */
        public long withoutMarked() {
            return counted - marked.cents();
        }
    }

    /**
     * What a list holds that is marked what if (03 §4.4): how many transactions, and what their rows come to
     * in signed cents. Each row is a spend, or a part of one, so it counts in every view.
     */
    public record Marked(int count, long cents) {}

    /** One page of a list of transactions, with what the whole list comes to. */
    public record TxnPage(List<Txn> rows, TxnTotals totals) {}

    /** {@code fileId} and {@code fileName} are null for a change that names no file. */
    public record Version(TxnOp op, Instant at, ChangeKind change, Long fileId, String fileName) {}

    public record SourceLine(long fileId, String fileName, int lineNo, Instant receivedAt) {}

    /**
     * What a current transaction is left to itself, whatever its manual decision says: the rule that sets its
     * category, with that category, the rule that excludes it, with the reason, and the rule that names its
     * merchant, each null where no rule does; the card it pays when without a manual category or reason it is
     * a card payment, which the rules then give no category and do not exclude; and whether it is then money
     * in (03 §5.5). Such a payment that a decision's reason alone keeps from being one has its category from
     * a rule now, and then that rule and category are here too.
     */
    public record ByRules(Rule categoryRule, Category category, Rule excludedRule, Category excluded,
            Rule merchantRule, PaidCard payment, boolean moneyIn) {
        public static final ByRules NONE = new ByRules(null, null, null, null, null, null, false);
    }

    /**
     * The first {@code likely} of the categories are there because the transaction, or the history of its
     * merchant, points to them; the rest follow in category order.
     */
    public record CategoryChoices(List<Category> categories, int likely) {}

    /** One manual edit: when it was made and the decision from then on, each part null or 0 where it sets none. */
    public record Decided(Instant at, Category category, Category excluded, String merchant, String note,
            int hiddenCount, Integer spreadMonths) {}

    /**
     * {@code txn} is the newest version; {@code current} is false when that version is a removal, and then the
     * transaction is shown without its decision, which waits for it to come back. {@code decisions} is every
     * manual edit, oldest first. {@code otherSides} are the transactions a card payment is paired with, in the
     * order they were paired: none for anything else, and for a card's payment that no other account shows.
     * {@code spread} is the parts it counts as when it is spread over months (03 §3), in order, as the view
     * {@code allocation} has them: none for one that is not spread, or that counts nowhere.
     */
    public record TxnHistory(Txn txn, boolean current, List<Version> versions, List<SourceLine> sources,
            ByRules rules, List<Decided> decisions, List<Txn> otherSides, List<Part> spread) {
        /** The manual decision in force, null when there is none. */
        public Decided decision() {
            return decisions.isEmpty() ? null : decisions.getLast();
        }
    }

    /** A spend that is spread over months (03 §3), with its parts in order as the view has them. */
    public record Spread(Txn txn, List<Part> parts) {}

    /**
     * How many transactions a rule gives their category, or for a rule that excludes their exclusion, and how
     * many their merchant name, as things stand.
     */
    public record RuleStanding(int decides, int names) {
        public static final RuleStanding NONE = new RuleStanding(0, 0);

        RuleStanding plus(RuleStanding other) {
            return new RuleStanding(decides + other.decides, names + other.names);
        }
    }

    /**
     * A transaction a rule acts on: it gives it its category or, a rule that excludes, its exclusion, or names
     * its merchant, or both.
     */
    public record RuleUse(Txn txn, boolean category, boolean excludes, boolean merchant) {}

    /**
     * One page of the transactions a rule acts on, and of all of them how many there are, how many it gives
     * their category and how many their merchant name.
     */
    public record RuleUses(List<RuleUse> rows, int count, int decides, int names) {}

    /** {@code rows} is null when the file was never parsed. */
    public record FileSummary(long id, String name, FileStatus status, String accountId, String accountName,
            String formatId, Instant receivedAt, Integer rows) {}

    public record FileStateChange(FileStatus status, Instant at, ChangeKind change, String accountName) {}

    /** {@code report} is null for a file that has none; {@code lines} are those its failed checks name. */
    public record FileDetail(FileSummary file, String archivePath, ImportReport report, CheckLines lines,
            List<FileStateChange> states) {}

    /**
     * A file as one of an import of several: {@code report} is null for a file that has none, and
     * {@code duplicate} says that this offer of it was one of bytes already held.
     */
    public record ImportedFile(FileSummary file, ImportReport report, boolean duplicate) {
        /** Whether this offer brought the file in. */
        public boolean imported() {
            return !duplicate && file.status() == FileStatus.ACCEPTED;
        }

        /** Whether the file was in already: accepted, and this offer a duplicate. One that is not in is neither. */
        public boolean held() {
            return duplicate && file.status() == FileStatus.ACCEPTED;
        }
    }

    /**
     * The files of an import of several, in the order imported, and how many of the transactions that the
     * ones it brought in added are current, posted and uncategorised now.
     */
    public record Imported(List<ImportedFile> files, int uncategorized) {}

    public Overview overview() {
        return db.read(sql -> {
            List<Txns.Summary> counts = txns.summary(sql, false);
            List<CurrentFile> all = files.currentAll(sql);
            return new Overview(
                    summaries(sql, counts, all).stream().filter(a -> a.active() || a.transactions() > 0).toList(),
                    counts.stream().mapToInt(Txns.Summary::count).sum(),
                    counts.stream().mapToInt(Txns.Summary::uncategorized).sum(), all.size(),
                    (int) all.stream().filter(f -> needsAttention(status(f))).count());
        });
    }

    public AccountList accounts() {
        return db.read(sql -> {
            List<CurrentFile> all = files.currentAll(sql);
            return new AccountList(summaries(sql, txns.summary(sql, false), all), (int) all.stream()
                    .filter(f -> needsAttention(status(f)) && f.state().value().accountId() == null).count());
        });
    }

    /** Every account in sort order with what the ledger and the files hold for it. */
    private List<AccountSummary> summaries(Sql sql, List<Txns.Summary> counts, List<CurrentFile> all) {
        Map<String, Txns.Summary> byAccount = counts.stream()
                .collect(Collectors.toMap(Txns.Summary::accountId, Function.identity()));
        List<AccountSummary> list = new ArrayList<>();
        for (Account a : accounts.all(sql)) {
            Txns.Summary s = byAccount.get(a.id());
            List<CurrentFile> own = all.stream().filter(f -> a.id().equals(f.state().value().accountId())).toList();
            Instant last = own.stream().filter(f -> status(f) == FileStatus.ACCEPTED)
                    .map(f -> f.file().file().receivedAt()).max(Comparator.naturalOrder()).orElse(null);
            list.add(new AccountSummary(a.id(), a.name(), a.type(), a.formatId(), a.active(),
                    s == null ? 0 : s.count(), s == null ? null : s.first(), s == null ? null : s.last(), last,
                    (int) own.stream().filter(f -> needsAttention(status(f))).count()));
        }
        return list;
    }

    private static FileStatus status(CurrentFile f) {
        return f.state().value().status();
    }

    private static boolean needsAttention(FileStatus status) {
        return status == FileStatus.FAILED || status == FileStatus.UNRECOGNIZED || status == FileStatus.NEEDS_ACCOUNT;
    }

    /** Active accounts in sort order; with a format, only those that read it. */
    public List<AccountChoice> accountChoices(String formatIdOrNull) {
        return db.read(sql -> accounts.all(sql).stream()
                .filter(a -> a.active() && (formatIdOrNull == null || a.formatId().equals(formatIdOrNull)))
                .map(a -> new AccountChoice(a.id(), a.name(), a.formatId())).toList());
    }

    public Optional<AccountChoice> account(String id) {
        return db.read(sql -> accounts.byId(sql, id).map(a -> new AccountChoice(a.id(), a.name(), a.formatId())));
    }

    /**
     * From the first to the last date of the transactions to show, of one account or all; empty when there
     * are none. Those hidden whole count only {@code withHidden}.
     */
    public Optional<Period> range(String accountIdOrNull, boolean withHidden) {
        List<Txns.Summary> s = db.read(sql -> txns.summary(sql, withHidden)).stream()
                .filter(x -> accountIdOrNull == null || x.accountId().equals(accountIdOrNull)).toList();
        return s.isEmpty() ? Optional.empty() : Optional.of(new Period(
                s.stream().map(Txns.Summary::first).min(Comparator.naturalOrder()).orElseThrow(),
                s.stream().map(Txns.Summary::last).max(Comparator.naturalOrder()).orElseThrow()));
    }

    /**
     * The newest date among the transactions of a category that show, of one account or all; empty when it
     * holds none.
     */
    public Optional<LocalDate> newestIn(long categoryId, String accountIdOrNull, boolean withHidden) {
        return db.read(sql -> txns.newest(sql,
                new Txns.Filter(null, null, accountIdOrNull, categoryId, null, withHidden)));
    }

    /** How many transactions with a copy showing each category holds, by id; a category with none is absent. */
    public Map<Long, Integer> categoryCounts() {
        return db.read(txns::categoryCounts);
    }

    /**
     * What each rule does to the transactions with a copy showing, by rule id; a rule that acts on none is
     * absent. A rule acts where it is the first to set the field and no manual decision sets it.
     */
    public Map<Long, RuleStanding> ruleStanding() {
        return db.read(sql -> {
            Map<Long, RuleStanding> out = new HashMap<>();
            Map<String, Categorizer.Resolved> resolved = categorizer.resolveAll(sql);
            for (Txns.Shown s : txns.shown(sql, Txns.Filter.ALL)) {
                Categorizer.Resolved r = resolved.get(s.txn().key());
                r.categoryRule().ifPresent(rule -> out.merge(rule.id(), new RuleStanding(1, 0), RuleStanding::plus));
                r.excludedRule().ifPresent(rule -> out.merge(rule.id(), new RuleStanding(1, 0), RuleStanding::plus));
                r.merchantRule().ifPresent(rule -> out.merge(rule.id(), new RuleStanding(0, 1), RuleStanding::plus));
            }
            return out;
        });
    }

    /**
     * The transactions with a copy showing that the rule acts on now, newest first, a page of them. Which
     * they are is not stored: the rules are tested on every transaction at each call, and the page is cut
     * from what they give, which is in the order of {@link Txns.Order#DATE}.
     */
    public RuleUses ruleUses(long ruleId, Page page) {
        record Use(Txns.Shown shown, boolean category, boolean excludes, boolean merchant) {
            boolean decides() {
                return category || excludes;
            }
        }
        return db.read(sql -> {
            Map<String, Categorizer.Resolved> resolved = categorizer.resolveAll(sql);
            List<Use> all = new ArrayList<>();
            for (Txns.Shown s : txns.shown(sql, Txns.Filter.ALL).reversed()) {
                Categorizer.Resolved r = resolved.get(s.txn().key());
                boolean category = r.categoryRule().filter(rule -> rule.id() == ruleId).isPresent();
                boolean excludes = r.excludedRule().filter(rule -> rule.id() == ruleId).isPresent();
                boolean merchant = r.merchantRule().filter(rule -> rule.id() == ruleId).isPresent();
                if (category || excludes || merchant) {
                    all.add(new Use(s, category, excludes, merchant));
                }
            }
            Labels labels = labels(sql);
            return new RuleUses(
                    page.of(all).stream()
                            .map(u -> new RuleUse(txn(sql, u.shown(), labels), u.category(), u.excludes(),
                                    u.merchant()))
                            .toList(),
                    all.size(), (int) all.stream().filter(Use::decides).count(),
                    (int) all.stream().filter(Use::merchant).count());
        });
    }

    /**
     * A page of the period's current transactions, filtered and sorted, with what all of them come to. The
     * sort by date is newest first, and the others go on by it where they tie (05 §12).
     */
    public TxnPage transactions(TxnQuery query, Page page) {
        return db.read(sql -> new TxnPage(rows(sql, query, page), totals(sql, query)));
    }

    /** Every transaction of the list, in its order. */
    public List<Txn> transactions(TxnQuery query) {
        return db.read(sql -> rows(sql, query, Page.WHOLE));
    }

    private List<Txn> rows(Sql sql, TxnQuery query, Page page) {
        Txns.Order order = new Txns.Order(switch (query.sort()) {
            case DATE -> Txns.Order.By.DATE;
            case AMOUNT -> Txns.Order.By.TOTAL;
            case MERCHANT -> query.statementText() ? Txns.Order.By.STATEMENT_TEXT : Txns.Order.By.MERCHANT;
            case KIND -> Txns.Order.By.KIND;
            case CATEGORY -> Txns.Order.By.CATEGORY;
            case ACCOUNT -> Txns.Order.By.ACCOUNT;
            case DESCRIPTION -> Txns.Order.By.DESCRIPTION;
        }, query.reversed());
        Labels labels = labels(sql);
        return txns.page(sql, query.filter(), query.find(), order, page.after(), page.size()).stream()
                .map(s -> txn(sql, s, labels)).toList();
    }

    private TxnTotals totals(Sql sql, TxnQuery query) {
        int count = 0;
        long counted = 0;
        int payingSides = 0;
        Map<Kind, Long> notCounted = new EnumMap<>(Kind.class);
        for (Txns.Sum sum : txns.sums(sql, query.filter(), query.find())) {
            count += sum.count();
            Kind kind = Kind.of(sum.source(), sum.category(), sum.excluded(), sum.credit());
            boolean counts = kind == Kind.CARD_PAYMENT ? query.counts(sum.cardSide()) : kind.spending();
            if (kind == Kind.CARD_PAYMENT && !sum.cardSide() && !counts) {
                payingSides += sum.count();
            } else if (kind != Kind.EXCLUDED && (query.oneKind() || counts)) {
                counted += sum.cents();
            } else {
                notCounted.merge(kind, sum.cents(), Long::sum);
            }
        }
        Set<String> keys = whatIf.keys();
        List<Txn> marked = keys.isEmpty() ? List.of() : marked(sql, query.filter(), query.find(), keys);
        return new TxnTotals(count, counted, notCounted, payingSides,
                new Marked((int) marked.stream().map(Txn::key).distinct().count(),
                        marked.stream().mapToLong(Txn::cents).sum()));
    }

    /**
     * The rows of the list of a period that are marked what if (03 §4.4), of every account, newest first: of
     * a marked transaction that is spread over months, the parts dated in the period. Without a mark anywhere
     * the database is not read.
     */
    public List<Txn> marked(Period period) {
        Set<String> keys = whatIf.keys();
        Txns.Filter all = new Txns.Filter(period.first(), period.last(), null, null, null, false);
        return keys.isEmpty() ? List.of() : db.read(sql -> marked(sql, all, Txns.Find.ANY, keys));
    }

    /**
     * What the month of {@code view} would have left without its marked spending (03 §4.4), made beside the
     * view, which stays as it is; empty when none of the month's transactions is marked.
     */
    public Optional<WhatIfMonth> withoutMarked(MonthView view) {
        List<Txn> marked = marked(Period.of(view.month()));
        if (marked.isEmpty()) {
            return Optional.empty();
        }
        Map<Long, Long> byCategory = new HashMap<>();
        marked.forEach(t -> byCategory.merge(t.category() == null ? null : t.category().id(), t.cents(),
                Long::sum));
        return Optional.of(WhatIfMonth.of(view, marked.size(), new CategoryTotals(byCategory)));
    }

    /** Of the transactions a filter lets through and {@code find} narrows to, those marked what if. */
    private List<Txn> marked(Sql sql, Txns.Filter filter, Txns.Find find, Set<String> keys) {
        Labels labels = labels(sql);
        return txns.ofKeys(sql, filter, find, keys).stream().map(s -> txn(sql, s, labels)).filter(Txn::whatIf)
                .toList();
    }

    /**
     * The spends that are spread over months and have a part in {@code from} or a later month, the one whose
     * last part is latest first.
     */
    public List<Spread> spread(YearMonth from) {
        return db.read(sql -> {
            Labels labels = labels(sql);
            List<Spread> out = new ArrayList<>();
            allocations.spread(sql).forEach((key, parts) -> {
                Txn t = txn(sql, txns.shownByKey(sql, key).orElseThrow(), labels);
                if (t.kind() == Kind.SPEND && !parts.getLast().month().isBefore(from)) {
                    out.add(new Spread(t, parts));
                }
            });
            out.sort(Comparator.comparing((Spread s) -> s.parts().getLast().date())
                    .thenComparing(s -> s.txn().date()).thenComparing(s -> s.txn().key()).reversed());
            return out;
        });
    }

    public Optional<TxnHistory> transaction(String key) {
        return db.read(sql -> {
            List<Stored<TxnVersion>> history = txns.history(sql, key);
            if (history.isEmpty()) {
                return Optional.empty();
            }
            List<Version> versions = new ArrayList<>();
            for (Stored<TxnVersion> v : history) {
                var change = changes.byId(sql, v.value().changeId()).orElseThrow();
                versions.add(new Version(v.value().op(), change.at(), change.kind(), change.fileId(),
                        change.fileId() == null ? null : fileName(sql, change.fileId())));
            }
            List<SourceLine> lines = sources.lines(sql, key).stream().map(l -> {
                var file = files.byId(sql, l.fileId()).orElseThrow().file();
                return new SourceLine(l.fileId(), file.originalName(), l.lineNo(), file.receivedAt());
            }).toList();
            TxnVersion newest = history.getLast().value();
            Labels labels = labels(sql);
            Reasons reasons = categorizer.reasons(sql);
            List<Decided> decisions = overrides.history(sql, key).stream().map(Stored::value).map(o -> {
                DecisionService.Decision d = DecisionService.decision(reasons, o);
                return new Decided(changes.byId(sql, o.changeId()).orElseThrow().at(), labels.category(d.categoryId()),
                        labels.category(d.excludedId()), d.merchant(), d.note(), d.hiddenCount(), d.spreadMonths());
            }).toList();
            Txns.Shown shown = txns.shownByKey(sql, key).orElse(null);
            if (shown == null) {
                return Optional.of(new TxnHistory(
                        unmarked(newest, newest.count(), null, categorizer.unclassified(sql, newest), null, labels),
                        false,
                        versions, lines, ByRules.NONE, decisions, List.of(), List.of()));
            }
            Txn txn = txn(sql, shown, labels);
            CardPayments.Payment alone = categorizer.paymentLeftAlone(sql, key).orElse(null);
            List<Txn> others = txn.paying() == null ? List.of() : alone.others().stream()
                    .map(other -> txn(sql, txns.shownByKey(sql, other).orElseThrow(), labels)).toList();
            return Optional.of(new TxnHistory(txn, true, versions, lines,
                    byRules(sql, shown.txn(), txn.classification(), alone, labels), decisions, others,
                    allocations.spread(sql).getOrDefault(key, List.of())));
        });
    }

    /** {@code alone} is the payment the transaction is with no manual category, null when it is none. */
    private ByRules byRules(Sql sql, TxnVersion txn, Classification now, CardPayments.Payment alone, Labels labels) {
        RuleEngine.Match match = categorizer.rulesFor(sql, txn);
        Classification left = categorizer.leftAlone(sql, txn, match, alone);
        // A decision that gives the reason alone keeps a transaction from being a payment, and a rule then gives
        // its category: that rule is said, though left to itself the transaction is a payment and has none.
        boolean ruled = left.source() == Classification.Source.RULE || now.source() == Classification.Source.RULE;
        Rule category = ruled ? match.category().orElseThrow() : null;
        Rule excluded = left.excluded() ? match.excluded().orElseThrow() : null;
        return new ByRules(category, category == null ? null : labels.category(category.spec().categoryId()),
                excluded, labels.category(left.excludedId()), match.merchant().orElse(null),
                alone == null ? null : labels.paid(alone.paidAccount(), txn.accountId()), left.moneyIn());
    }

    /**
     * The categories a transaction's category form offers, likeliest first: its current one, then those most
     * used for the other transactions with its merchant text, then the rest in category order. Archived ones
     * are left out, and so are those of kind excluded: one is a reason, which excluding gives, and no
     * category.
     */
    public CategoryChoices categoryChoices(Txn t) {
        return db.read(sql -> {
            List<Long> likely = new ArrayList<>();
            if (t.category() != null) {
                likely.add(t.category().id());
            }
            likely.addAll(classes.categoriesUsedWith(sql, t.merchantHint(),
                    t.merchantHint().isBlank() ? t.description() : null, t.key()));
            Map<Long, Category> rest = new LinkedHashMap<>();
            categories.all(sql).stream().filter(c -> !c.archived() && c.kind() != CategoryKind.EXCLUDED)
                    .forEach(c -> rest.put(c.id(), c));
            List<Category> out = new ArrayList<>();
            likely.stream().map(rest::remove).filter(c -> c != null).forEach(out::add);
            int head = out.size();
            out.addAll(rest.values());
            return new CategoryChoices(out, head);
        });
    }

    /** Every file, newest received first. */
    public List<FileSummary> files() {
        return db.read(sql -> {
            Map<String, String> names = names(sql);
            return files.currentAll(sql).stream().map(f -> summary(f, names))
                    .sorted(Comparator.comparing(FileSummary::receivedAt).thenComparing(FileSummary::id).reversed())
                    .toList();
        });
    }

    public Optional<FileDetail> file(long id) {
        return db.read(sql -> files.current(sql, id).map(f -> {
            Map<String, String> names = names(sql);
            List<FileStateChange> states = new ArrayList<>();
            for (Stored<FileState> s : files.states(sql, id)) {
                var change = changes.byId(sql, s.value().changeId()).orElseThrow();
                states.add(new FileStateChange(s.value().status(), change.at(), change.kind(),
                        s.value().accountId() == null ? null : names.get(s.value().accountId())));
            }
            String stored = f.state().value().reportJson();
            ImportReport report = stored == null ? null : ImportReport.fromJson(stored);
            return new FileDetail(summary(f, names), f.file().file().path(), report, lines(f.file(), report), states);
        }));
    }

    /**
     * The files with these ids as one import of several (02 §7), an id for each time its file was sent;
     * empty when an id is of no file. Which of them were duplicates is read from the log: the newest offers of
     * a file that it marks as duplicates are the last of the times the file is listed.
     */
    public Optional<Imported> imported(List<Long> fileIds) {
        return db.read(sql -> {
            Map<String, String> names = names(sql);
            Map<Long, Integer> listed = new HashMap<>();
            List<ImportedFile> out = new ArrayList<>();
            for (long id : fileIds) {
                Optional<CurrentFile> file = files.current(sql, id);
                if (file.isEmpty()) {
                    return Optional.empty();
                }
                String stored = file.get().state().value().reportJson();
                int firstDuplicate = Collections.frequency(fileIds, id) - duplicateOffers(sql, id);
                out.add(new ImportedFile(summary(file.get(), names),
                        stored == null ? null : ImportReport.fromJson(stored),
                        listed.merge(id, 1, Integer::sum) > firstDuplicate));
            }
            Set<Long> imported = out.stream().filter(ImportedFile::imported).map(f -> f.file().id())
                    .collect(Collectors.toSet());
            return Optional.of(new Imported(out, txns.uncategorizedAddedBy(sql, imported)));
        });
    }

    /** How many of the newest offers of a file, counted back from the last, were duplicates. */
    private int duplicateOffers(Sql sql, long fileId) {
        List<ChangeEntry> newestFirst = changes.offers(sql, fileId).reversed();
        int n = 0;
        while (n < newestFirst.size() && newestFirst.get(n).detail(ChangeDetail.Import.class).duplicate()) {
            n++;
        }
        return n;
    }

    /** The archived file is read only when a failed check names a line of it. */
    private CheckLines lines(ImportFile file, ImportReport report) {
        List<Check> naming = report == null ? List.of()
                : report.checks().stream().filter(c -> !c.passed() && c.lineNo() != null).toList();
        if (naming.isEmpty()) {
            return new CheckLines.Shown(List.of());
        }
        return switch (Archived.read(archive, file, LOG)) {
            case Archived.Intact(byte[] bytes) -> new CheckLines.Shown(naming.stream()
                    .map(c -> new CheckLines.Named(c, Excerpt.of(bytes, c.lineNo()))).toList());
            case Archived.Lost lost -> lost;
        };
    }

    /** How many current transactions withdrawing the file would remove; 0 unless it is accepted. */
    public int removedByWithdrawal(long fileId) {
        return db.read(sql -> files.current(sql, fileId)
                .filter(f -> f.state().value().status() == FileStatus.ACCEPTED)
                .map(f -> ledger.previewWithout(sql, f.state().value().accountId(), fileId).removes())
                .orElse(0));
    }

    private FileSummary summary(CurrentFile f, Map<String, String> names) {
        FileState s = f.state().value();
        ImportReport report = s.reportJson() == null ? null : ImportReport.fromJson(s.reportJson());
        return new FileSummary(f.file().id(), f.file().file().originalName(), s.status(), s.accountId(),
                s.accountId() == null ? null : names.get(s.accountId()), s.formatId(), f.file().file().receivedAt(),
                report == null || report.rows() == null ? null : report.rows().total());
    }

    private String fileName(Sql sql, long fileId) {
        return files.byId(sql, fileId).orElseThrow().file().originalName();
    }

    private Map<String, String> names(Sql sql) {
        return accounts.all(sql).stream().collect(Collectors.toMap(Account::id, Account::name));
    }

    /** Account names by id and categories by id. */
    private record Labels(Map<String, String> accounts, Map<Long, Category> categories) {
        String account(String id) {
            return accounts.getOrDefault(id, id);
        }

        /** The category of an id, null for none. */
        Category category(Long id) {
            return id == null ? null : categories.get(id);
        }

        /** The card {@code paidAccount} as a payment on the account {@code accountId} names it. */
        PaidCard paid(String paidAccount, String accountId) {
            return new PaidCard(paidAccount, account(paidAccount), paidAccount.equals(accountId));
        }
    }

    private Labels labels(Sql sql) {
        return new Labels(names(sql), categories.all(sql).stream()
                .collect(Collectors.toMap(Category::id, Function.identity())));
    }

    /** A current transaction, marked what if when it has a mark and can have one. */
    private Txn txn(Sql sql, Txns.Shown s, Labels labels) {
        Txn t = unmarked(s.txn(), s.copies(), s.note(),
                s.classification() != null ? s.classification() : categorizer.unclassified(sql, s.txn()), s.part(),
                labels);
        return t.canBeMarked() && whatIf.holds(t.key()) ? t.marked() : t;
    }

    private Txn unmarked(TxnVersion v, int copies, String note, Classification c, Part part, Labels labels) {
        return new Txn(v.key(), v.accountId(), labels.account(v.accountId()),
                v.status(), v.date(), v.amountCents(), v.count(), copies, v.description(), v.merchantHint(), c,
                labels.category(c.categoryId()), labels.category(c.excludedId()),
                c.payment() ? labels.paid(c.paidAccount(), v.accountId()) : null, note, false, part);
    }
}
