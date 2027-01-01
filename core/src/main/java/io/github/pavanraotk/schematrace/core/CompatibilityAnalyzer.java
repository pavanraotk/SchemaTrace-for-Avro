package io.github.pavanraotk.schematrace.core;

import io.github.pavanraotk.schematrace.core.ParseResult.Failed;
import io.github.pavanraotk.schematrace.core.ParseResult.Parsed;
import io.github.pavanraotk.schematrace.core.ReaderLocator.Located;
import io.github.pavanraotk.schematrace.core.SourceTree.Node;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import org.apache.avro.AvroRuntimeException;
import org.apache.avro.Schema;
import org.apache.avro.SchemaCompatibility;
import org.apache.avro.SchemaCompatibility.Incompatibility;
import org.apache.avro.SchemaCompatibility.SchemaCompatibilityType;
import org.apache.avro.SchemaCompatibility.SchemaIncompatibilityType;

/** Asks Apache Avro for both directions and explains its answers. It contains no compatibility rules of its own. */
public final class CompatibilityAnalyzer {

    /** Nullable records can nest, and each level needs one more question to the engine. */
    private static final int MAX_DRILL_DOWN = 32;

    private CompatibilityAnalyzer() {}

    public static Analysis analyze(ParseResult baseline, ParseResult candidate) {
        List<String> unknown = new ArrayList<>();
        if (baseline instanceof Failed failed) {
            unknown.add("Baseline: " + failed.message());
        }
        if (candidate instanceof Failed failed) {
            unknown.add("Candidate: " + failed.message());
        }
        if (!(baseline instanceof Parsed base) || !(candidate instanceof Parsed changed)) {
            return result(Verdict.UNKNOWN, Verdict.UNKNOWN, List.of(), new SchemaDiff.Result(List.of(), List.of()), unknown);
        }
        Set<Finding> findings = new LinkedHashSet<>();
        Verdict backward = check(Direction.BACKWARD, changed, base, findings, unknown);
        Verdict forward = check(Direction.FORWARD, base, changed, findings, unknown);
        return result(backward, forward, List.copyOf(findings),
                SchemaDiff.compare(base, changed, !unknown.isEmpty()), unknown);
    }

    private static Analysis result(
            Verdict backward, Verdict forward, List<Finding> findings, SchemaDiff.Result diff, List<String> unknown) {
        return new Analysis(
                backward, forward, backward.and(forward), findings, diff.warnings(), diff.differences(),
                List.copyOf(unknown), engineVersion());
    }

    /** Read from Avro's own jar. IDE class loaders can hide the manifest version, so its Maven metadata is the fallback. */
    private static String engineVersion() {
        String version = Schema.class.getPackage().getImplementationVersion();
        if (version == null) {
            try (InputStream metadata = Schema.class.getResourceAsStream("/META-INF/maven/org.apache.avro/avro/pom.properties")) {
                if (metadata != null) {
                    Properties properties = new Properties();
                    properties.load(metadata);
                    version = properties.getProperty("version");
                }
            } catch (IOException e) {
                // Reported as unavailable below.
            }
        }
        return "Apache Avro " + (version == null ? "(version unavailable)" : version);
    }

    private static Verdict check(
            Direction direction, Parsed reader, Parsed writer, Set<Finding> findings, List<String> unknown) {
        try {
            var answer = SchemaCompatibility.checkReaderWriterCompatibility(reader.schema(), writer.schema());
            if (answer.getType() == SchemaCompatibilityType.COMPATIBLE) {
                return Verdict.COMPATIBLE;
            }
            if (answer.getType() != SchemaCompatibilityType.INCOMPATIBLE) {
                unknown.add(label(direction) + ": the Avro engine gave no definite answer.");
                return Verdict.UNKNOWN;
            }
            for (Incompatibility incompatibility : answer.getResult().getIncompatibilities()) {
                explain(direction, reader, reader.schema(), reader.source().root(), rootPath(reader.schema()),
                        incompatibility, findings, 0);
            }
            return Verdict.INCOMPATIBLE;
        } catch (AvroRuntimeException e) {
            // For example, aliases that match several writer fields. The message can contain the whole schema.
            unknown.add(label(direction) + ": the Avro engine could not compare these schemas. "
                    + "Check for aliases that match more than one field.");
            return Verdict.UNKNOWN;
        }
    }

    private static void explain(Direction direction, Parsed reader, Schema start, Node at, String prefix,
            Incompatibility incompatibility, Set<Finding> findings, int depth) {
        Located located = ReaderLocator.locate(reader, start, at, prefix, incompatibility.getLocation());
        if (incompatibility.getType() == SchemaIncompatibilityType.MISSING_UNION_BRANCH
                && depth < MAX_DRILL_DOWN
                && drillDown(direction, reader, located, incompatibility, findings, depth)) {
            return;
        }
        findings.add(new Finding(direction, incompatibility.getType().name(), located.path(), located.position(),
                Explanations.explain(direction, located.path(), incompatibility)));
    }

    /**
     * For a type that is present in the reader's union but incompatible, the engine reports only a missing branch. This
     * asks it again about that branch alone, so the actual cause is reported.
     */
    private static boolean drillDown(Direction direction, Parsed reader, Located unionAt, Incompatibility incompatibility,
            Set<Finding> findings, int depth) {
        Schema union = incompatibility.getReaderFragment();
        Schema writer = writerBranch(incompatibility);
        if (writer == null || union.getType() != Schema.Type.UNION) {
            return false;
        }
        for (int i = 0; i < union.getTypes().size(); i++) {
            Schema branch = union.getTypes().get(i);
            if (branch.getType() != writer.getType() || !branch.getName().equals(writer.getName())) {
                continue;
            }
            var answer = SchemaCompatibility.checkReaderWriterCompatibility(branch, writer);
            if (answer.getType() != SchemaCompatibilityType.INCOMPATIBLE) {
                return false;
            }
            Node branchAt = ReaderLocator.branch(unionAt.node(), i);
            for (Incompatibility cause : answer.getResult().getIncompatibilities()) {
                explain(direction, reader, branch, branchAt, unionAt.path(), cause, findings, depth + 1);
            }
            return true;
        }
        return false;
    }

    /** The branch number, if any, is the last part of the location. */
    private static Schema writerBranch(Incompatibility incompatibility) {
        Schema writer = incompatibility.getWriterFragment();
        if (writer.getType() != Schema.Type.UNION) {
            return writer;
        }
        String location = incompatibility.getLocation();
        try {
            return writer.getTypes().get(Integer.parseInt(location.substring(location.lastIndexOf('/') + 1)));
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            return null;
        }
    }

    static String rootPath(Schema schema) {
        return switch (schema.getType()) {
            case RECORD, ENUM, FIXED -> schema.getName();
            default -> "(" + schema.getType().getName() + ")";
        };
    }

    private static String label(Direction direction) {
        return direction == Direction.BACKWARD ? "Backward" : "Forward";
    }
}
