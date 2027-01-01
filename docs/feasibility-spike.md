# Feasibility spike

1 January 2027 · Apache Avro 1.12.2 · Git 2.43.0 · Java 21 · macOS on Apple silicon

> Updated the same day for [PRD Amendment 01](product-requirements.md), which makes the team's compatibility policy the centre of
> the product.

## Recommendation: GO, built on Git history

The engine, policy verdicts, source lines and safe Git baselines all work. The
[hands-on trial](competitor-findings.md#hands-on-trial) found a real gap, but a narrow one:

- **Schema Evolution Guard for Kafka** already answers "would this break an older consumer?", including transitively, if every old
  version is saved as a file. It has no Git baseline.
- **Protobuf & Avro Schema Guard** has no transitive check, misses the decimal change, and shows COMPATIBLE when it has no baseline.

Neither can use a branch, tag or commit as the baseline.

**Product owner decision, 1 January 2027:** developers will not keep old versions as files, so SchemaTrace is built on Git. This is
one experienced developer's view, not yet confirmed by interviews. The plugin has not been started; the remaining
[decisions](#decisions-needed) come first.

## FORWARD alone does not solve the stated problem

The amendment's problem is that producers do not know which versions their consumers run. A FORWARD check compares the change with
**one** baseline, so it cannot protect consumers on older versions. `fixtures/forward-history` shows this, and a test confirms it:

| Change | FORWARD |
|---|---|
| `v1` to `v2`: `currency` gains a default | PASS |
| `v2` to `v3`: `currency` is removed | PASS |
| `v1` to `v3`: what a consumer still on `v1` experiences | **FAIL** |

Every step follows the policy, and the oldest consumer still breaks. FORWARD_TRANSITIVE (ST-012) is what catches it, and it is P1.

FORWARD is still worth shipping, as it is the rule the organisation enforced. But the MVP must say "checked against this baseline
only" beside every PASS, and must not be promoted as protecting unknown consumers. The prototype prints this already.

## What was built

| Module | Contents |
|---|---|
| `core` | Parsing, verdicts from the Avro engine, policy verdicts, explanations, source lines, logical type and namespace warnings |
| `git-adapter` | Reads a file at a Git reference, plus a small command-line prototype |

```bash
./gradlew test
./gradlew -q :git-adapter:installDist
alias schematrace=git-adapter/build/install/git-adapter/bin/git-adapter
schematrace --policy FORWARD fixtures/order-created/baseline.avsc fixtures/order-created/candidate.avsc
schematrace --policy FORWARD --git <branch, tag or commit> <candidate.avsc>
```

The policy layer is two small types on top of the existing analysis. The engine calls and Git reader did not change.

## Test results

**129 tests pass, none skipped.**

| Suite | Tests | Covers |
|---|---|---|
| PRD matrix | 53 | 19 rows; the 17 comparable rows are also checked swapped, and by writing 200 random records and reading them back |
| Analyzer | 16 | Nested, recursive and nullable types, references, warnings, 2,000 fields |
| Policy | 32 | All 10 rows of the amendment, explanations, changed and unrecognised policies, invalid schemas, warnings |
| Examples | 11 | The [payments example](../examples/README.md): four releases and eight proposed changes |
| Schema reader | 8 | Invalid input, duplicate fields and keys, size and depth limits |
| Git | 9 | `HEAD`, branch, tag, commit, missing file (the 20th matrix row), no repository, no Git, no changes, no downloads |

**Every expected result in the PRD matrix is correct** for Avro 1.12.2, and matches what happens to real data.

Eight deliberate faults were injected and seven were caught, including reversed directions and allowing Git to download. The
survivor removed `--literal-pathspecs`, which is only an extra precaution. Five more in the policy layer, such as treating Unknown as
PASS or assuming a default policy, were all caught.

## Performance

Parsing and both directions, on an Apple silicon Mac:

| Schema | First run | Median of 200 |
|---|---|---|
| 50 fields | 98 ms, including JVM warm-up | 0.7 ms |
| 500 fields | 6 ms | 3.5 ms |
| 5,000 fields | 41 ms | 23 ms |

Well inside the one-second target. Git and IDE overhead are not included.

## Findings that change the brief

- **The policies match Confluent's.** Its registry source runs the same Avro check in the same directions for BACKWARD, FORWARD and
  FULL. Results can still differ: the registry may run another Avro version or extra rules, and reports a failed comparison as
  incompatible where SchemaTrace says Unknown.
- **A PASS can be empty.** After a change is committed, comparing with `HEAD` compares the file with itself. The interface should say
  "identical to the baseline" and make it easy to choose a branch such as `main`.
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

- Nothing has run inside IntelliJ: the policy prompt, saving it across restarts, live reanalysis, stale-result protection, unsaved edits, navigation, themes and Plugin Verifier are untested. Schema Evolution Guard
  ships Avro and Jackson in its own package for builds 252 to 263, which suggests that bundling works.
- Windows and Linux are untested, as are other Git versions.
- The full semantic diff (ST-004), Markdown report (ST-007) and transitive checks (ST-012) are not built.
- Verdicts describe Avro's Java library. Other languages and registries can differ, particularly on aliases.
- Unresolved references and duplicate fields are recognised by Avro's message text. If the wording changes, the
  result is still Unknown, with a more general reason.

## Risks for the full build

| Risk | Severity | Response |
|---|---|---|
| A competitor is already good enough, or adds Git history | High | Lead with Git history, which neither tried plugin offers; release a small first version |
| A PASS is taken as proof that consumers are safe | High | State the single baseline beside every verdict; decide on ST-012 |
| Semantic diff disagrees with the engine | Medium | Keep them separate; only the engine sets a verdict |
| Avro or Jackson conflicts with the IDE's own copy | Medium | Load the plugin and run Plugin Verifier first, before building the interface |
| Avro upgrades change verdicts | Low | Version is pinned and shown; the matrix must pass on upgrade |

## Decisions needed

1. **Start the build?** The direction is agreed. Recommendation: start with one workflow, which is to open a schema, pick a Git
   reference and see the policy verdict. Show that to interviewees rather than describing it.
2. **When to build transitive checks.** Recommendation, changed after the trial: bring ST-012 into 0.1.0, limited to Git references
   the user selects. A competitor already does this for files, and checking against release tags is the clearest difference. It
   stays P1 and unbuilt until approved.
3. **Where the policy is saved.** Recommendation: a project file the team can commit, because the policy belongs to the team. It would be
   IDE configuration, written only when you choose a policy. ConfigTrace's personal workspace storage is the alternative, but then every
   developer must choose correctly.
4. **Logical type changes.** Recommendation: keep Avro's verdict and show a prominent warning beside it, even on PASS. The alternative,
   Unknown, is more cautious but would hide an answer Avro does give.
5. **Git access.** Recommendation: use the installed Git, as here, rather than depend on IntelliJ's Git plugin. That keeps the safety
   guarantees testable outside the IDE.
6. **Comparing two local files (ST-001).** Recommendation: move it from P0 to P1, since old versions are not kept as files.
