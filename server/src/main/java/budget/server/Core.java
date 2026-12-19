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

package budget.server;

import static budget.core.model.LogParams.plain;

import budget.core.app.AccountService;
import budget.core.app.AssistService;
import budget.core.app.Assistant;
import budget.core.app.BackupFailed;
import budget.core.app.BackupService;
import budget.core.app.ClaudeProgram;
import budget.core.app.ConfigExportService;
import budget.core.app.ReparseService;
import budget.core.app.Retention;
import budget.core.app.Services;
import budget.core.app.SnapshotReason;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.formats.Formats;
import budget.core.model.AccountConfig;
import budget.core.rpc.JsonRpcDispatcher;
import budget.core.rpc.UiMethods;
import budget.core.store.ArchiveStore;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.Migrator;
import budget.core.store.OwnerOnly;
import budget.core.store.Stores;
import budget.core.view.ProtocolJson;
import budget.core.view.screens.Ending;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;

/**
 * The running core (09 §6): closes the home to other accounts, reads {@code core.yaml}, opens the database and
 * migrates it (after a snapshot, if it holds an older schema), syncs the accounts, gives a database without
 * categories the default ones, brings every transaction's classification up to date, builds the services and
 * the dispatcher, serves them, and starts the nightly backup. {@link #close} stops accepting, lets running
 * requests and a snapshot that is being taken finish, both within the one grace period, stops a question to
 * Claude that is being asked, and closes the database.
 */
public final class Core implements AutoCloseable {
    public static final String VERSION = "0.1.0";
    public static final String DATABASE = "budget.sqlite3";
    public static final int EXPIRY_WARNING_DAYS = 60;
    public static final Duration GRACE = Duration.ofSeconds(30);

    private static final System.Logger LOG = System.getLogger(Core.class.getName());

    private final Db db;
    private final RpcServer server;
    private final BackupScheduler scheduler;
    private final AssistService assist;
    private final Ending certificate;
    private final Clock clock;
    private final AtomicBoolean closed = new AtomicBoolean();

    private Core(Db db, RpcServer server, BackupScheduler scheduler, AssistService assist, Ending certificate,
            Clock clock) {
        this.db = db;
        this.server = server;
        this.scheduler = scheduler;
        this.assist = assist;
        this.certificate = certificate;
        this.clock = clock;
    }

    /** Starts the core on {@code home}, writing a starter {@code core.yaml} there if it has none. */
    public static Core start(Path home, PkiSource pki, Clock clock) throws StartupException, IOException {
        return start(home, pki, clock, Thread::sleep, new Migrator());
    }

    /**
     * As {@link #start(Path, PkiSource, Clock)}, with the backup thread waiting as {@code pause} has it and the
     * database brought to the schema of {@code migrator}.
     */
    static Core start(Path home, PkiSource pki, Clock clock, BackupScheduler.Pause pause, Migrator migrator)
            throws StartupException, IOException {
        closeToOthers(home);
        FormatRegistry formats = Formats.registry();
        Set<String> formatIds = formats.formats().stream().map(SourceFormat::id).collect(Collectors.toSet());
        CoreConfig config = new ConfigLoader(formatIds).load(home);
        SSLContext tls;
        try {
            tls = RpcServer.tls(pki);
        } catch (GeneralSecurityException e) {
            throw new StartupException("cannot build TLS from the certificates: " + e.getMessage(), e);
        }
        Ending certificate = certificate(pki);
        WebFiles web = WebFiles.load();
        Db db = new Db(home.resolve(DATABASE));
        try {
            CoreConfig.Backup backup = config.backup();
            Stores stores = Stores.over(new ChangeLog(clock));
            ConfigExportService export = new ConfigExportService(db, stores, clock);
            BackupService backups = new BackupService(db, stores, home, clock,
                    new Retention(backup.keepDaily(), backup.keepMonthly()), export);
            migrate(db, migrator, backups);
            Optional<Assistant> assistant = Optional.ofNullable(config.assistant()).map(a -> new ClaudeProgram(
                    a.program(), new Assistant.With(a.model(), a.effort(), Duration.ofSeconds(a.timeoutSeconds()),
                            a.maxTransactions())));
            Services services = Services.over(db, stores, home, formats, clock, export, backups, assistant);
            syncAccounts(db, stores, services.accounts(), config.accounts());
            services.categories().seedDefaults();
            // The classification is a cache, and the normaliser may have changed since the last run.
            db.write(services.categorizer()::recomputeAll);
            ReparseService reparse = new ReparseService(db, stores, new ArchiveStore(home, clock), formats,
                    services.ledger(), services.categorizer(), backups);
            JsonRpcDispatcher dispatcher = new JsonRpcDispatcher(
                    UiMethods.registry(services, export, reparse, clock, Optional.of(certificate)),
                    new ProtocolJson(), clock, VERSION);
            CoreConfig.Listen listen = config.listen();
            RpcServer server;
            try {
                server = new RpcServer(new InetSocketAddress(listen.host(), listen.port()), tls,
                        config.allowedNetworks(), dispatcher::handle, web, clock);
            } catch (IOException e) {
                throw new StartupException("cannot listen on " + listen.host() + ":" + listen.port() + ": "
                        + e.getMessage(), e);
            }
            server.start();
            if (certificate.soon(clock)) {
                LOG.log(System.Logger.Level.WARNING, "the server certificate ends " + certificate.at() + ", "
                        + certificate.daysLeft(clock) + " days from now: renew it (scripts/pki issue-server) and "
                        + "redeploy");
            }
            BackupScheduler scheduler = new BackupScheduler(backups, backup.hour(), clock, pause);
            scheduler.start();
            return new Core(db, server, scheduler, services.assist(), certificate, clock);
        } catch (StartupException | RuntimeException e) {
            db.close();
            throw e;
        }
    }

    /** Takes from a home that is there whatever lets another account into it (06 §5). */
    private static void closeToOthers(Path home) throws StartupException {
        OwnerOnly.Tightened tightened;
        try {
            tightened = OwnerOnly.tightenHome(home, home.resolve(DATABASE));
        } catch (IOException e) {
            throw new StartupException("the home folder " + home + " cannot be closed to other accounts (" + e
                    + "): every file and folder in it must belong to the account the core runs as", e);
        }
        if (tightened.any()) {
            LOG.log(System.Logger.Level.INFO, "closed to other accounts: {0} folders, {1} files",
                    plain(tightened.folders(), tightened.files()));
        }
    }

    /**
     * Brings the database to the migrator's schema. One that holds an older schema is snapshotted first (04 §4)
     * and is not touched if the snapshot fails; a new one has nothing to keep.
     */
    private static void migrate(Db db, Migrator migrator, BackupService backups) throws StartupException {
        int version = Migrator.versionOf(db);
        if (version > 0 && version < migrator.target()) {
            try {
                backups.snapshot(SnapshotReason.MIGRATION);
            } catch (BackupFailed e) {
                throw new StartupException("the database is at schema version " + version + " and this build "
                        + "migrates it to " + migrator.target() + ", but not without a snapshot first, and "
                        + e.getMessage() + ". The database is unchanged.", e);
            }
            LOG.log(System.Logger.Level.INFO, "migrating the database from schema version {0} to {1}",
                    plain(version, migrator.target()));
        }
        migrator.migrate(db);
    }

    /** Refuses to drop an account id that transactions carry (09 §4); a listed-no-more one without is deactivated. */
    private static void syncAccounts(Db db, Stores stores, AccountService accounts,
            List<AccountConfig> configured) throws StartupException {
        Set<String> listed = configured.stream().map(AccountConfig::id).collect(Collectors.toSet());
        List<String> missing = db.read(stores.txns()::accountIds).stream()
                .filter(id -> !listed.contains(id)).toList();
        if (!missing.isEmpty()) {
            throw new StartupException("core.yaml no longer lists account " + String.join(", ", missing)
                    + ", which has transactions. Account ids are part of transaction keys and permanent: "
                    + "put the account back (its name may change).");
        }
        accounts.sync(configured);
    }

    /**
     * The end of the server's certificate, which the dashboard says from {@link #EXPIRY_WARNING_DAYS} days
     * before with where the guide says what to do (06 §1): once it has ended no client connects.
     */
    private static Ending certificate(PkiSource pki) {
        return new Ending("Server certificate", pki.serverCertificate().getNotAfter().toInstant(),
                EXPIRY_WARNING_DAYS,
                "Guide, \"Renewing the server's certificate\": scripts/pki issue-server on the core's Mac.");
    }

    public InetSocketAddress address() {
        return server.address();
    }

    public Ending certificate() {
        return certificate;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            Instant deadline = clock.instant().plus(GRACE);
            scheduler.stop();
            server.stop(GRACE);
            assist.close();
            Duration left = Duration.between(clock.instant(), deadline);
            if (!scheduler.awaitEnd(left.isNegative() ? Duration.ZERO : left)) {
                LOG.log(System.Logger.Level.WARNING, "a snapshot is still being taken after {0} seconds",
                        plain(GRACE.toSeconds()));
            }
            if (!assist.awaitEnd(left.isNegative() ? Duration.ZERO : left)) {
                LOG.log(System.Logger.Level.WARNING, "the program asked for Claude has not stopped");
            }
            db.close();
        }
    }
}
