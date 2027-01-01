package io.github.pavanraotk.schematrace.git;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/** Finds the installed Git on PATH. Relative PATH entries are skipped, as they could point into the project. */
public final class GitExecutable {

    private GitExecutable() {}

    public static Optional<Path> find(Map<String, String> environment) {
        String path = environment.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase("PATH"))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse("");
        String name = File.separatorChar == '\\' ? "git.exe" : "git";
        for (String folder : path.split(File.pathSeparator)) {
            try {
                Path candidate = Path.of(folder, name);
                if (candidate.isAbsolute() && Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                    return Optional.of(candidate);
                }
            } catch (InvalidPathException e) {
                // Ignore malformed PATH entries.
            }
        }
        return Optional.empty();
    }
}
