package io.github.pavanraotk.schematrace.git;

import io.github.pavanraotk.schematrace.core.Analysis;
import io.github.pavanraotk.schematrace.core.CompatibilityAnalyzer;
import io.github.pavanraotk.schematrace.core.ParseResult;
import io.github.pavanraotk.schematrace.core.SchemaReader;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.Stream;

/** Feasibility prototype only: prints one comparison. The product is the IntelliJ plugin. */
public final class SpikeCli {

    private SpikeCli() {}

    public static void main(String[] args) {
        if (args.length == 2) {
            print(args[0], CompatibilityAnalyzer.analyze(file(Path.of(args[0])), file(Path.of(args[1]))));
        } else if (args.length == 3 && args[0].equals("--git")) {
            Path candidate = Path.of(args[2]);
            Path git = findGit();
            Result result = git == null
                    ? new Result.NotFound(GitBaselineReader.Failure.GIT_UNAVAILABLE)
                    : new GitBaselineReader(git, Duration.ofSeconds(10)).read(candidate, args[1], () -> false);
            if (result instanceof Result.Found found) {
                print(found.reference() + " (" + found.commit() + ") " + found.repositoryPath(),
                        CompatibilityAnalyzer.analyze(SchemaReader.read(found.text()), file(candidate)));
            } else {
                String reason = "Git baseline " + ((Result.NotFound) result).failure();
                print(args[1], CompatibilityAnalyzer.analyze(ParseResult.unavailable(reason), file(candidate)));
            }
        } else {
            System.err.println("Usage: <baseline.avsc> <candidate.avsc>  |  --git <reference> <candidate.avsc>");
            System.exit(64);
        }
    }

    private static ParseResult file(Path path) {
        try {
            return SchemaReader.read(Files.readString(path));
        } catch (IOException e) {
            return ParseResult.unavailable("The file could not be read as UTF-8 text.");
        }
    }

    private static Path findGit() {
        String path = System.getenv().getOrDefault("PATH", "");
        return Stream.of(path.split(java.io.File.pathSeparator))
                .filter(folder -> !folder.isBlank())
                .flatMap(folder -> Stream.of(Path.of(folder, "git"), Path.of(folder, "git.exe")))
                .filter(Path::isAbsolute)
                .filter(Files::isExecutable)
                .findFirst()
                .orElse(null);
    }

    private static void print(String baseline, Analysis analysis) {
        System.out.println("Baseline  " + baseline);
        System.out.println("Engine    " + analysis.engine());
        System.out.println("Backward  " + analysis.backward());
        System.out.println("Forward   " + analysis.forward());
        System.out.println("Full      " + analysis.full());
        analysis.unknownReasons().forEach(reason -> System.out.println("UNKNOWN   " + reason));
        analysis.findings().forEach(finding -> System.out.println(finding.direction() + "  " + finding.kind() + "  "
                + finding.path() + "  "
                + (finding.position() == null
                        ? "(no exact line)"
                        : finding.direction().reader() + ":" + finding.position().line())
                + "\n          " + finding.explanation()));
        analysis.warnings().forEach(warning ->
                System.out.println("WARNING   " + warning.path() + "  " + warning.message()));
    }
}
