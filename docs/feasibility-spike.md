# Feasibility spike

1 January 2027 · Apache Avro 1.12.2 · Git 2.43.0 · Java 21 · macOS on Apple silicon

## Recommendation: technical GO, product decision needed

The engine, exact source lines and safe Git baselines all work. But the brief's gate says to stop and escalate if an existing
plugin already provides the workflow, and [four new plugins](competitor-findings.md) overlap with it. Proceed only if:

1. **The two closest plugins are tried** with the supplied fixture and at least one important check fails in each.
2. **The product leads with** the official Avro engine against any Git branch, tag or commit, not with "offline
   compatibility checks", which others already offer.
3. **The developer interviews** in the brief happen before the interface is built.

If a competitor passes every check, stop. Full implementation has not started.

## What was built

| Module | Contents |
|---|---|
| `core` | Parsing, verdicts from the Avro engine, explanations, source lines, logical type and namespace warnings |
| `git-adapter` | Reads a file at a Git reference, plus a small command-line prototype |

```bash
./gradlew test
./gradlew -q :git-adapter:installDist
git-adapter/build/install/git-adapter/bin/git-adapter fixtures/order-created/baseline.avsc fixtures/order-created/candidate.avsc
git-adapter/build/install/git-adapter/bin/git-adapter --git <branch, tag or commit> <candidate.avsc>
```

## Test results

**86 tests pass, none skipped.**

| Suite | Tests | Covers |
|---|---|---|
| PRD matrix | 53 | 19 rows; the 17 comparable rows are also checked swapped, and by writing 200 random records and reading them back |
| Analyzer | 16 | Nested, recursive and nullable types, references, warnings, 2,000 fields |
| Schema reader | 8 | Invalid input, duplicate fields and keys, size and depth limits |
| Git | 9 | `HEAD`, branch, tag, commit, missing file (the 20th matrix row), no repository, no Git, no changes, no downloads |

**Every expected result in the PRD matrix is correct** for Avro 1.12.2, and matches what happens to real data.

Eight deliberate faults were injected and seven were caught, including reversed directions and allowing Git to download. The
survivor removed `--literal-pathspecs`, which is only an extra precaution.

## Performance

Parsing and both directions, on an Apple silicon Mac:

| Schema | First run | Median of 200 |
|---|---|---|
| 50 fields | 98 ms, including JVM warm-up | 0.7 ms |
| 500 fields | 6 ms | 3.5 ms |
| 5,000 fields | 41 ms | 23 ms |

Well inside the one-second target. Git and IDE overhead are not included.

## Findings that change the brief

- **Avro hides the cause inside nullable records.** For `["null", Record]`, a new required field is reported only as
  "reader union lacking writer type: RECORD". The spike asks the engine again about that branch to get the actual field.
- **Avro's error locations are not safe to navigate to.** They can contain the *writer's* union position, which points at the
  wrong branch of the reader. They also pass through named references. The spike resolves both, or gives no line.
- **Avro accepts some changes that alter meaning.** With decimal scale 2 to 4, `12.34` is read as `0.1234`. Avro says
  Compatible in both directions. The same applies to timestamp units and invalid annotations, which it ignores.
- **Avro accepts repeated JSON keys** and silently keeps the last. SchemaTrace rejects them.
- **Some comparisons make Avro throw**, such as an alias matching two fields. These become Unknown.
- **Avro ignores namespace changes** and matches by short name. Generated classes may not, so this is a warning.
- **Git can download without being asked.** In a partial clone, reading an old file fetches it. The adapter blocks this, and a
  test with a real partial clone confirms it. Such a file is Unknown.
- **Avro's error text can contain default values or the whole schema**, so it is never displayed.
- **The interface sketch mixes two ideas.** Its Change column shows "Breaking" and "Compatible", while ST-004 requires
  differences and verdicts to be separate. Suggest "Added", "Removed" and so on, with the affected directions alongside.

## Not proven

- Nothing has run inside IntelliJ: unsaved edits, navigation, themes and Plugin Verifier are untested. Schema Evolution Guard
  ships Avro and Jackson in its own package for builds 252 to 263, which suggests that bundling works.
- Windows and Linux are untested, as are other Git versions.
- The full semantic diff (ST-004) and Markdown report (ST-007) are not built.
- Verdicts describe Avro's Java library. Other languages and registries can differ, particularly on aliases.
- Unresolved references and duplicate fields are recognised by Avro's message text. If the wording changes, the
  result is still Unknown, with a more general reason.

## Risks for the full build

| Risk | Severity | Response |
|---|---|---|
| A competitor is already good enough | High | The trial above, before any more building |
| Semantic diff disagrees with the engine | Medium | Keep them separate; only the engine sets a verdict |
| Avro or Jackson conflicts with the IDE's own copy | Medium | Load the plugin and run Plugin Verifier first, before building the interface |
| Avro upgrades change verdicts | Low | Version is pinned and shown; the matrix must pass on upgrade |

## Decisions needed

1. **Proceed, pivot or stop**, after the trial. Recommendation: proceed with the narrower positioning if the trial supports it.
2. **Logical type changes.** Recommendation: keep Avro's verdict and show a prominent warning beside it. The alternative,
   Unknown, is more cautious but would hide an answer Avro does give.
3. **Git access.** Recommendation: use the installed Git, as here, rather than depend on IntelliJ's Git plugin. That keeps the
   safety guarantees testable outside the IDE.
