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

package budget.tools.scrub;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * {@code scripts/scrub-samples}: {@code check}, {@code census} and {@code write} over a folder of
 * exports. Only {@code write} writes files, and only into the samples folder, after every check has
 * passed in memory. Files are named in output and in the engine only by a label ({@code file-1} ...
 * in size order), never by their names or paths.
 */
public final class ScrubSamples {
    static final int KEY_BYTES = 32;

    static final String REPLACE = "--replace";

    private final AllowList allow;
    private final SecureRandom random;
    private final PrintStream out;
    private final UnaryOperator<Mapping> mappingWrapper;

    public ScrubSamples(AllowList allow, SecureRandom random, PrintStream out) {
        this(allow, random, out, UnaryOperator.identity());
    }

    /** {@code mappingWrapper} wraps the keyed mapping of {@code write}; tests use it to plant a fault. */
    ScrubSamples(AllowList allow, SecureRandom random, PrintStream out, UnaryOperator<Mapping> mappingWrapper) {
        this.allow = allow;
        this.random = random;
        this.out = out;
        this.mappingWrapper = mappingWrapper;
    }

    public static void main(String[] args) {
        System.exit(new ScrubSamples(AllowList.standard(), new SecureRandom(), System.out).run(args));
    }

    /** Returns the exit status: 0 all well, 1 a file or check did not pass, 2 usage or folder error. */
    public int run(String... args) {
        boolean write = args.length >= 1 && args[0].equals("write");
        boolean usage = write
                ? args.length == 3 || (args.length == 4 && args[3].equals(REPLACE))
                : args.length == 2 && (args[0].equals("check") || args[0].equals("census"));
        if (!usage) {
            out.println("usage: scrub-samples check|census <folder> | write <folder> <samples folder> [" + REPLACE + "]");
            return 2;
        }
        Path folder = Path.of(args[1]);
        if (!Files.isDirectory(folder)) {
            out.println("scrub-samples: no folder at " + folder);
            return 2;
        }
        Path samples = write ? Path.of(args[2]) : null;
        boolean replace = args.length == 4;
        if (write) {
            String refusal = refusal(samples, replace);
            if (refusal != null) {
                out.println("scrub-samples: " + refusal);
                return 1;
            }
        }
        List<ExportFile> files;
        try {
            files = labelled(folder);
        } catch (IOException | RuntimeException e) {
            out.println("scrub-samples: the folder's files could not be read");
            return 2;
        }
        if (files.isEmpty()) {
            out.println("scrub-samples: the folder holds no files");
            return 1;
        }
        try {
            return switch (args[0]) {
                case "check" -> check(files);
                case "census" -> census(files);
                default -> write(files, samples, replace);
            };
        } catch (RuntimeException e) {
            out.println("scrub-samples: unexpected " + e.getClass().getSimpleName());
            return 1;
        }
    }

    /** A file of the folder and the label it is named by. */
    record Labelled(String label, Path path) {}

    /** Regular, non-hidden files directly in the folder, smallest first, named {@code file-1} ... */
    static List<ExportFile> labelled(Path folder) throws IOException {
        List<ExportFile> files = new ArrayList<>();
        for (Labelled l : labels(folder)) {
            files.add(new ExportFile(l.label(), Files.readAllBytes(l.path())));
        }
        return files;
    }

    /** The labels of {@link #labelled}, with the paths they stand for. */
    static List<Labelled> labels(Path folder) throws IOException {
        record Entry(Path path, long size) {}
        List<Entry> entries = new ArrayList<>();
        try (Stream<Path> s = Files.list(folder)) {
            for (Path p : s.toList()) {
                if (Files.isRegularFile(p) && !p.getFileName().toString().startsWith(".")) {
                    entries.add(new Entry(p, Files.size(p)));
                }
            }
        }
        entries.sort(Comparator.comparingLong(Entry::size).thenComparing(e -> e.path().getFileName().toString()));
        List<Labelled> out = new ArrayList<>();
        for (Entry e : entries) {
            out.add(new Labelled("file-" + (out.size() + 1), e.path()));
        }
        return out;
    }

    private int check(List<ExportFile> files) {
        Scrubber scrubber = new Scrubber(allow);
        Census census = new Census(allow);
        List<ExportFile> passed = new ArrayList<>();
        for (ExportFile f : files) {
            Census.FileReport r = census.file(f);
            String what = f.name() + "  " + (r.layout() == null ? "no layout" : r.layout().name())
                    + "  rows " + (r.layout() == null ? "-" : Integer.toString(r.rows())) + "  identity: ";
            try {
                byte[] again = scrubber.identity(List.of(f)).get(0).bytes();
                if (Arrays.equals(again, f.bytes())) {
                    passed.add(f);
                    out.println(what + "byte-exact");
                } else {
                    out.println(what + "output differs from input");
                }
            } catch (ScrubException e) {
                out.println(what + "stopped: " + e.getMessage());
            }
        }
        if (passed.isEmpty()) {
            out.println("keyed run: not run, no file passed the identity run");
            return 1;
        }
        String scope = "keyed run over " + passed.size() + " of " + files.size() + " files: ";
        byte[] key = new byte[KEY_BYTES];
        random.nextBytes(key);
        try {
            scrubber.scrub(passed, key);
            out.println(scope + "self check passed");
        } catch (ScrubException e) {
            out.println(scope + (e.selfCheck() ? "self check failed: " : "stopped: ")
                    + e.getMessage());
            return 1;
        } finally {
            Arrays.fill(key, (byte) 0);
        }
        return passed.size() == files.size() ? 0 : 1;
    }

    /** Why {@code write} may not use the samples folder, or null if it may. */
    private static String refusal(Path samples, boolean replace) {
        if (!Files.exists(samples, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        if (!Files.isDirectory(samples, LinkOption.NOFOLLOW_LINKS)) {
            return "the samples folder exists and is not a folder";
        }
        try (Stream<Path> s = Files.list(samples)) {
            if (s.findAny().isPresent() && !replace) {
                return "the samples folder is not empty; give " + REPLACE + " to replace it";
            }
        } catch (IOException e) {
            return "the samples folder could not be read";
        }
        return null;
    }

    private int write(List<ExportFile> files, Path samplesFolder, boolean replace) {
        Samples samples = new Samples(allow);
        byte[] key = new byte[KEY_BYTES];
        random.nextBytes(key);
        Samples.Result r;
        try {
            r = samples.make(files, runs -> mappingWrapper.apply(samples.keyed(key, runs)));
        } catch (ScrubException e) {
            out.println("scrub-samples: stopped, nothing written: " + e.getMessage());
            return 1;
        } finally {
            Arrays.fill(key, (byte) 0);
        }

        out.println("rows per layout (every row is kept):");
        for (Layout l : Layout.ALL) {
            if (r.rows().containsKey(l)) {
                out.println("  " + l.name() + ": " + r.rows().get(l));
            }
        }
        out.println("census shapes: " + r.shapes() + ", covered " + r.covered());

        String prefix = samplesFolder.getFileName() + "/";
        try {
            if (replace) {
                clear(samplesFolder);
            }
            for (Samples.Sample s : r.samples()) {
                Path target = samplesFolder.resolve(s.path());
                Files.createDirectories(target.getParent());
                Files.write(target, s.file().bytes(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            }
        } catch (IOException e) {
            out.println("scrub-samples: writing the samples failed");
            return 2;
        }
        for (Samples.Sample s : r.samples()) {
            out.println(String.format(Locale.ROOT, "  %s%s  rows %d  %s to %s", prefix, s.path(), s.rows(),
                    s.first(), s.last()));
        }
        out.println("wrote " + r.samples().size() + " files");
        return 0;
    }

    /** Deletes everything inside the folder, not the folder itself; links are removed, never followed. */
    private static void clear(Path folder) throws IOException {
        List<Path> inside;
        try (Stream<Path> s = Files.walk(folder)) {
            inside = s.filter(p -> !p.equals(folder)).sorted(Comparator.reverseOrder()).toList();
        }
        for (Path p : inside) {
            Files.delete(p);
        }
    }

    private int census(List<ExportFile> files) {
        Census census = new Census(allow);
        census.render(census.of(files)).forEach(out::println);
        return 0;
    }
}
