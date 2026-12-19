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

import static budget.core.model.Words.word;

import budget.core.app.AssistService;
import budget.core.app.BrowseService;
import budget.core.app.BrowseService.FileDetail;
import budget.core.app.BrowseService.Imported;
import budget.core.app.BrowseService.Search;
import budget.core.app.BrowseService.Sort;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.BudgetService;
import budget.core.app.CategoryService;
import budget.core.app.ConfigExportService;
import budget.core.app.ImportReport;
import budget.core.app.ImportReport.Outcome;
import budget.core.app.IngestService;
import budget.core.app.IngestService.Upload;
import budget.core.app.IngestService.Uploaded;
import budget.core.app.Page;
import budget.core.app.ReparseService;
import budget.core.app.Services;
import budget.core.budget.Period;
import budget.core.classify.Category;
import budget.core.classify.Kind;
import budget.core.classify.NoCategory;
import budget.core.model.DomainException;
import budget.core.model.FileStatus;
import budget.core.view.Call;
import budget.core.view.CallNav;
import budget.core.view.ClientContext;
import budget.core.view.Message;
import budget.core.view.Screen;
import budget.core.view.UiResult;
import budget.core.view.forms.ImportForms;
import budget.core.view.forms.SortForm;
import budget.core.view.forms.TxnSearchForm;
import budget.core.view.screens.AccountsScreen;
import budget.core.view.screens.ClaudeNote;
import budget.core.view.screens.Ending;
import budget.core.view.screens.HomeScreen;
import budget.core.view.screens.ImportScreen;
import budget.core.view.screens.ImportedScreen;
import budget.core.view.screens.ImportsScreen;
import budget.core.view.screens.Labels;
import budget.core.view.screens.Paging;
import budget.core.view.screens.TransactionScreen;
import budget.core.view.screens.TransactionsScreen;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Every UI method, built over the services. A {@code screen.*} call answers {@code push} unless its params say
 * {@code "nav": "replace"} ({@link CallNav}), which the core writes into sort, month and filter calls.
 * {@code import.assign}, {@code import.withdraw} and {@code import.reparse} answer with their form until the
 * submit adds {@code values}; so do the decisions on a transaction, which are in {@link TxnMethods}. The rules
 * are in {@link RuleMethods}, the categories in
 * {@link CategoryMethods}, the budgets and the spending report in {@link BudgetMethods}, the export and
 * apply of what the user authored in {@link ConfigMethods}, and Claude's job and what it suggested in
 * {@link AssistMethods}.
 */
public final class UiMethods {
    private static final String NO_FILE = "There is no such file.";

    private final BrowseService browse;
    private final IngestService ingest;
    private final CategoryService categories;
    private final BudgetService budgets;
    private final ReparseService reparse;
    private final TxnMethods decisions;
    private final RuleMethods rules;
    private final CategoryMethods categoryMethods;
    private final BudgetMethods budgetMethods;
    private final ConfigMethods configMethods;
    private final AssistMethods assistMethods;
    private final ReviewMethods reviewMethods;
    private final AssistService assist;
    private final ClaudeChoices choices;
    private final Clock clock;
    private final Optional<Ending> ending;
    private final Pages pages;
    private final HomeScreen home;
    private final TransactionScreen transaction;
    private final ImportsScreen imports;
    private final ImportScreen report;
    private final ImportedScreen several;
    private final AccountsScreen accounts;

    /** {@code ending} is what the dashboard is to say is ending, when whoever starts the core knows of it. */
    public UiMethods(Services services, ConfigExportService export, ReparseService reparse, Clock clock,
            int pageSize, Optional<Ending> ending) {
        this.browse = services.browse();
        this.ingest = services.ingest();
        this.categories = services.categories();
        this.budgets = services.budgets();
        this.reparse = reparse;
        this.decisions = new TxnMethods(browse, categories, services.decisions(), services.whatIf());
        this.pages = new Pages(pageSize);
        this.assist = services.assist();
        this.choices = new ClaudeChoices(assist);
        this.rules = new RuleMethods(browse, categories, services.rules(), assist, services.review(),
                clock.getZone(), pages);
        this.reviewMethods = new ReviewMethods(services.review(), assist, choices, categories, services.rules(),
                pages);
        this.categoryMethods = new CategoryMethods(browse, categories);
        this.budgetMethods = new BudgetMethods(browse, budgets, categories, clock);
        this.configMethods = new ConfigMethods(export, services.config(), clock, pages);
        this.assistMethods = new AssistMethods(assist, choices, categories, services.rules(), rules,
                this::transaction, decisions::categorizeForm, reviewMethods::unshown);
        this.accounts = new AccountsScreen(clock.getZone());
        this.clock = clock;
        this.ending = ending;
        this.home = new HomeScreen(clock.getZone());
        this.transaction = new TransactionScreen(clock.getZone());
        this.imports = new ImportsScreen(clock.getZone());
        this.report = new ImportScreen(clock.getZone());
        this.several = new ImportedScreen(clock.getZone());
    }

    public static MethodRegistry registry(Services services, ConfigExportService export, ReparseService reparse,
            Clock clock, Optional<Ending> ending) {
        return new UiMethods(services, export, reparse, clock, Page.SIZE, ending).registry();
    }

    /** The dashboard of a period, or without {@code from} and {@code to} of the current month. */
    public record HomeParams(String from, String to, CallNav nav) {
        public HomeParams {
            UiMethods.period(from, to);
        }
    }

    /** {@code from} and {@code to} are the period the dashboard shows; {@code values} is the range form's submit. */
    public record HomeRange(String from, String to, RangeValues values) {
        public HomeRange {
            require(UiMethods.period(from, to) != null, "from and to");
        }
    }

    /**
     * The row a list of transactions is opened from: an account, a category, or on a budget or a report a
     * category, what is uncategorised or everything, from one date to another.
     */
    public record ListRef(String account, Long category, Boolean uncategorized, String from, String to) {
        public ListRef {
            UiMethods.period(from, to);
        }

        Period period() {
            return UiMethods.period(from, to);
        }
    }

    /**
     * The period that params or a ref name (03 §4.3): {@code from} and {@code to}, each a date as
     * {@code 2026-03-09} and both or neither; null when they name none.
     */
    static Period period(String from, String to) {
        if ((from == null) != (to == null)) {
            throw new IllegalArgumentException("from and to come together");
        }
        return from == null ? null : new Period(LocalDate.parse(from), LocalDate.parse(to));
    }

    /** What was typed into a field of a form, without the spaces around it; empty when the field was not sent. */
    static String text(String typed) {
        return typed == null ? "" : typed.strip();
    }

    /** The constant that {@code word} names (as {@link budget.core.model.Words#word} spells it). */
    static <E extends Enum<E>> E named(E[] constants, String word) {
        return Arrays.stream(constants).filter(c -> word(c).equals(word)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("there is no " + word));
    }

    /**
     * {@code sort} is the name of the column the list is in the order of, and {@code reversed} says that order
     * is the other way round. {@code search} says the list is what a search found, and only then can
     * {@code kind}, the word of a kind (03 §5.5), and {@code amountFrom} and {@code amountTo}, cents without a
     * sign, narrow it.
     */
    public record TxnsParams(String from, String to, String account, Long category, Boolean uncategorized,
            Boolean payments, Boolean moneyIn, Boolean hidden, String q, String sort, Boolean reversed,
            Boolean statementText, Boolean search, String kind, Long amountFrom, Long amountTo, ListRef ref,
            CallNav nav) {
        public TxnsParams {
            UiMethods.period(from, to);
            if (sort != null) {
                named(Sort.values(), sort);
            }
            sought(search, kind, amountFrom, amountTo);
            List<NoCategory> reasons = reasons(uncategorized, payments, moneyIn, ref);
            if (reasons.size() + (category != null || (ref != null && ref.category() != null) ? 1 : 0) > 1) {
                throw new IllegalArgumentException(
                        "category, uncategorized, payments and money_in exclude each other");
            }
        }

        /** The reasons to have no category that the flags name, its own and the row's. */
        private static List<NoCategory> reasons(Boolean uncategorized, Boolean payments, Boolean moneyIn,
                ListRef ref) {
            List<NoCategory> named = new ArrayList<>();
            if (Boolean.TRUE.equals(uncategorized) || (ref != null && Boolean.TRUE.equals(ref.uncategorized()))) {
                named.add(NoCategory.UNCATEGORIZED);
            }
            if (Boolean.TRUE.equals(payments)) {
                named.add(NoCategory.PAYMENTS);
            }
            if (Boolean.TRUE.equals(moneyIn)) {
                named.add(NoCategory.MONEY_IN);
            }
            return named;
        }

        /** The period the params name, else the row's; null when neither names one. */
        Period period() {
            Period own = UiMethods.period(from, to);
            return own != null || ref == null ? own : ref.period();
        }

        /** The one reason to have no category that the flags name, null when none does. */
        NoCategory noCategory() {
            return reasons(uncategorized, payments, moneyIn, ref).stream().findFirst().orElse(null);
        }

        /** What only a search narrows by; null when the list is no search. */
        Search sought() {
            return sought(search, kind, amountFrom, amountTo);
        }

        private static Search sought(Boolean search, String kind, Long amountFrom, Long amountTo) {
            if (!Boolean.TRUE.equals(search)) {
                if (kind != null || amountFrom != null || amountTo != null) {
                    throw new IllegalArgumentException("kind, amount_from and amount_to come with search");
                }
                return null;
            }
            return new Search(kind == null ? null : named(Kind.values(), kind), amountFrom, amountTo);
        }
    }

    /**
     * {@code screen} is the params of the list the search form is opened from, as the core writes them, or
     * from the dashboard its period alone; {@code values} is the form's submit.
     */
    public record TxnsSearch(TxnsParams screen, SearchValues values) {
        public TxnsSearch {
            require(screen != null, "screen");
        }
    }

    /** What the sort form submits: {@code column} is the name of a column of the list. */
    public record SortValues(String column, Boolean reversed) {
        public SortValues {
            require(column != null, "column");
            named(Sort.values(), column);
        }
    }

    /** {@code screen} is the list's own params as the core writes them; {@code values} is the sort form's submit. */
    public record TxnsSort(TxnsParams screen, SortValues values) {
        public TxnsSort {
            require(screen != null, "screen");
        }
    }

    /** {@code screen} is the list's own params as the core writes them; {@code values} is the range form's submit. */
    public record TxnsRange(TxnsParams screen, RangeValues values) {
        public TxnsRange {
            require(screen != null, "screen");
        }
    }

    /** The list's {@code more} call (05 §12): the screen's own params as the core writes them, and where to go on. */
    public record TxnsMore(String from, String to, String account, Long category, Boolean uncategorized,
            Boolean payments, Boolean moneyIn, Boolean hidden, String q, String sort, Boolean reversed,
            Boolean statementText, Boolean search, String kind, Long amountFrom, Long amountTo, Integer after) {
        public TxnsMore {
            require(from != null, "from and to");
            require(sort != null, "sort");
            new TxnsParams(from, to, account, category, uncategorized, payments, moneyIn, hidden, q, sort,
                    reversed, statementText, search, kind, amountFrom, amountTo, null, null);
        }

        TxnsParams screen() {
            return new TxnsParams(from, to, account, category, uncategorized, payments, moneyIn, hidden, q, sort,
                    reversed, statementText, search, kind, amountFrom, amountTo, null, null);
        }
    }

    /** A view of the transactions with the names of what narrows it; each is null when it does not. */
    private record Listing(TxnQuery query, String accountName, Category category) {}

    public record TxnRef(String txn) {
        public TxnRef {
            require(txn != null, "txn");
        }
    }

    public record TxnParams(TxnRef ref) {
        public TxnParams {
            require(ref != null, "ref");
        }
    }

    public record FileRef(Long file) {
        public FileRef {
            require(file != null, "file");
        }
    }

    /** {@code values} is the confirmation's submit, an empty object. */
    public record FileParams(FileRef ref, Map<String, Object> values) {
        public FileParams {
            require(ref != null, "ref");
        }
    }

    /** A confirmation that is about no row: {@code values} is its submit, an empty object. */
    public record ConfirmParams(Map<String, Object> values) {}

    public record AssignValues(String account) {}

    public record AssignParams(FileRef ref, AssignValues values) {
        public AssignParams {
            require(ref != null, "ref");
        }
    }

    public record UploadFile(String name, String dataB64) {
        public UploadFile {
            require(name != null && !name.isBlank() && dataB64 != null, "file");
            Base64.getDecoder().decode(dataB64);
        }

        byte[] bytes() {
            return Base64.getDecoder().decode(dataB64);
        }
    }

    public record UploadValues(List<UploadFile> files, String model, String effort, String timeoutSeconds,
            String maxTransactions) {
        ClaudeChoices.Sent claude() {
            return new ClaudeChoices.Sent(model, effort, timeoutSeconds, maxTransactions);
        }
    }

    public record UploadParams(UploadValues values) {}

    public record ImportedParams(List<Long> files) {
        public ImportedParams {
            require(files != null && !files.isEmpty() && !files.contains(null), "files");
        }
    }

    private static void require(boolean ok, String what) {
        if (!ok) {
            throw new IllegalArgumentException(what + " is required");
        }
    }

    public MethodRegistry registry() {
        List<RpcMethod<?>> methods = new ArrayList<>(List.of(
                RpcMethod.of(HomeScreen.METHOD, HomeParams.class, this::home),
                RpcMethod.of(HomeScreen.RANGE_FORM, HomeRange.class, this::homeRange),
                RpcMethod.of(TransactionsScreen.METHOD, TxnsParams.class, this::transactions),
                RpcMethod.of(Paging.more(TransactionsScreen.METHOD), TxnsMore.class, this::moreTransactions),
                RpcMethod.of(TransactionsScreen.SEARCH_FORM, TxnsSearch.class, this::search),
                RpcMethod.of(TransactionsScreen.RANGE_FORM, TxnsRange.class, this::range),
                RpcMethod.of(TransactionsScreen.SORT_FORM, TxnsSort.class, this::sort),
                RpcMethod.of(TransactionScreen.METHOD, TxnParams.class, p -> transaction(p.ref().txn())),
                RpcMethod.of(ImportsScreen.METHOD, NoParams.class, p -> UiResult.push(
                        imports.build(browse.files(), reparse.newer(), reparse.last()))),
                RpcMethod.of(ImportScreen.METHOD, FileParams.class, p -> UiResult.push(report(file(p.ref())))),
                RpcMethod.of(AccountsScreen.METHOD, NoParams.class,
                        p -> UiResult.push(accounts.build(browse.accounts(), clock.instant()))),
                RpcMethod.of("import.form", NoParams.class, p -> UiResult.none().withForm(
                        ImportForms.upload(null, choices.fields(ClaudeChoices.Sent.NOTHING, Map.of(), true)))),
                RpcMethod.of("import.upload", UploadParams.class, this::upload),
                RpcMethod.of(ImportedScreen.METHOD, ImportedParams.class, p -> UiResult.push(imported(
                        browse.imported(p.files()).orElseThrow(() -> new DomainException(NO_FILE))))),
                RpcMethod.of("import.assign", AssignParams.class, this::assign),
                RpcMethod.of("import.withdraw", FileParams.class, this::withdraw),
                RpcMethod.of("import.reparse", ConfirmParams.class, this::reparse)));
        methods.addAll(decisions.methods());
        methods.addAll(rules.methods());
        methods.addAll(categoryMethods.methods());
        methods.addAll(budgetMethods.methods());
        methods.addAll(configMethods.methods());
        methods.addAll(assistMethods.methods());
        methods.addAll(reviewMethods.methods());
        return new MethodRegistry(methods);
    }

    private UiResult transaction(String key) {
        return UiResult.push(transaction.build(browse.transaction(key)
                .orElseThrow(() -> new DomainException(TxnMethods.NO_TRANSACTION))));
    }

    /**
     * The dashboard of the period named, and without one of the current month: the clock's, or the newest
     * month with a transaction when that is earlier.
     */
    private UiResult home(HomeParams p, ClientContext client) {
        Period named = period(p.from(), p.to());
        return home(named != null ? named : Period.of(budgetMethods.current()), named != null, p.nav(), client);
    }

    /**
     * A calendar month is shown by its budget, and looks ahead when it is the current month, which is where
     * looking ahead starts (03 §4.2); any other period by the report the spending screen shows of it. What is
     * ending leads either, before what is said of Claude.
     */
    private UiResult home(Period period, boolean chosen, CallNav nav, ClientContext client) {
        HomeScreen.Figures figures;
        if (period.isMonth()) {
            YearMonth month = YearMonth.from(period.first());
            figures = new HomeScreen.OfMonth(budgets.month(month),
                    month.equals(budgetMethods.current()) ? budgets.ahead(month, HomeScreen.AHEAD) : null);
        } else {
            figures = new HomeScreen.Over(budgets.over(period, LocalDate.now(clock)));
        }
        Screen dashboard = ClaudeNote.onDashboard(home.build(browse.overview(), figures,
                budgetMethods.uncategorized(period), browse.range(null, false).orElse(null), chosen, client.size(),
                assist.offers()), assist.said());
        return UiResult.shown(nav, ending.map(e -> e.on(dashboard, clock)).orElse(dashboard));
    }

    /** The dashboard of the period chosen, in place of the one the form was opened from. */
    private UiResult homeRange(HomeRange p, ClientContext client) {
        Period shown = period(p.from(), p.to());
        return RangeValues.choose(p.values(), shown, LocalDate.now(clock),
                Call.of(HomeScreen.RANGE_FORM, Labels.in(shown)), null,
                chosen -> home(chosen, true, CallNav.REPLACE, client));
    }

    private UiResult transactions(TxnsParams p) {
        return shown(listing(p), p.nav());
    }

    private UiResult shown(Listing l, CallNav nav) {
        TxnQuery q = l.query();
        Period reach = browse.range(q.accountId(), q.withHidden()).orElse(null);
        Page page = pages.first();
        return UiResult.shown(nav, TransactionsScreen.build(q, l.accountName(), l.category(), reach,
                browse.transactions(q, page), page, !browse.marked(q.period()).isEmpty(), assist.offers()));
    }

    /** The same view over the period chosen, in place of the list the form was opened from. */
    private UiResult range(TxnsRange p) {
        Listing l = listing(p.screen());
        return RangeValues.choose(p.values(), l.query().period(), LocalDate.now(clock),
                TransactionsScreen.choosing(l.query()), null,
                chosen -> shown(new Listing(l.query().withPeriod(chosen), l.accountName(), l.category()),
                        CallNav.REPLACE));
    }

    /** The form that chooses the list's order; with {@code values}, the list in that order, in its place. */
    private UiResult sort(TxnsSort p) {
        Listing l = listing(p.screen());
        if (p.values() == null) {
            return UiResult.none().withForm(SortForm.build(l.query(), TransactionsScreen.sorting(l.query())));
        }
        TxnQuery sorted = l.query().withSort(named(Sort.values(), p.values().column()),
                Boolean.TRUE.equals(p.values().reversed()));
        return shown(new Listing(sorted, l.accountName(), l.category()), CallNav.REPLACE);
    }

    private UiResult moreTransactions(TxnsMore p) {
        Page page = pages.after(p.after());
        TxnQuery q = listing(p.screen()).query();
        return TransactionsScreen.more(q, browse.transactions(q, page), page);
    }

    /**
     * The search form of the view that {@code screen} names; with {@code values}, the list of what they find,
     * in place of the list the form was opened from or on top of any other screen, or the form again, as it
     * was filled in, with what is wrong beside the field it is wrong in. The form offers the active
     * categories, and the one chosen even if it is archived.
     */
    private UiResult search(TxnsSearch p) {
        TxnQuery shown = listing(p.screen()).query();
        CallNav nav = p.screen().nav();
        Map<String, String> errors = new LinkedHashMap<>();
        TxnQuery found = p.values() == null ? null : p.values().found(shown, browse::range, errors);
        if (found != null) {
            return shown(named(found), nav);
        }
        TxnSearchForm.Draft draft = p.values() == null ? TxnSearchForm.Draft.of(shown) : p.values().draft();
        List<Category> offered = categories.all().stream()
                .filter(c -> !c.archived() || Long.toString(c.id()).equals(draft.category())).toList();
        return UiResult.none().withForm(TxnSearchForm.build(draft, TransactionsScreen.searching(shown, nav),
                browse.accountChoices(null), offered, errors));
    }

    /** The view the params name. */
    private Listing listing(TxnsParams p) {
        String account = p.account() != null ? p.account() : p.ref() == null ? null : p.ref().account();
        Long categoryId = p.category() != null ? p.category() : p.ref() == null ? null : p.ref().category();
        boolean hidden = Boolean.TRUE.equals(p.hidden());
        String accountId = account == null || account.isBlank() ? null : account;
        Period period = p.period() != null ? p.period()
                : Period.of(newest(categoryId, accountId, hidden).map(YearMonth::from).orElse(YearMonth.now(clock)));
        Sort sort = p.sort() == null ? Sort.DATE : named(Sort.values(), p.sort());
        return named(new TxnQuery(period, accountId, categoryId, p.noCategory(), hidden,
                p.q() == null || p.q().isBlank() ? null : p.q().strip(), sort, Boolean.TRUE.equals(p.reversed()),
                Boolean.TRUE.equals(p.statementText()), p.sought()));
    }

    /** The view with the names of the account and the category it is narrowed to. */
    private Listing named(TxnQuery q) {
        String accountName = q.accountId() == null ? null : browse.account(q.accountId())
                .orElseThrow(() -> new DomainException("There is no account " + q.accountId() + ".")).name();
        Category category = q.categoryId() == null ? null : categories.required(q.categoryId());
        return new Listing(q, accountName, category);
    }

    /**
     * The date a view without a period starts at: the newest there is, and for a view narrowed to a category
     * the newest that category holds, so that opening a category does not land on an empty month.
     */
    private Optional<LocalDate> newest(Long categoryId, String accountId, boolean hidden) {
        Optional<LocalDate> held = categoryId == null ? Optional.empty()
                : browse.newestIn(categoryId, accountId, hidden);
        return held.or(() -> browse.range(accountId, hidden).map(Period::last));
    }

    private FileDetail file(FileRef ref) {
        return browse.file(ref.file()).orElseThrow(() -> new DomainException(NO_FILE));
    }

    /** A file's report, with what there is to say of Claude about its import. */
    private Screen report(FileDetail d) {
        return ClaudeNote.onReport(report.build(d), assist.said(List.of(d.file().id())));
    }

    private Screen imported(Imported all) {
        return ClaudeNote.onReport(several.build(all),
                assist.said(all.files().stream().map(f -> f.file().id()).toList()));
    }

    /**
     * One file answers its own report; several answer the one report over those that have one (02 §7). What
     * the upload brought in and left without a category Claude is asked about, as a job (03 §7.1), run with
     * what the form chose (the model, the effort, the time limit, how many transactions at most); an upload
     * that sends none of them leaves that choice as it is. A
     * file that was refused is named in the message with the reason, and when every one was, that is the
     * error. The answer carries a warning unless every file sent is accepted now, whether this upload brought
     * it in or its bytes were held: a client that shows no screen goes by that.
     */
    private UiResult upload(UploadParams p) {
        List<UploadFile> sent = p.values() == null || p.values().files() == null ? List.of() : p.values().files();
        ClaudeChoices.Sent chosen = p.values() == null ? ClaudeChoices.Sent.NOTHING : p.values().claude();
        Map<String, String> errors = choices.errors(chosen);
        if (sent.isEmpty() || !errors.isEmpty()) {
            return UiResult.none().withForm(ImportForms.upload(sent.isEmpty() ? ImportForms.NO_FILES : null,
                    choices.fields(chosen, errors, true)));
        }
        choices.choose(chosen);
        List<Long> reported = new ArrayList<>();
        List<Long> broughtIn = new ArrayList<>();
        List<String> refused = new ArrayList<>();
        boolean duplicate = false;
        for (Uploaded u : ingest.upload(sent.stream().map(f -> new Upload(f.name(), f.bytes())).toList())) {
            switch (u) {
                case Uploaded.Reported(ImportReport r) -> {
                    reported.add(r.file().id());
                    duplicate = r.outcome() == Outcome.DUPLICATE;
                    if (r.outcome() == Outcome.ACCEPTED) {
                        broughtIn.add(r.file().id());
                    }
                }
                case Uploaded.Refused(String name, String why) -> refused.add(ImportForms.refused(name, why));
            }
        }
        if (reported.isEmpty()) {
            throw new DomainException(String.join(" ", refused));
        }
        assist.afterImport(broughtIn);
        if (sent.size() == 1) {
            FileDetail d = browse.file(reported.getFirst()).orElseThrow();
            UiResult pushed = UiResult.push(report(d));
            Instant received = d.file().receivedAt();
            if (d.file().status() != FileStatus.ACCEPTED) {
                return pushed.withMessage(Message.warn(duplicate
                        ? ImportForms.sentBefore(received, clock.getZone(), d.file().status())
                        : ImportForms.notImported(d.file().status())));
            }
            return duplicate ? pushed.withMessage(Message.info(ImportForms.duplicate(received, clock.getZone())))
                    : pushed;
        }
        Imported all = browse.imported(reported).orElseThrow();
        long left = refused.size()
                + all.files().stream().filter(f -> f.file().status() != FileStatus.ACCEPTED).count();
        UiResult pushed = UiResult.push(imported(all));
        if (left > 0) {
            refused.addFirst(ImportForms.notImported(left, sent.size()));
            return pushed.withMessage(Message.warn(String.join(" ", refused)));
        }
        return pushed;
    }

    private UiResult assign(AssignParams p) {
        FileDetail d = file(p.ref());
        if (d.file().status() != FileStatus.NEEDS_ACCOUNT) {
            throw new DomainException(ImportForms.notWaiting(d.file().status()));
        }
        String formatId = d.report().format().id();
        String account = p.values() == null ? null : p.values().account();
        if (account == null || account.isBlank()) {
            return UiResult.none().withForm(ImportForms.assign(d.file(), formatId, browse.accountChoices(formatId),
                    p.values() == null ? null : ImportForms.NO_ACCOUNT));
        }
        if (ingest.assign(d.file().id(), account).outcome() == Outcome.ACCEPTED) {
            assist.afterImport(List.of(d.file().id()));
        }
        return UiResult.reload();
    }

    private UiResult withdraw(FileParams p) {
        FileDetail d = file(p.ref());
        if (d.file().status() != FileStatus.ACCEPTED) {
            throw new DomainException(ImportForms.notAccepted(d.file().status()));
        }
        if (p.values() == null) {
            return UiResult.none().withForm(ImportForms.withdraw(d.file(), browse.removedByWithdrawal(d.file().id())));
        }
        int removed = ingest.withdraw(d.file().id()).removes();
        return UiResult.said(ImportForms.withdrawn(removed));
    }

    /** The form reads every file to say what would change; the screen it is over says the rest once it is done. */
    private UiResult reparse(ConfirmParams p) {
        if (p.values() == null) {
            return UiResult.none().withForm(ImportForms.reparse(reparse.preview()));
        }
        return UiResult.said(ImportForms.reparsed(reparse.reparse()));
    }

}
