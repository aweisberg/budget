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

import static budget.core.model.LogParams.plain;

import budget.core.app.AssistService.About;
import budget.core.app.AssistService.Round;
import budget.core.assist.Asked.Looked;
import budget.core.assist.Prompts;
import budget.core.assist.ReviewAnswer;
import budget.core.assist.ReviewAnswer.Change;
import budget.core.assist.ReviewAnswer.Suggestion;
import budget.core.assist.Reviewed;
import budget.core.assist.Reviewed.ReviewedRule;
import budget.core.assist.Reviewed.ReviewedTxn;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.ingest.Status;
import budget.core.model.DomainException;
import budget.core.store.Account;
import budget.core.store.Db;
import budget.core.store.Sql;
import budget.core.store.Stores;
import budget.core.store.Txns;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The review of all rules (03 §7.1): has Claude read every rule against a period of transactions, in the one
 * job {@link AssistService} runs, and holds what that came to until the user applies or dismisses it. A
 * review is in memory only, as a proposal is, and a new one takes the place of one that waits.
 *
 * <p>What a suggestion would change is counted by {@link ConfigApplyService#effects}, the planner that
 * applying a file uses, and what is accepted is written by {@link RuleService#rewrite} as ordinary rule
 * edits.
 */
public final class ReviewService {
    /**
     * As many transactions as a review is sent, the newest of its period. The prompt says how many older
     * ones were left out.
     */
    public static final int MOST = 3000;
    /** How many months a review may look back; the other choice is everything, which is null. */
    public static final List<Integer> MONTHS = List.of(3, 6, 12);

    public static final String NO_REVIEW = "No review by Claude waits.";
    public static final String NO_RULES = "There are no rules to review.";
    public static final String NONE_ACCEPTED = "No suggestion is accepted, so there is nothing to apply.";
    public static final String STALE = "A rule it names is gone or was changed since Claude was asked.";

    private static final System.Logger LOG = System.getLogger(ReviewService.class.getName());

    /** A suggestion and whether the user accepts it, which they do for none until they say so. */
    public record Entry(Suggestion suggestion, boolean accepted) {
        public boolean refused() {
            return suggestion instanceof ReviewAnswer.Refused;
        }
    }

    /**
     * What Claude suggested and the user has not applied or dismissed. {@code months} is how far back it
     * looked, null for everything, {@code transactions} how many it was sent and {@code rules} how many
     * rules there were. {@code shown} says that a
     * client was given the review's screen unasked, which happens once; {@code serial} tells one review
     * from the next.
     */
    public record Review(long serial, Integer months, int transactions, int rules, List<Entry> suggestions,
            String notes, boolean shown) {
        public Review {
            suggestions = List.copyOf(suggestions);
        }

        private Review with(int n, Entry entry) {
            List<Entry> changed = new ArrayList<>(suggestions);
            changed.set(n - 1, entry);
            return new Review(serial, months, transactions, rules, changed, notes, shown);
        }
    }

    /**
     * A suggestion as things stand now; {@code n} is its number, from 1. {@code effects} is what it alone
     * would do to every transaction that shows, with none listed; null for one that is refused, and for one
     * that no longer fits, of which {@code trouble} says why.
     */
    public record Standing(int n, Entry entry, String trouble, ConfigPlan.Effects effects) {
        /** Whether it can be accepted and applied as things stand. */
        public boolean fits() {
            return effects != null;
        }

        /** Whether applying the review would make this change. */
        public boolean pending() {
            return entry.accepted() && fits();
        }

        private Standing with(Entry now) {
            return new Standing(n, now, trouble, effects);
        }
    }

    /** The review that waits, with every suggestion as it stands. */
    public record Waiting(Review review, List<Standing> suggestions) {
        public Waiting {
            suggestions = List.copyOf(suggestions);
        }

        public List<Standing> pending() {
            return suggestions.stream().filter(Standing::pending).toList();
        }
    }

    /** What the accepted suggestions would do together, {@code suggestions} of them, with none listed. */
    public record Together(int suggestions, ConfigPlan.Effects effects) {}

    /** What applying did: so many suggestions, as so many rules added and removed and transactions changed. */
    public record Applied(int suggestions, int added, int removed, int changed) {}

    /** How a review's suggestions stood when the newest change in the log was {@code change}. */
    private record Stood(long serial, long change, List<Standing> suggestions) {}

    private final Db db;
    private final Stores stores;
    private final Categorizer categorizer;
    private final RuleService rules;
    private final ConfigApplyService config;
    private final AssistService assist;
    private final Clock clock;
    private final int most;

    /** Never held while {@link #assist} is called, which calls back with its own lock held. */
    private final Object lock = new Object();
    private Review review;
    private long serial;
    private Stood stood;

    public ReviewService(Db db, Stores stores, Categorizer categorizer, RuleService rules, ConfigApplyService config,
            AssistService assist, Clock clock) {
        this(db, stores, categorizer, rules, config, assist, clock, MOST);
    }

    /** A service that sends {@code most} transactions at most, for a test of what is left out. */
    ReviewService(Db db, Stores stores, Categorizer categorizer, RuleService rules, ConfigApplyService config,
            AssistService assist, Clock clock, int most) {
        this.db = db;
        this.stores = stores;
        this.categorizer = categorizer;
        this.rules = rules;
        this.config = config;
        this.assist = assist;
        this.clock = clock;
        this.most = most;
    }

    /** A review as the job runs it: of the last {@code months} months, or of everything when that is null. */
    private final class Reviewing implements AssistService.Subject<ReviewAnswer> {
        private final Integer months;
        private final About about;
        /** The keys of the transactions last sent; read and written on the job's thread alone. */
        private List<String> known = List.of();

        Reviewing(Integer months, About about) {
            this.months = months;
            this.about = about;
        }

        @Override
        public About about() {
            return about;
        }

        @Override
        public List<String> known() {
            return known;
        }

        @Override
        public Round<ReviewAnswer> round(Sql sql, List<Looked> looked, int looksLeft) {
            List<Txns.Shown> period = period(sql, months);
            known = period.stream().limit(most).map(s -> s.txn().key()).toList();
            Reviewed reviewed = reviewed(sql, months, period, looked, looksLeft);
            return new Round<>(Prompts.REVIEW, reviewed.material(), reviewed.rules().size(),
                    answered -> ReviewAnswer.read(answered, reviewed));
        }

        @Override
        public void answered(ReviewAnswer answer, long millis) {
            List<Entry> entries = answer.suggestions().stream().map(s -> new Entry(s, false)).toList();
            LOG.log(System.Logger.Level.INFO, "review: answered in {0} ms: {1} suggestions, {2} refused",
                    plain(millis, entries.stream().filter(e -> !e.refused()).count(),
                            entries.stream().filter(Entry::refused).count()));
            synchronized (lock) {
                review = new Review(++serial, months, about.transactions(), about.rules(), entries,
                        answer.notes(), false);
            }
        }
    }

    /**
     * Starts the job that reviews the rules against the posted transactions of the last {@code months}
     * months, or against all of them when that is null.
     *
     * @throws DomainException when there is no rule, Claude is not set up, or a job is asking already
     */
    public void ask(Integer months) {
        if (months != null && !MONTHS.contains(months)) {
            throw new DomainException("A review looks back 3, 6 or 12 months, or at everything.");
        }
        assist.start(db.read(sql -> {
            int saved = stores.rules().all(sql).size();
            if (saved == 0) {
                throw new DomainException(NO_RULES);
            }
            int period = period(sql, months).size();
            return new Reviewing(months,
                    new About(Math.min(period, most), Math.max(period - most, 0), Set.of(), saved));
        }));
    }

    /** The posted transactions with a copy showing that the period holds, up to today, the newest first. */
    private List<Txns.Shown> period(Sql sql, Integer months) {
        LocalDate from = months == null ? null : LocalDate.now(clock).minusMonths(months);
        return stores.txns().shown(sql, new Txns.Filter(from, null, null, null, null, false)).reversed().stream()
                .filter(s -> s.txn().status() == Status.POSTED).toList();
    }

    /**
     * What a review is about now: every rule with what it does in the whole period, and the newest
     * {@link #MOST} of the period's transactions with what decides and what names each.
     */
    private Reviewed reviewed(Sql sql, Integer months, List<Txns.Shown> period, List<Looked> looked, int looksLeft) {
        Map<String, Categorizer.Resolved> resolved = categorizer.resolveAll(sql);
        Map<Long, Integer> decides = new HashMap<>();
        Map<Long, Integer> names = new HashMap<>();
        for (Txns.Shown s : period) {
            Categorizer.Resolved r = resolved.get(s.txn().key());
            r.categoryRule().or(r::excludedRule).ifPresent(rule -> decides.merge(rule.id(), 1, Integer::sum));
            r.merchantRule().ifPresent(rule -> names.merge(rule.id(), 1, Integer::sum));
        }
        List<ReviewedTxn> sent = period.stream().limit(most).map(s -> new ReviewedTxn(AssistService.found(s),
                resolved.get(s.txn().key()).merchantRule().map(Rule::id).orElse(null))).toList();
        return new Reviewed(stores.categories().all(sql),
                stores.accounts().all(sql).stream().collect(Collectors.toMap(Account::id, Account::name)),
                stores.rules().all(sql).stream().map(r -> new ReviewedRule(r, decides.getOrDefault(r.id(), 0),
                        names.getOrDefault(r.id(), 0))).toList(),
                sent, months, period.size() - sent.size(), looked, looksLeft);
    }

    public Optional<Review> review() {
        synchronized (lock) {
            return Optional.ofNullable(review);
        }
    }

    /**
     * The review for a client that was not given it yet, which this says it now was: so the screen is put
     * in front of the user once.
     */
    public boolean takeUnshown() {
        synchronized (lock) {
            if (review == null || review.shown()) {
                return false;
            }
            review = new Review(review.serial(), review.months(), review.transactions(), review.rules(),
                    review.suggestions(), review.notes(), true);
            return true;
        }
    }

    /**
     * The review that waits with every suggestion as it stands now. What each would change is planned once
     * for each, over every transaction; so how they stand is kept until a change is logged, and accepting a
     * suggestion or not reads nothing again.
     */
    public Optional<Waiting> waiting() {
        Review r;
        Stood kept;
        synchronized (lock) {
            r = review;
            kept = stood;
        }
        if (r == null) {
            return Optional.empty();
        }
        long change = db.read(sql -> stores.changes().newest(sql));
        if (kept == null || kept.serial() != r.serial() || kept.change() != change) {
            kept = new Stood(r.serial(), change, standing(r));
            synchronized (lock) {
                stood = kept;
            }
        }
        return Optional.of(new Waiting(r, kept.suggestions().stream()
                .map(s -> s.with(r.suggestions().get(s.n() - 1))).toList()));
    }

    private List<Standing> standing(Review r) {
        List<Rule> saved = rules.all();
        List<Change> fitting = r.suggestions().stream().map(Entry::suggestion).filter(Change.class::isInstance)
                .map(Change.class::cast).filter(c -> fits(c, saved)).toList();
        List<ConfigPlan.Effects> effects = config.effects(fitting.stream().map(ReviewService::rewrite).toList(),
                Page.NONE);
        List<Standing> out = new ArrayList<>();
        for (Entry entry : r.suggestions()) {
            int at = fitting.indexOf(entry.suggestion());
            out.add(new Standing(out.size() + 1, entry, entry.refused() || at >= 0 ? null : STALE,
                    at < 0 ? null : effects.get(at)));
        }
        return out;
    }

    /** Whether every rule the change names is there and says what it said when Claude was asked. */
    private static boolean fits(Change change, List<Rule> saved) {
        List<Rule> named = new ArrayList<>(change.removes());
        change.adds().stream().map(ReviewAnswer.Added::before).filter(r -> r != null).forEach(named::add);
        return named.stream().allMatch(asked -> saved.stream().anyMatch(now -> now.id() == asked.id()
                && now.enabled() == asked.enabled() && now.spec().equals(asked.spec())));
    }

    /** A change as rule edits: a new rule's note says that Claude suggested it, and why. */
    static RuleRewrite rewrite(Change change) {
        return new RuleRewrite(change.adds().stream().map(a -> new RuleRewrite.Add(
                a.before() == null ? null : a.before().id(), new RuleSpec(a.spec().conditions(),
                        a.spec().categoryId(), a.spec().merchantName(), AssistService.note(change.why())))).toList(),
                change.removes().stream().map(Rule::id).collect(Collectors.toSet()));
    }

    /**
     * Accepts the suggestion of that number, or no longer does. One that is refused or no longer fits
     * cannot be accepted.
     *
     * @return whether it is accepted now
     */
    public boolean toggle(int n) {
        Of of = of(n);
        synchronized (lock) {
            if (review == null || review.serial() != of.serial) {
                throw new DomainException(NO_REVIEW);
            }
            Entry now = review.suggestions().get(n - 1);
            if (!now.accepted() && !of.standing.fits()) {
                throw new DomainException(now.refused() ? "A suggestion that is refused cannot be accepted."
                        : STALE + " It cannot be accepted.");
            }
            review = review.with(n, new Entry(now.suggestion(), !now.accepted()));
            return !now.accepted();
        }
    }

    /** A suggestion as it stands, and the review it is of. */
    private record Of(long serial, Standing standing) {}

    private Of of(int n) {
        Waiting waiting = waiting().orElseThrow(() -> new DomainException(NO_REVIEW));
        if (n < 1 || n > waiting.suggestions().size()) {
            throw new DomainException("The review has no suggestion " + n + ".");
        }
        return new Of(waiting.review().serial(), waiting.suggestions().get(n - 1));
    }

    /** The suggestion of that number as it stands. */
    public Standing suggestion(int n) {
        return of(n).standing;
    }

    /** What the suggestion of that number alone would do, with one page of the transactions it changes. */
    public ConfigPlan.Effects effects(int n, Page page) {
        Standing s = suggestion(n);
        if (!s.fits()) {
            throw new DomainException(s.entry().refused() ? "A suggestion that is refused changes nothing." : STALE);
        }
        return config.effects(List.of(rewrite((Change) s.entry().suggestion())), page).getFirst();
    }

    /**
     * What everything accepted would do, made together: the suggestions can touch the same rule, so this
     * is not the sum of what each would do.
     *
     * @throws DomainException when nothing that still fits is accepted
     */
    public Together together() {
        List<Standing> pending = pending(waiting().orElseThrow(() -> new DomainException(NO_REVIEW)));
        return new Together(pending.size(), config.effects(List.of(together(pending)), Page.NONE).getFirst());
    }

    private static List<Standing> pending(Waiting waiting) {
        if (waiting.pending().isEmpty()) {
            throw new DomainException(NONE_ACCEPTED);
        }
        return waiting.pending();
    }

    private static RuleRewrite together(List<Standing> pending) {
        return RuleRewrite.together(pending.stream().map(s -> rewrite((Change) s.entry().suggestion())).toList());
    }

    /**
     * Makes the accepted suggestions that still fit, together and all or none, as the rule edits a user
     * would make. The review is gone then, the suggestions that were not accepted with it.
     */
    public Applied apply() {
        Waiting waiting = waiting().orElseThrow(() -> new DomainException(NO_REVIEW));
        List<Standing> pending = pending(waiting);
        RuleService.Rewritten done = rules.rewrite(together(pending));
        LOG.log(System.Logger.Level.INFO, "review: applied {0} suggestions: {1} rules added, {2} removed, "
                + "{3} transactions changed", plain(pending.size(), done.added().size(), done.removed(),
                done.changed()));
        synchronized (lock) {
            if (review != null && review.serial() == waiting.review().serial()) {
                review = null;
            }
        }
        return new Applied(pending.size(), done.added().size(), done.removed(), done.changed());
    }

    /**
     * Drops the review that waits, and a review's job that failed.
     *
     * @return whether there was either
     */
    public boolean dismiss() {
        boolean waited;
        synchronized (lock) {
            waited = review != null;
            review = null;
        }
        return assist.forget(true) || waited;
    }
}
