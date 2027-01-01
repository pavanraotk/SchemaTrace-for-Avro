package io.github.pavanraotk.schematrace.git;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.github.pavanraotk.schematrace.core.Analysis;
import io.github.pavanraotk.schematrace.core.CompatibilityAnalyzer;
import io.github.pavanraotk.schematrace.core.ParseResult;
import io.github.pavanraotk.schematrace.core.SchemaReader;
import io.github.pavanraotk.schematrace.core.Verdict;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.Failure;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.Result.Found;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.Result.NotFound;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Uses real repositories and the installed Git. */
class GitBaselineReaderTest {

    private static final Path GIT = Stream.of(System.getenv("PATH").split(File.pathSeparator))
            .flatMap(folder -> Stream.of(new File(folder, "git"), new File(folder, "git.exe")))
            .filter(File::canExecute)
            .map(file -> file.toPath().toAbsolutePath())
            .findFirst()
            .orElseThrow();

    private static final String V1 = "{\"type\":\"record\",\"name\":\"Order\",\"fields\":[{\"name\":\"id\",\"type\":\"string\"}]}";
    private static final String V2 = V1.replace("}]}", "},{\"name\":\"currency\",\"type\":\"string\"}]}");

    @TempDir
    Path temp;

    private Path repository;
    private Path schema;
    private final GitBaselineReader reader = new GitBaselineReader(GIT, Duration.ofSeconds(20));

    @BeforeEach
    void createRepository() throws Exception {
        repository = Files.createDirectory(temp.resolve("repo"));
        schema = repository.resolve("orders/src/main/avro/Order.avsc");
        Files.createDirectories(schema.getParent());
        git(repository, "init", "--quiet", "--initial-branch=main");
        Files.writeString(schema, V1);
        commit("first");
        git(repository, "tag", "-a", "v1", "-m", "v1");
        git(repository, "branch", "release/1.x");
        Files.writeString(schema, V2);
        commit("second");
    }

    private void commit(String message) throws Exception {
        git(repository, "add", ".");
        git(repository, "commit", "--quiet", "-m", message);
    }

    private static String git(Path folder, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(GIT.toString(), "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false", "-c", "core.autocrlf=false", "-c", "protocol.file.allow=always"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
        return output.strip();
    }

    private String textAt(String reference) {
        return assertInstanceOf(Found.class, reader.read(schema, reference, () -> false)).text();
    }

    private Failure failure(Path file, String reference) {
        return assertInstanceOf(NotFound.class, reader.read(file, reference, () -> false)).failure();
    }

    @Test
    void readsHeadBranchTagAndCommitFromAModule() throws Exception {
        assertEquals(V2, textAt("HEAD"));
        assertEquals(V1, textAt("release/1.x"));
        assertEquals(V1, textAt("v1"));
        String first = git(repository, "rev-parse", "HEAD~1");
        assertEquals(V1, textAt(first.substring(0, 10)));

        Found found = (Found) reader.read(schema, "v1", () -> false);
        assertEquals(first, found.commit());
        assertEquals("orders/src/main/avro/Order.avsc", found.repositoryPath());
    }

    @Test
    void comparesTheWorkingTextWithACommit() {
        ParseResult baseline = SchemaReader.read(textAt("v1"));
        Analysis analysis = CompatibilityAnalyzer.analyze(baseline, SchemaReader.read(V2));
        assertEquals(Verdict.INCOMPATIBLE, analysis.backward());
        assertEquals(Verdict.COMPATIBLE, analysis.forward());
    }

    /** The last row of the PRD matrix. */
    @Test
    void aFileMissingFromTheBaselineIsUnknown() throws Exception {
        Path added = Files.writeString(schema.resolveSibling("Added.avsc"), V1);
        assertEquals(Failure.FILE_NOT_AT_REFERENCE, failure(added, "HEAD"));

        Analysis analysis = CompatibilityAnalyzer.analyze(ParseResult.unavailable("missing"), SchemaReader.read(V1));
        assertEquals(Verdict.UNKNOWN, analysis.backward());
        assertEquals(Verdict.UNKNOWN, analysis.forward());
        assertEquals(Verdict.UNKNOWN, analysis.full());
    }

    @Test
    void reportsUnknownAndUnsafeReferences() {
        for (String reference : List.of("nope", "", "--all", "-h", "HEAD:orders", "v1; echo x")) {
            assertEquals(Failure.UNKNOWN_REFERENCE, failure(schema, reference), reference);
        }
    }

    @Test
    void reportsAMissingRepositoryAndAMissingGit() throws Exception {
        Path outside = Files.writeString(Files.createDirectory(temp.resolve("plain")).resolve("Order.avsc"), V1);
        assertEquals(Failure.NOT_A_REPOSITORY, failure(outside, "HEAD"));

        var noGit = new GitBaselineReader(temp.resolve("no-git").toAbsolutePath(), Duration.ofSeconds(5));
        assertEquals(new NotFound(Failure.GIT_UNAVAILABLE), noGit.read(schema, "HEAD", () -> false));
    }

    @Test
    void reportsARepositoryWithoutCommitsAndACancelledRead() throws Exception {
        Path empty = Files.createDirectory(temp.resolve("empty"));
        git(empty, "init", "--quiet");
        assertEquals(Failure.UNKNOWN_REFERENCE, failure(Files.writeString(empty.resolve("Order.avsc"), V1), "HEAD"));
        assertEquals(new NotFound(Failure.CANCELLED), reader.read(schema, "HEAD", () -> true));
    }

    @Test
    void doesNotTreatFileNamesAsPatterns() throws Exception {
        // Not "*", which Windows does not allow in names.
        Path odd = Files.writeString(schema.resolveSibling("Order[1] é.avsc"), V1);
        assertEquals(Failure.FILE_NOT_AT_REFERENCE, failure(odd, "HEAD"));
        commit("odd name");
        assertInstanceOf(Found.class, reader.read(odd, "HEAD", () -> false));
    }

    /** Git then prints BAD instead of a size. Newer versions do the same for a file a partial clone has not downloaded. */
    @Test
    void reportsAnObjectThatIsMissing() throws Exception {
        String object = git(repository, "rev-parse", "HEAD:orders/src/main/avro/Order.avsc");
        Path stored = repository.resolve(".git/objects").resolve(object.substring(0, 2)).resolve(object.substring(2));
        stored.toFile().setWritable(true); // Windows does not delete read-only files.
        Files.delete(stored);
        assertEquals(Failure.UNREADABLE, failure(schema, "HEAD"));
        assertEquals(V1, textAt("v1"));
    }

    @Test
    void changesNothingInTheRepository() throws Exception {
        Files.writeString(schema, V1 + "\n"); // Uncommitted, and with a newer timestamp than the index has.
        Files.writeString(repository.resolve("staged.txt"), "staged");
        git(repository, "add", "staged.txt");
        TreeMap<String, byte[]> before = snapshot();

        for (String reference : List.of("HEAD", "main", "release/1.x", "v1", "nope")) {
            reader.read(schema, reference, () -> false);
        }

        TreeMap<String, byte[]> after = snapshot();
        assertEquals(before.keySet(), after.keySet());
        before.forEach((path, bytes) -> assertArrayEquals(bytes, after.get(path), path));
    }

    /** Every file, including .git with its index, references and objects. */
    private TreeMap<String, byte[]> snapshot() throws IOException {
        TreeMap<String, byte[]> files = new TreeMap<>();
        try (Stream<Path> paths = Files.walk(repository)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                files.put(repository.relativize(path).toString(), Files.readAllBytes(path));
            }
        }
        return files;
    }

    /** In a partial clone, plain "git cat-file" downloads missing objects. */
    @Test
    void neverDownloadsMissingObjects() throws Exception {
        git(repository, "config", "uploadpack.allowFilter", "true");
        git(repository, "config", "uploadpack.allowAnySHA1InWant", "true");
        git(temp, "clone", "--quiet", "--filter=blob:none", repository.toUri().toString(), "partial");
        Path cloned = temp.resolve("partial").resolve(repository.relativize(schema).toString());

        assertInstanceOf(Found.class, reader.read(cloned, "HEAD", () -> false));
        assertEquals(Failure.UNREADABLE, failure(cloned, "v1"));

        // Proves the object really was missing and obtainable, so the reader declined to fetch it.
        assertEquals(V1, git(temp.resolve("partial"), "cat-file", "blob", "v1:orders/src/main/avro/Order.avsc"));
        assertNotNull(textAt("v1"));
    }

    @Test
    void listsLocalBranchesAndTagsThatCanBeRead() throws Exception {
        git(repository, "branch", "v1");
        List<String> references = reader.references(schema, () -> false);
        assertEquals(java.util.Set.of("main", "release/1.x", "heads/v1", "tags/v1"), java.util.Set.copyOf(references));
        for (String reference : references) {
            assertInstanceOf(Found.class, reader.read(schema, reference, () -> false), reference);
        }
        assertEquals(V1, assertInstanceOf(Found.class, reader.read(schema, "tags/v1", () -> false)).text());
    }

    @Test
    void listsNothingOutsideARepository() {
        assertEquals(List.of(), reader.references(temp.resolve("Order.avsc"), () -> false));
    }
}
