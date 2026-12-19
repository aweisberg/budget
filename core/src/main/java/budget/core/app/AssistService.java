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

import budget.core.app.BrowseService.RuleStanding;
import budget.core.assist.Answer;
import budget.core.assist.Asked;
import budget.core.assist.Asked.AskedRule;
import budget.core.assist.Asked.AskedTxn;
import budget.core.assist.Asked.FoundTxn;
import budget.core.assist.Asked.Looked;
import budget.core.assist.Asked.OpenQuestion;
import budget.core.assist.Look;
import budget.core.assist.Prompts;
import budget.core.assist.Reply;
import budget.core.assist.Sendable;
import budget.core.classify.CategoryKind;
import budget.core.classify.Classification;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.model.DomainException;
import budget.core.store.Account;
import budget.core.store.Db;
import budget.core.store.Sql;
import budget.core.store.Stores;
import budget.core.store.Txns;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Asks Claude, one job at a time (03 §7.1): about what is uncategorised, after an import, again with the
 * user's answers, or by hand; and about whatever another service has it asked ({@link Subject}), which is
 * how the rules are reviewed. It holds the one job, which is asking or failed or is not there, and what the
 * jobs about the uncategorised came to: the proposal that waits, with the questions Claude asked and what
 * the user answered. All of it is in memory only and is gone when the core stops.
 *
 * <p>The asking is done on a thread of the job's own, so a request never waits for it. That thread reads the
 * database through {@link Db#read}, as a request does: the one connection is behind one lock, so its read
 * comes between other reads and writes and never inside another thread's transaction.
 */
public final class AssistService implements AutoCloseable {
    public static final String NO_PROPOSAL = "No suggestions of Claude's wait.";
    public static final String NO_QUESTION = "The suggestions have no such question.";
    public static final String BUSY = "Claude is being asked already. Wait for its answer, or stop it.";
    public static final String NOT_SET_UP = "Claude is not set up on this core.";
    public static final String NOTHING_UNCATEGORISED = "No transaction is without a category, so there is "
            + "nothing to ask.";
    public static final String NO_ANSWER = "No answer waits to be sent: answer a question in words first.";

    private static final System.Logger LOG = System.getLogger(AssistService.class.getName());

    /** The job as it stands. {@code files} are the imports it is about, by the ids of their files. */
    public sealed interface Job {
        /** No job: none was started, or the last one came to a proposal or was cancelled. */
        record None() implements Job {}

        /**
         * {@code more} is how many transactions beyond the most it may be about were left out. {@code round}
         * is how often the answer asked to see more and was asked again, and {@code earlier} how many
         * transactions that found for it, all rounds together. {@code with} is what it is made with.
         * {@code rules} is how many rules a review is of, and 0 for a job about the uncategorised.
         */
        record Asking(Instant since, int transactions, int more, Set<Long> files, int round, int earlier,
                Assistant.With with, int rules) implements Job {}

        /** {@code why} is a sentence or two fit to show; the log has the rest. */
        record Failed(String why, Set<Long> files, boolean review) implements Job {}

        /** Whether it is a review of the rules, and not about transactions without a category. */
        default boolean review() {
            return switch (this) {
                case None none -> false;
                case Asking asking -> asking.rules() > 0;
                case Failed failed -> failed.review();
            };
        }
    }

    /**
     * What a job is about, for its line on a screen: so many transactions, {@code more} left out, the imports
     * it is about by the ids of their files, and how many rules when it is a review, else 0.
     */
    public record About(int transactions, int more, Set<Long> files, int rules) {
        public About {
            files = Set.copyOf(files);
        }
    }

    /** One asking of a job: what is sent, how many rules that holds, and how the answer to it is read. */
    public record Round<A>(String system, Sendable sent, int rules, Function<String, A> read) {}

    /** Something Claude is asked about in a job, and what becomes of the answer. */
    public interface Subject<A extends Reply> {
        About about();

        /** The keys of the transactions the material holds already, which a look leaves out. */
        List<String> known();

        /** What is asked now, with what was looked for so far; called inside a read of the database. */
        Round<A> round(Sql sql, List<Looked> looked, int looksLeft);

        /**
         * What the job came to, {@code millis} after it started. Called once, on the job's thread and with
         * the job's lock held, and not at all for a job that was stopped.
         */
        void answered(A answer, long millis);
    }

    /** Why an import that left something uncategorised started no job. */
    public enum Missed {
        NOT_SET_UP,
        BUSY
    }

    /**
     * What there is to say of Claude on a screen, about an import or about everything: the job, {@code None}
     * when it is not about what the screen shows; whether a proposal waits; and why the import started no
     * job, null unless it left something uncategorised and started none.
     */
    public record Said(Job job, boolean waits, Missed missed) {}

    /**
     * A line of a proposal and what became of it: whether the user accepts it, which every line that is not
     * refused is until they say otherwise, and why applying it failed, null unless it did.
     */
    public record Entry(Answer.Line line, boolean accepted, String failed) {
        /** A line as it arrives. */
        static Entry of(Answer.Line line) {
            Entry entry = new Entry(line, true, null);
            return entry.refused() ? new Entry(line, false, null) : entry;
        }

        public boolean refused() {
            return line instanceof Answer.RefusedRule || line instanceof Answer.RefusedOnce;
        }
    }

    /**
     * A question of a proposal and the user's answer in words, null while there is none. {@code id} is its
     * own for as long as the core runs, so what a client sends about a question never means another.
     */
    public record Posed(long id, Answer.Ask ask, String answer) {
        public boolean refused() {
            return ask instanceof Answer.RefusedQuestion;
        }
    }

    /**
     * What Claude suggested and the user has not applied or dismissed: the lines, and the questions.
     * {@code about} are the transactions it was asked about; {@code shown} says that a client was given the
     * proposal's screen unasked, which happens once. {@code serial} tells one proposal from the next, and
     * {@code rev} one set of lines and questions of a proposal from the next: it changes when a line or a
     * question comes or goes, and not when one is accepted or answered.
     */
    public record Proposal(long serial, Set<Long> files, List<AskedTxn> about, List<Entry> lines,
            List<Posed> questions, String notes, boolean shown, int rev) {
        public Proposal {
            files = Set.copyOf(files);
            about = List.copyOf(about);
            lines = List.copyOf(lines);
            questions = List.copyOf(questions);
        }

        /** The keys of the transactions it was asked about. */
        public List<String> keys() {
            return about.stream().map(AskedTxn::key).toList();
        }

        private Proposal with(int n, Entry entry) {
            List<Entry> changed = new ArrayList<>(lines);
            changed.set(n - 1, entry);
            return new Proposal(serial, files, about, changed, questions, notes, shown, rev);
        }

        private Proposal with(Posed question) {
            return new Proposal(serial, files, about, lines,
                    questions.stream().map(q -> q.id() == question.id() ? question : q).toList(), notes, shown, rev);
        }

        /** With other lines and questions, which is another {@code rev}. */
        private Proposal with(List<Entry> lines, List<Posed> questions, String notes) {
            return new Proposal(serial, files, about, lines, questions, notes, shown, rev + 1);
        }

        private Proposal asShown() {
            return new Proposal(serial, files, about, lines, questions, notes, true, rev);
        }

        private Optional<Posed> question(long id) {
            return questions.stream().filter(q -> q.id() == id).findFirst();
        }

        /** What its lines have taken, so that an answer that joins it brings no second line for it. */
        private Answer.Taken taken() {
            return new Answer.Taken(
                    lines.stream().map(Entry::line).filter(Answer.RuleLine.class::isInstance)
                            .map(l -> ((Answer.RuleLine) l).replaces()).filter(Objects::nonNull)
                            .collect(Collectors.toSet()),
                    lines.stream().map(Entry::line).filter(Answer.OnceLine.class::isInstance)
                            .map(l -> ((Answer.OnceLine) l).txnKey()).collect(Collectors.toSet()));
        }
    }

    /**
     * A line as things stand now; {@code n} is its number, from 1. {@code done} says there is nothing left
     * for it to do: its rule is saved, or its transaction is no longer uncategorised, however that came about.
     * For a rule line that is not done: {@code replaces} and {@code before} are the rules it names as they are
     * now, null where it names none or the rule is gone; {@code decides} is how many of the transactions asked
     * about it would change, and {@code others} how many other transactions. {@code txn} is a once line's
     * transaction as it was asked about. {@code trouble} is why the line could not be applied as things
     * stand, null when it could.
     */
    public record Standing(int n, Entry entry, boolean done, Rule replaces, Rule before, int decides, int others,
            AskedTxn txn, String trouble) {
        /** Whether applying the proposal would write this line. */
        public boolean pending() {
            return entry.accepted() && !entry.refused() && !done;
        }

        private Standing with(Entry now) {
            return new Standing(n, now, done, replaces, before, decides, others, txn, trouble);
        }
    }

    /**
     * A question as things stand now: {@code txns} are its transactions as they were asked about, the newest
     * first, and {@code left} those of them that are still uncategorised. With none left it is done, however that came
     * about; a refused one is neither done nor open.
     */
    public record Asks(Posed posed, List<AskedTxn> txns, List<AskedTxn> left) {
        public boolean done() {
            return !posed.refused() && left.isEmpty();
        }

        /** Whether it still waits for the user or for Claude. */
        public boolean open() {
            return !posed.refused() && !left.isEmpty();
        }

        /** Whether it is open and has an answer in words, which asking again sends. */
        public boolean answered() {
            return open() && posed.answer() != null;
        }

        private Asks with(Posed now) {
            return new Asks(now, txns, left);
        }
    }

    /**
     * What became of the transactions a proposal was asked about, each counted once, under the first of
     * these it falls under: {@code rules} are those a suggested rule would give a category and those a rule
     * decides now; {@code once} those a line categorises once and those that have a category otherwise, as
     * after applying or by hand; {@code questions} those a question is about; and {@code nothing} the rest,
     * which nothing that waits is about. A refused line or question counts for nothing. The four are of the
     * transactions as they are classified now, so they hold after applying too, when the lines are gone.
     */
    public record Became(int rules, int once, int questions, int nothing) {
        /** How many were asked about. */
        public int asked() {
            return rules + once + questions + nothing;
        }
    }

    /**
     * The proposal that waits, with every line and every question as it stands, the accounts' names by id,
     * and what became of the transactions asked about. {@code has} is, by key, the category each of them
     * has now, or the reason it is excluded for; one that has neither is not in it. {@code asking} says that
     * Claude is being asked again about its questions, which then cannot be answered.
     */
    public record Waiting(Proposal proposal, List<Standing> lines, List<Asks> questions,
            Map<String, String> accounts, Map<String, Long> has, Became became, boolean asking) {
        /** Whether an answer in words waits to be sent. */
        public boolean answered() {
            return questions.stream().anyMatch(Asks::answered);
        }

        public long open() {
            return questions.stream().filter(Asks::open).count();
        }

        private Waiting with(boolean nowAsking) {
            return new Waiting(proposal, lines, questions, accounts, has, became, nowAsking);
        }
    }

    /** How a proposal's lines and questions stood when the newest change in the log was {@code change}. */
    private record Stood(long serial, int rev, long change, Waiting waiting) {}

    /**
     * What applying came to: how many rules and once lines were written, and why the first line that could
     * not be written failed, null when every accepted line is done. With none failed the lines are gone,
     * and the proposal with them unless {@code questions} of it are still open.
     */
    public record Applied(int rules, int once, String failed, int questions) {}

    /** One run of the job; the one in {@link #running} may still say what it came to. */
    private static final class Run<A extends Reply> {
        private final Subject<A> subject;
        private final Instant since;
        private final Assistant.With with;

        Run(Subject<A> subject, Instant since, Assistant.With with) {
            this.subject = subject;
            this.since = since;
            this.with = with;
        }

        Job.Asking asking(int round, int earlier) {
            About about = subject.about();
            return new Job.Asking(since, about.transactions(), about.more(), about.files(), round, earlier, with,
                    about.rules());
        }
    }

    /**
     * The transactions without a category that a job is about, {@code more} of them left out. {@code again}
     * is null unless the user asked again. Its answer is the proposal, or joins the one that waits.
     */
    private final class Uncategorised implements Subject<Answer> {
        private final List<AskedTxn> about;
        private final int more;
        private final Set<Long> files;
        private final Again again;

        Uncategorised(List<AskedTxn> about, int more, Set<Long> files, Again again) {
            this.about = about;
            this.more = more;
            this.files = files;
            this.again = again;
        }

        @Override
        public About about() {
            return new About(about.size(), more, files, 0);
        }

        @Override
        public List<String> known() {
            return about.stream().map(AskedTxn::key).toList();
        }

        /** Everything as it stands now, and the transactions the job was started for. */
        @Override
        public Round<Answer> round(Sql sql, List<Looked> looked, int looksLeft) {
            Map<Long, RuleStanding> standing = browse.ruleStanding();
            Asked asked = new Asked(stores.categories().all(sql),
                    stores.accounts().all(sql).stream().collect(Collectors.toMap(Account::id, Account::name)),
                    stores.rules().all(sql).stream().map(r -> new AskedRule(r,
                            standing.getOrDefault(r.id(), RuleStanding.NONE).decides())).toList(),
                    about, again == null ? List.of() : again.questions(), looked, looksLeft);
            return new Round<>(Prompts.SYSTEM, asked.material(), asked.rules().size(),
                    answered -> Answer.read(answered, asked, again == null ? Answer.Taken.NOTHING : again.taken()));
        }

        @Override
        public void answered(Answer answer, long millis) {
            List<Entry> entries = answer.lines().stream().map(Entry::of).toList();
            List<Posed> posed = new ArrayList<>();
            answer.questions().forEach(ask -> posed.add(new Posed(++questionSerial, ask, null)));
            long refused = entries.stream().filter(Entry::refused).count()
                    + posed.stream().filter(Posed::refused).count();
            long ruleLines = entries.stream().filter(e -> e.line() instanceof Answer.RuleLine).count();
            long onceLines = entries.stream().filter(e -> e.line() instanceof Answer.OnceLine).count();
            LOG.log(System.Logger.Level.INFO,
                    "assist: answered in {0} ms: {1} rules, {2} once, {3} questions, {4} refused",
                    plain(millis, ruleLines, onceLines, posed.stream().filter(q -> !q.refused()).count(), refused));
            if (again == null) {
                proposal = new Proposal(++serial, files, about, entries, posed, answer.notes(), false, 0);
            } else if (proposal != null && proposal.serial() == again.joins()) {
                proposal = joined(proposal, again, entries, posed, answer.notes());
            } else {
                LOG.log(System.Logger.Level.INFO, "assist: the suggestions the answer was for are gone");
            }
        }
    }

    /**
     * What asking again is about: the proposal its answer joins, the questions that are sent (the open ones
     * with an answer), by id and as they are sent, and what that proposal's lines had taken.
     */
    private record Again(long joins, Set<Long> ids, List<OpenQuestion> questions, Answer.Taken taken) {}

    private final Db db;
    private final Stores stores;
    private final BrowseService browse;
    private final RuleService rules;
    private final DecisionService decisions;
    private final Optional<Assistant> assistant;
    private final Clock clock;

    private final Object lock = new Object();
    private Job job = new Job.None();
    private Proposal proposal;
    private long serial;
    private long questionSerial;
    private Stood stood;
    private Run<?> running;
    /** The thread of the last job started, which may have ended. */
    private Thread thread;
    private final Map<Long, Missed> missed = new HashMap<>();
    /** What the next job is made with: what a form chose last, null when Claude is not set up. */
    private Assistant.With chosen;

    /** {@code assistant} is empty when Claude is not set up: nothing is ever asked then. */
    public AssistService(Db db, Stores stores, BrowseService browse, RuleService rules, DecisionService decisions,
            Optional<Assistant> assistant, Clock clock) {
        this.db = db;
        this.stores = stores;
        this.browse = browse;
        this.rules = rules;
        this.decisions = decisions;
        this.assistant = assistant;
        this.clock = clock;
        this.chosen = assistant.map(Assistant::standard).orElse(null);
    }

    public boolean setUp() {
        return assistant.isPresent();
    }

    /**
     * What the next job is made with (03 §7.1): the model, the effort, the time limit of a run and the most
     * transactions, as chosen last on a form that starts one, by any client, and until then what core.yaml
     * says. Empty when Claude is not set up.
     */
    public Optional<Assistant.With> chosen() {
        synchronized (lock) {
            return Optional.ofNullable(chosen);
        }
    }

    /** The models that can be chosen: those every form offers, and core.yaml's own when it is another. */
    public List<String> models() {
        List<String> models = new ArrayList<>(Assistant.MODELS);
        assistant.map(a -> a.standard().model()).filter(own -> !models.contains(own)).ifPresent(models::add);
        return models;
    }

    /**
     * Chooses what the jobs from here on are made with. Only what is offered can be chosen, so nothing else
     * a client sends is ever among the program's arguments.
     */
    public void choose(Assistant.With with) {
        if (assistant.isEmpty()) {
            throw new DomainException(NOT_SET_UP);
        }
        if (!models().contains(with.model()) || !Assistant.EFFORTS.contains(with.effort())) {
            throw new DomainException("That model or that effort is not one of those offered.");
        }
        if (!with.bounded()) {
            throw new DomainException("That time limit or that number of transactions cannot be chosen.");
        }
        synchronized (lock) {
            chosen = with;
        }
    }

    public Job job() {
        synchronized (lock) {
            return job;
        }
    }

    public Optional<Proposal> proposal() {
        synchronized (lock) {
            return Optional.ofNullable(proposal);
        }
    }

    /**
     * What a screen may offer that starts a job by hand (03 §7.1). {@code setUp}: Claude is, which is all a
     * review of the rules asks. {@code ask}: asking about the uncategorised has something to do, since Claude
     * is set up, no job is asking, and a transaction is uncategorised that it would be about.
     */
    public record Offers(boolean setUp, boolean ask) {
        public static final Offers NONE = new Offers(false, false);
    }

    public Offers offers() {
        if (!setUp()) {
            return Offers.NONE;
        }
        return new Offers(true, !(job() instanceof Job.Asking) && db.read(stores.txns()::anyUncategorized));
    }

    /** What the dashboard says: the job whatever it is about, and whether a proposal waits. */
    public Said said() {
        synchronized (lock) {
            return new Said(job, proposal != null, null);
        }
    }

    /** What the report of the import of these files says. */
    public Said said(Collection<Long> fileIds) {
        synchronized (lock) {
            Set<Long> of = switch (job) {
                case Job.None n -> Set.of();
                case Job.Asking a -> a.files();
                case Job.Failed f -> f.files();
            };
            return new Said(fileIds.stream().anyMatch(of::contains) ? job : new Job.None(),
                    proposal != null && fileIds.stream().anyMatch(proposal.files()::contains),
                    fileIds.stream().map(missed::get).filter(Objects::nonNull).findFirst().orElse(null));
        }
    }

    /**
     * Starts the job about the posted transactions that the import of these files added or changed and that
     * are uncategorised, the newest of them, as many as were chosen, where there are any. With a proposal
     * waiting it is also about what that was asked about and is still uncategorised. Where Claude is not set
     * up or a job is asking none is started, and that the import missed it is remembered for its report.
     */
    public void afterImport(Collection<Long> fileIds) {
        if (fileIds.isEmpty()) {
            return;
        }
        Optional<Proposal> waits = proposal();
        List<String> waiting = waits.map(Proposal::keys).orElse(List.of());
        List<Txns.Shown> found = db.read(sql -> stores.txns().uncategorizedOf(sql, fileIds, List.of()).isEmpty()
                ? List.<Txns.Shown>of() : stores.txns().uncategorizedOf(sql, fileIds, waiting));
        if (found.isEmpty()) {
            return;
        }
        synchronized (lock) {
            if (assistant.isEmpty() || running != null) {
                fileIds.forEach(f -> missed.put(f, assistant.isEmpty() ? Missed.NOT_SET_UP : Missed.BUSY));
                return;
            }
            fileIds.forEach(missed::remove);
            Set<Long> files = new HashSet<>(fileIds);
            waits.ifPresent(p -> files.addAll(p.files()));
            begin(uncategorised(found, files, chosen.most()));
        }
    }

    /** A job about the newest {@code most} of {@code found}, which are newest first. */
    private Uncategorised uncategorised(List<Txns.Shown> found, Set<Long> files, int most) {
        List<AskedTxn> about = found.stream().limit(most).map(s -> new AskedTxn(s.txn().key(), s.txn().date(),
                s.txn().amountCents(), s.txn().accountId(), s.txn().description(), s.txn().merchantHint()))
                .toList();
        return new Uncategorised(about, found.size() - about.size(), Set.copyOf(files), null);
    }

    /**
     * Starts the same job by hand (03 §7.1): about what is uncategorised in every account, the newest, as
     * many as were chosen. Its answer takes the place of a proposal that waits, as an import's does.
     *
     * @return how many transactions the job is about
     */
    public int askByHand() {
        Optional<Proposal> waits = proposal();
        List<Txns.Shown> found = db.read(sql -> stores.txns().uncategorized(sql));
        synchronized (lock) {
            startable();
            if (found.isEmpty()) {
                throw new DomainException(NOTHING_UNCATEGORISED);
            }
            Uncategorised subject = uncategorised(found, waits.map(Proposal::files).orElse(Set.of()), chosen.most());
            begin(subject);
            return subject.about.size();
        }
    }

    /** What {@link #askByHand} would send: both prompts, and how many transactions they are about and leave out. */
    public record Shown(String system, String prompt, int transactions, int more) {}

    /**
     * What asking by hand would send now, exactly; nothing is sent, and Claude need not be set up: it is
     * then about as many transactions as a core is that was told no number.
     */
    public Shown shown() {
        int most = chosen().map(Assistant.With::most).orElse(Assistant.USUAL_TRANSACTIONS);
        return db.read(sql -> {
            Uncategorised subject = uncategorised(stores.txns().uncategorized(sql), Set.of(), most);
            Round<Answer> round = subject.round(sql, List.of(), Look.ROUNDS);
            return new Shown(round.system(), round.sent().prompt(), subject.about.size(), subject.more);
        });
    }

    /**
     * Starts a job about {@code subject}, made with what is chosen now: each of its runs has that time limit.
     *
     * @throws DomainException when Claude is not set up, or is being asked already
     */
    public void start(Subject<?> subject) {
        synchronized (lock) {
            startable();
            begin(subject);
        }
    }

    /** Called with the lock held. */
    private void startable() {
        if (assistant.isEmpty()) {
            throw new DomainException(NOT_SET_UP);
        }
        if (running != null) {
            throw new DomainException(BUSY);
        }
    }

    /** Called with the lock held, when no job is asking. */
    private <A extends Reply> void begin(Subject<A> subject) {
        Run<A> run = new Run<>(subject, clock.instant(), chosen);
        running = run;
        job = run.asking(0, 0);
        thread = Thread.ofPlatform().name("assist").daemon().unstarted(() -> ask(run));
        thread.start();
    }

    /** Stops a job that is asking: the program is stopped and nothing comes of it. False when none is. */
    public boolean cancel() {
        synchronized (lock) {
            if (running == null) {
                return false;
            }
            thread.interrupt();
            running = null;
            job = new Job.None();
            LOG.log(System.Logger.Level.INFO, "assist: cancelled");
            return true;
        }
    }

    /** Waits until no job's thread runs, at most that long. False when one still does. */
    public boolean awaitEnd(Duration atMost) {
        Thread last;
        synchronized (lock) {
            last = thread;
        }
        if (last == null) {
            return true;
        }
        try {
            return last.join(atMost);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Cancels a job that is asking. The database may be closed once {@link #awaitEnd} says its thread is gone. */
    @Override
    public void close() {
        cancel();
    }

    /**
     * The job on its thread: asks, and while the answer asks to see more ({@link Look}) finds that and asks
     * again, {@link Look#ROUNDS} times at most. Each asking runs the program anew, from what stands then.
     */
    private <A extends Reply> void ask(Run<A> run) {
        String[] prompt = new String[1];
        try {
            List<Looked> looked = new ArrayList<>();
            for (int round = 0; ; round++) {
                int left = Look.ROUNDS - round;
                A answer = ask(run, List.copyOf(looked), left, prompt);
                if (answer.looks().isEmpty()) {
                    end(run, null, answer);
                    return;
                }
                List<Looked> made = db.read(sql -> look(sql, answer.looks(), run.subject.known()));
                looked.addAll(made);
                int earlier = looked.stream().mapToInt(l -> l.found().size()).sum();
                LOG.log(System.Logger.Level.INFO, "assist: round {0}: {1} looks found {2} transactions",
                        plain(round + 1, made.size(), made.stream().mapToInt(l -> l.found().size()).sum()));
                synchronized (lock) {
                    if (running != run) {
                        return;
                    }
                    job = run.asking(round + 1, earlier);
                }
            }
        } catch (InterruptedException e) {
            // Cancelled, which cancel() has said.
        } catch (AssistFailed e) {
            if (end(run, e.getMessage(), null)) {
                LOG.log(System.Logger.Level.WARNING, "assist: failed: " + e.getMessage() + "\n" + e.detail()
                        + "\n--- prompt ---\n" + prompt[0]);
            }
        } catch (RuntimeException e) {
            if (end(run, "The core failed while asking; its log says how.", null)) {
                LOG.log(System.Logger.Level.WARNING, "assist: failed\n--- prompt ---\n" + prompt[0], e);
            }
        }
    }

    /** Asks once. {@code prompt} is given what is sent as soon as there is one, for the log of a failure. */
    private <A extends Reply> A ask(Run<A> run, List<Looked> looked, int looksLeft, String[] prompt)
            throws AssistFailed, InterruptedException {
        Round<A> asked = db.read(sql -> run.subject.round(sql, looked, looksLeft));
        if (looked.isEmpty()) {
            LOG.log(System.Logger.Level.INFO, "assist: asking ({2}, {3}) about {0} transactions, {1} rules",
                    plain(run.subject.about().transactions(), asked.rules(), run.with.model(), run.with.effort()));
        }
        Sendable material = asked.sent();
        prompt[0] = material.prompt();
        if (material.categories().isEmpty()) {
            throw new AssistFailed("There is no category that can be given, so nothing was asked.", "");
        }
        Optional<String> digit = material.digitLeft();
        if (digit.isPresent()) {
            throw new AssistFailed("Nothing was sent: the text of " + digit.get() + " still holds a digit "
                    + "after masking, which is a fault in the core's mask.", "");
        }
        String answered = assistant.orElseThrow().ask(asked.system(), prompt[0], material.schema(), run.with);
        try {
            return asked.read().apply(answered);
        } catch (Answer.Unreadable e) {
            throw new AssistFailed(e.getMessage(), "the answer: " + answered, e);
        }
    }

    /**
     * Makes the looks of an answer: for each, the posted transactions of its months, up to today, that hold
     * its text, but for those asked about, which the material has already. One that cannot be made finds
     * nothing and says why.
     */
    private List<Looked> look(Sql sql, List<Look> looks, List<String> asked) {
        LocalDate today = LocalDate.now(clock);
        List<Looked> made = new ArrayList<>();
        for (Look look : looks) {
            String trouble = look.trouble();
            if (trouble != null) {
                made.add(new Looked(look, 0, List.of(), trouble));
                continue;
            }
            Txns.Held held = stores.txns().holding(sql, look.text(), today.minusMonths(look.months()), asked,
                    Look.SHOWN);
            made.add(new Looked(look, held.inAll(), held.newest().stream().map(AssistService::found).toList(),
                    null));
        }
        return made;
    }

    /** A transaction with what decides its category now. */
    static FoundTxn found(Txns.Shown s) {
        Classification c = s.classification();
        Classification.Source by = c == null ? Classification.Source.NONE : c.source();
        return new FoundTxn(s.txn().date(), s.txn().amountCents(), s.txn().accountId(), s.txn().description(),
                s.txn().merchantHint(), by, by == Classification.Source.RULE ? c.ruleId() : null,
                c == null ? null : c.categoryId());
    }

    /** Says what the run came to, unless it was cancelled meanwhile. */
    private <A extends Reply> boolean end(Run<A> run, String failure, A answer) {
        synchronized (lock) {
            if (running != run) {
                return false;
            }
            running = null;
            if (answer == null) {
                About about = run.subject.about();
                job = new Job.Failed(failure, about.files(), about.rules() > 0);
                return true;
            }
            job = new Job.None();
            run.subject.answered(answer, Duration.between(run.since, clock.instant()).toMillis());
            return true;
        }
    }

    /**
     * Forgets a job that failed, of a review or of the other kind.
     *
     * @return whether there was one
     */
    public boolean forget(boolean review) {
        synchronized (lock) {
            if (job instanceof Job.Failed failed && failed.review() == review) {
                job = new Job.None();
                return true;
            }
            return false;
        }
    }

    /** What the job that is asking asks again about, null when none asks again; called with the lock held. */
    private Again again() {
        return running != null && running.subject instanceof Uncategorised u ? u.again : null;
    }

    /**
     * A proposal with what asking again came to: the lines are added after its own, which stay as they are;
     * the questions that were sent give way, the others stay as they are, and the ones that came back follow
     * them; the notes follow its notes.
     */
    private static Proposal joined(Proposal p, Again again, List<Entry> entries, List<Posed> posed, String notes) {
        List<Entry> lines = new ArrayList<>(p.lines());
        lines.addAll(entries);
        List<Posed> questions = new ArrayList<>(p.questions());
        questions.removeIf(q -> again.ids().contains(q.id()));
        questions.addAll(posed);
        return p.with(lines, questions, Stream.of(p.notes(), notes).filter(n -> !n.isEmpty())
                .collect(Collectors.joining("\n")));
    }

    /**
     * The proposal for a client that was not given it yet, which this says it now was: so the screen is put
     * in front of the user once.
     */
    public boolean takeUnshown() {
        synchronized (lock) {
            if (proposal == null || proposal.shown()) {
                return false;
            }
            proposal = proposal.asShown();
            return true;
        }
    }

    /**
     * The proposal that waits with every line as it stands now. The counts of a rule line come from
     * {@link RuleService#preview}, which tests the rules on every transaction, once for each such line; so
     * how the lines stand is kept until a change is logged, and accepting a line or not reads nothing again.
     */
    public Optional<Waiting> waiting() {
        Proposal p;
        boolean asking;
        synchronized (lock) {
            p = proposal;
            asking = p != null && again() != null && again().joins() == p.serial();
        }
        if (p == null) {
            return Optional.empty();
        }
        return Optional.of(db.read(sql -> {
            long change = stores.changes().newest(sql);
            Stood kept;
            synchronized (lock) {
                kept = stood;
            }
            if (kept != null && kept.serial() == p.serial() && kept.rev() == p.rev() && kept.change() == change) {
                List<Standing> lines = new ArrayList<>();
                kept.waiting().lines().forEach(s -> lines.add(s.with(p.lines().get(s.n() - 1))));
                return new Waiting(p, lines, kept.waiting().questions().stream()
                        .map(q -> q.with(p.question(q.posed().id()).orElseThrow())).toList(),
                        kept.waiting().accounts(), kept.waiting().has(), kept.waiting().became(), asking);
            }
            Waiting found = standing(sql, p);
            synchronized (lock) {
                stood = new Stood(p.serial(), p.rev(), change, found);
            }
            return found;
        }).with(asking));
    }

    private Waiting standing(Sql sql, Proposal p) {
        List<Rule> saved = stores.rules().all(sql);
        Map<String, Classification> classes = stores.classes().all(sql);
        Set<String> asked = Set.copyOf(p.keys());
        Set<String> would = new HashSet<>();
        Set<String> once = new HashSet<>();
        List<Standing> lines = new ArrayList<>();
        for (Entry entry : p.lines()) {
            lines.add(switch (entry.line()) {
                case Answer.RuleLine r -> standing(lines.size() + 1, entry, r, saved, asked, would);
                case Answer.OnceLine o -> {
                    once.add(o.txnKey());
                    yield standing(lines.size() + 1, entry, o.txnKey(), p, classes);
                }
                case Answer.RefusedOnce o -> standing(lines.size() + 1, entry, o.txnKey(), p, classes);
                case Answer.RefusedRule r ->
                    new Standing(lines.size() + 1, entry, false, null, null, 0, 0, null, null);
            });
        }
        Set<String> questioned = p.questions().stream().filter(q -> q.ask() instanceof Answer.Question)
                .flatMap(q -> ((Answer.Question) q.ask()).txnKeys().stream()).collect(Collectors.toSet());
        Map<String, Long> has = new HashMap<>();
        for (String key : asked) {
            Classification now = classes.get(key);
            if (now != null && (now.categoryId() != null || now.excluded())) {
                has.put(key, now.categoryId() != null ? now.categoryId() : now.excludedId());
            }
        }
        return new Waiting(p, lines, p.questions().stream().map(q -> asks(q, p, classes)).toList(),
                stores.accounts().all(sql).stream().collect(Collectors.toMap(Account::id, Account::name)), has,
                became(asked, classes, would, once, questioned), false);
    }

    /**
     * What became of the transactions asked about: {@code would} are those a suggested rule would give a
     * category, {@code once} those of the lines that categorise once, {@code questioned} those of the
     * questions.
     */
    private static Became became(Set<String> asked, Map<String, Classification> classes, Set<String> would,
            Set<String> once, Set<String> questioned) {
        int rules = 0;
        int singly = 0;
        int questions = 0;
        for (String key : asked) {
            Classification now = classes.get(key);
            if (would.contains(key) || now != null && now.source() == Classification.Source.RULE) {
                rules++;
            } else if (once.contains(key) || now != null && !uncategorized(now)) {
                singly++;
            } else if (questioned.contains(key)) {
                questions++;
            }
        }
        return new Became(rules, singly, questions, asked.size() - rules - singly - questions);
    }

    private static Asks asks(Posed q, Proposal p, Map<String, Classification> classes) {
        List<String> keys = switch (q.ask()) {
            case Answer.Question asked -> asked.txnKeys();
            case Answer.RefusedQuestion refused -> refused.txnKeys();
        };
        List<AskedTxn> txns = keys.stream()
                .map(key -> p.about().stream().filter(t -> t.key().equals(key)).findFirst().orElseThrow())
                .sorted(Comparator.comparing(AskedTxn::date).reversed()).toList();
        return new Asks(q, txns, txns.stream().filter(t -> uncategorized(classes.get(t.key()))).toList());
    }

    /** Whether a transaction is still there and still without a category that anything gives it. */
    private static boolean uncategorized(Classification now) {
        return now != null && now.source() == Classification.Source.NONE && !now.excluded();
    }

    /**
     * A rule line as it stands. To {@code would} it adds the transactions asked about that the rule would
     * give a category.
     */
    private Standing standing(int n, Entry entry, Answer.RuleLine line, List<Rule> saved, Set<String> asked,
            Set<String> would) {
        Rule replaces = byId(saved, line.replaces());
        Rule before = byId(saved, line.before());
        if (saved.stream().anyMatch(r -> sets(r.spec(), line.spec()))) {
            return new Standing(n, entry, true, replaces, before, 0, 0, null, null);
        }
        if (line.replaces() != null && replaces == null) {
            return new Standing(n, entry, false, null, before, 0, 0, null,
                    "The rule it was to take the place of is no longer there.");
        }
        try {
            RuleService.Preview preview = rules.preview(line.replaces(), line.spec(), place(line), Page.WHOLE);
            preview.listed().stream().filter(e -> asked.contains(e.txnKey()) && e.changesCategory())
                    .forEach(e -> would.add(e.txnKey()));
            int decides = (int) preview.listed().stream().filter(e -> asked.contains(e.txnKey())
                    && (e.changesCategory() || e.changesMerchant())).count();
            return new Standing(n, entry, false, replaces, before, decides, preview.changed() - decides, null, null);
        } catch (DomainException e) {
            return new Standing(n, entry, false, replaces, before, 0, 0, null, e.getMessage());
        }
    }

    /** A once line, refused or not: {@code key} is null when the answer named no transaction asked about. */
    private static Standing standing(int n, Entry entry, String key, Proposal p, Map<String, Classification> classes) {
        AskedTxn txn = p.about().stream().filter(t -> t.key().equals(key)).findFirst().orElse(null);
        Classification now = key == null ? null : classes.get(key);
        if (entry.refused() || txn == null) {
            return new Standing(n, entry, false, null, null, 0, 0, txn, null);
        }
        return now == null
                ? new Standing(n, entry, false, null, null, 0, 0, txn, "The transaction is no longer there.")
                : new Standing(n, entry, !uncategorized(now), null, null, 0, 0, txn, null);
    }

    private static Rule byId(List<Rule> saved, Long id) {
        return id == null ? null : saved.stream().filter(r -> r.id() == id).findFirst().orElse(null);
    }

    /** Whether a saved rule tests and sets what a suggested one does, whatever its note says. */
    public static boolean sets(RuleSpec saved, RuleSpec suggested) {
        return saved.conditions().equals(suggested.conditions())
                && Objects.equals(saved.categoryId(), suggested.categoryId())
                && Objects.equals(saved.merchantName(), suggested.merchantName());
    }

    /** Where a rule line's new rule goes: before the rule it names, and otherwise last. */
    public static RuleService.Place place(Answer.RuleLine line) {
        return line.before() == null ? RuleService.Place.LAST : new RuleService.Place.Before(line.before());
    }

    /**
     * The rule a line is written as: what it suggests, with a note that says Claude suggested it and why
     * (03 §7.1). A rule that takes the place of {@code replaced} keeps the note that one has.
     */
    public static RuleSpec written(Answer.RuleLine line, Rule replaced) {
        String kept = replaced == null ? null : replaced.spec().note();
        return new RuleSpec(line.spec().conditions(), line.spec().categoryId(), line.spec().merchantName(),
                kept != null ? kept : note(line.why()));
    }

    /** The note of a rule that Claude suggested for the reason {@code why}, which may be empty. */
    static String note(String why) {
        return "Suggested by Claude" + (why.isEmpty() ? "" : ": " + why);
    }

    /**
     * Accepts the line of that number, or no longer does.
     *
     * @return whether it is accepted now
     */
    public boolean toggle(int n) {
        synchronized (lock) {
            Entry entry = entry(n);
            if (entry.refused()) {
                throw new DomainException("A line that is refused cannot be accepted.");
            }
            proposal = proposal.with(n, new Entry(entry.line(), !entry.accepted(), entry.failed()));
            return !entry.accepted();
        }
    }

    /**
     * The question of that id as it stands, which can be answered: it is not refused, a transaction of it is
     * still uncategorised, and Claude is not being asked about it just now.
     */
    public Asks answerable(long id) {
        Waiting waiting = waiting().orElseThrow(() -> new DomainException(NO_PROPOSAL));
        Asks q = waiting.questions().stream().filter(a -> a.posed().id() == id).findFirst()
                .orElseThrow(() -> new DomainException(NO_QUESTION));
        if (q.posed().refused()) {
            throw new DomainException("A question that is refused cannot be answered.");
        }
        if (q.done()) {
            throw new DomainException("Its transactions have a category now, so nothing is left to answer.");
        }
        if (waiting.asking()) {
            throw new DomainException(BUSY);
        }
        return q;
    }

    /**
     * Answers a question in words, which wait there until Claude is asked again ({@link #askAgain}). No
     * words take an answer back.
     */
    public void answer(long id, String words) {
        answerable(id);
        synchronized (lock) {
            Posed now = current(id);
            proposal = proposal.with(new Posed(id, now.ask(), words.isBlank() ? null : words.strip()));
        }
    }

    /**
     * Answers a question with a category for its transactions, once: the question goes, and in its place
     * comes a once line, accepted, for each of its transactions that is still uncategorised.
     *
     * @return how many lines that made
     */
    public int answerOnce(long id, long categoryId) {
        Asks q = answerable(id);
        if (db.read(sql -> stores.categories().all(sql)).stream().noneMatch(c -> c.id() == categoryId
                && !c.archived() && c.kind() != CategoryKind.EXCLUDED)) {
            throw new DomainException("That is not a category that can be given.");
        }
        synchronized (lock) {
            current(id);
            List<Entry> lines = new ArrayList<>(proposal.lines());
            q.left().forEach(t -> lines.add(Entry.of(new Answer.OnceLine(t.key(), categoryId,
                    "Your answer to: " + q.posed().ask().question()))));
            proposal = proposal.with(lines, proposal.questions().stream().filter(other -> other.id() != id).toList(),
                    proposal.notes());
            return q.left().size();
        }
    }

    /** The question of that id of the proposal as it is at this moment; called with the lock held. */
    private Posed current(long id) {
        if (proposal == null) {
            throw new DomainException(NO_PROPOSAL);
        }
        return proposal.question(id).orElseThrow(() -> new DomainException(NO_QUESTION));
    }

    /**
     * Starts a job about the open questions the user answered in words (03 §7.1): each with its answer, and
     * the transactions of those questions that are still uncategorised. What the job comes to joins the
     * proposal, where those questions give way to it. A question without an answer is not sent and stays as
     * it is. There has to be an answer to send, and no job asking.
     */
    public void askAgain() {
        Waiting waiting = waiting().orElseThrow(() -> new DomainException(NO_PROPOSAL));
        List<Asks> sent = waiting.questions().stream().filter(Asks::answered).toList();
        synchronized (lock) {
            if (running != null) {
                throw new DomainException(BUSY);
            }
            if (!waiting.proposal().equals(proposal)) {
                throw new DomainException("The suggestions changed just now. Ask again.");
            }
            if (sent.isEmpty()) {
                throw new DomainException(NO_ANSWER);
            }
            Again again = new Again(proposal.serial(),
                    sent.stream().map(q -> q.posed().id()).collect(Collectors.toSet()),
                    sent.stream().map(q -> new OpenQuestion(q.left().stream().map(AskedTxn::key).toList(),
                            q.posed().ask().question(), q.posed().answer())).toList(),
                    proposal.taken());
            LOG.log(System.Logger.Level.INFO, "assist: asking again: {0} questions", plain(sent.size()));
            begin(new Uncategorised(sent.stream().flatMap(q -> q.left().stream()).distinct().toList(), 0,
                    proposal.files(), again));
        }
    }

    /** The line of that number of the proposal that waits. */
    private Entry entry(int n) {
        if (proposal == null) {
            throw new DomainException(NO_PROPOSAL);
        }
        if (n < 1 || n > proposal.lines().size()) {
            throw new DomainException("The suggestions have no line " + n + ".");
        }
        return proposal.lines().get(n - 1);
    }

    /**
     * Writes the accepted lines that are not done, in the proposal's order, each as the edit a user would
     * make: a rule line through {@link RuleService}, a once line through {@link DecisionService}. A new rule
     * goes before the rule its line named where that rule is now, and last when it named none or that rule is
     * gone. The first line that cannot be written stops it: that line stays with why, and those before it are
     * written. When none fails the proposal is gone, the lines that were not accepted with it.
     */
    public Applied apply() {
        Waiting waiting = waiting().orElseThrow(() -> new DomainException(NO_PROPOSAL));
        int ruleLines = 0;
        int once = 0;
        Standing failed = null;
        String why = null;
        for (Standing s : waiting.lines()) {
            if (!s.pending()) {
                continue;
            }
            try {
                if (s.trouble() != null) {
                    throw new DomainException(s.trouble());
                }
                switch (s.entry().line()) {
                    case Answer.RuleLine r -> {
                        write(r);
                        ruleLines++;
                    }
                    case Answer.OnceLine o -> {
                        decisions.setCategory(o.txnKey(), o.categoryId());
                        once++;
                    }
                    default -> throw new IllegalStateException("a refused line is never pending");
                }
            } catch (DomainException e) {
                failed = s;
                why = e.getMessage();
                break;
            }
        }
        Set<Long> open = failed != null ? Set.of() : db.read(sql -> {
            Map<String, Classification> classes = stores.classes().all(sql);
            return waiting.proposal().questions().stream()
                    .filter(q -> asks(q, waiting.proposal(), classes).open()).map(Posed::id)
                    .collect(Collectors.toSet());
        });
        synchronized (lock) {
            LOG.log(System.Logger.Level.INFO, "assist: applied {0} rules, {1} once{2}",
                    plain(ruleLines, once, failed == null ? "" : ", line " + failed.n() + " failed"));
            if (proposal == null || proposal.serial() != waiting.proposal().serial()) {
                return new Applied(ruleLines, once, why, 0);
            }
            if (failed != null) {
                proposal = proposal.with(failed.n(), new Entry(failed.entry().line(), true, why));
                return new Applied(ruleLines, once, why, 0);
            }
            List<Posed> left = proposal.questions().stream().filter(q -> open.contains(q.id())).toList();
            proposal = left.isEmpty() ? null : proposal.with(List.of(), left, proposal.notes());
            return new Applied(ruleLines, once, null, left.size());
        }
    }

    private void write(Answer.RuleLine line) {
        if (line.replaces() == null) {
            rules.add(written(line, null), place(line));
        } else {
            rules.update(line.replaces(), written(line, rules.byId(line.replaces()).orElse(null)));
        }
    }

    /**
     * Drops the proposal that waits, and a job that failed; a job that asks again about the proposal is
     * stopped, since its answer would have nothing to join.
     *
     * @return whether there was either
     */
    public boolean dismiss() {
        synchronized (lock) {
            boolean any = proposal != null || job instanceof Job.Failed;
            if (again() != null) {
                cancel();
            }
            proposal = null;
            if (job instanceof Job.Failed) {
                job = new Job.None();
            }
            return any;
        }
    }
}
