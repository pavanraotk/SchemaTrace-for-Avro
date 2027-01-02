# Product requirements: SchemaTrace for Avro

Version 0.1.0 · Consolidates the original PRD with **Amendment 01** (1 January 2027). Changes from the amendment are marked
**[A01]**. Product owner decisions made after the competitor trial are marked **[D1]**, and those made when the plan was approved
(PR #2) are marked **[D2]**, later ones **[D3]**, and listed in [decisions](#decisions).

| Attribute | Detail |
|---|---|
| Platform | IntelliJ IDEA 2025.3+ |
| Technology | Java 21, Gradle, IntelliJ Platform SDK |
| Licence | Apache 2.0, free and open source |
| Status | **Approved for implementation [D2].** First Git workflow in progress; not released |

## 1. Vision

**[A01]** SchemaTrace is a policy-driven Avro schema compatibility validator, not primarily a comparison tool.

> Validate Avro schema changes against your team's required compatibility policy before committing, without leaving IntelliJ.

It connects to no Kafka broker, Schema Registry or other external service.

**[D1] Git is where old versions come from.** Developers do not keep old schema versions as separate files, so SchemaTrace compares
with what is already in Git. This is also the clearest difference from the
[two plugins tried](competitor-findings.md#hands-on-trial).

## 2. Problem

Developers of event-driven systems change Avro schemas shared by many producers and consumers. Today they compare JSON by hand,
interpret Avro's rules, run build checks, connect to a registry, or find out in CI or deployment. A text diff shows what
changed, not what it means for compatibility.

**[A01] Firsthand evidence.** From the product owner's experience with Kafka at a large financial institution:

- Producers and downstream consumers were managed independently.
- Developers did not know which consumers used their events, or which schema versions those consumers ran.
- Changes had to satisfy FORWARD compatibility.
- Developers needed confidence that a change met the required policy.

This is one data point, not evidence of widespread demand.

## 3. Audience

**Primary:** Java and Spring Boot developers, Kafka developers, integration engineers, event-driven microservice developers and
data engineers using Avro.
**Secondary:** architects, technical leads reviewing pull requests, and platform engineers who govern schemas.

## 4. Functional requirements

| ID | Requirement | Priority |
|---|---|---|
| ST-001 | Manual schema comparison | P1 **[D2]** |
| ST-002 | Git baseline comparison | P0 |
| ST-003 | Compatibility analysis | P0 |
| ST-004 | Semantic differences | P0 |
| ST-005 | Human-readable explanations | P0 |
| ST-006 | Source navigation | P0 |
| ST-007 | Filtering and reporting | P1 |
| ST-008 | Policy configuration **[A01]** | P0 |
| ST-009 | Policy-specific verdict **[A01]** | P0 |
| ST-010 | Policy-aware explanations **[A01]** | P0 |
| ST-011 | Developer editing workflow **[A01]** | P0 |
| ST-012 | Historical and transitive compatibility **[A01]** | P0 **[D2]** |
| ST-013 | Search and schema structure **[A02]** | 0.1.1 |
| ST-014 | Analysis transparency **[A02]** | 0.1.1 |

**[D2] P0 scope of 0.1.0:** all seven policies; comparison with Git branches, tags and commits; several selected references at once;
policy verdict; version-by-version matrix; field-level explanations; source navigation; semantic risk warnings; shared policy file;
live validation with stale-result protection.

The full list of schema differences (ST-004), with harmless changes marked, is also P0 **[D3]**.

### ST-001 Manual schema comparison

Select any two local `.avsc` files.

- Explicit baseline and candidate, which can be swapped and can be in different modules or folders
- Standalone schemas, including named and nested types defined within the same schema
- Unsaved editor changes included
- Both schemas parsed independently

### ST-002 Git baseline comparison

**[D1]** The main workflow: open a schema, pick a Git reference, see the policy verdict.

Compare the working schema with `HEAD`, a local branch, a tag or a commit.

- Read the old file without a checkout; show the chosen reference and resolved commit
- Support repositories with several modules; report missing files clearly
- Never fetch, and never change the working tree, staging area or history

### ST-003 Compatibility analysis

Show all three results at once: Compatible, Incompatible or Unknown.

| Mode | Meaning |
|---|---|
| Backward | New readers can read old writers' data |
| Forward | Old readers can read new writers' data |
| Full | Both |

Use `SchemaCompatibility.checkReaderWriterCompatibility` from Apache Avro. Do not reimplement its algorithm.

### ST-004 Semantic differences

Show added and removed fields, and changes to types, defaults, union members, enum symbols, names, namespaces, aliases, nested
records and logical types.

Keep differences separate from verdicts. A changed field is not always breaking, and a field that looks unchanged can be affected
by a type it refers to.

**[D3]** Mark each change with its effect, as answered by the Avro engine:

- **Breaks BACKWARD and/or FORWARD**, saying so when the policy does not require that direction
- **Semantic risk**: Avro accepts it, but a value can be read with a different meaning
- **Compatible — no known semantic risk** (called "Harmless" in 0.1.0): Avro accepts it both ways and no known risk applies. It
  says nothing about consumer code
- **Effect unknown**: the engine could not answer. Never shown as compatible

Changes to documentation and custom properties are not listed.

### ST-005 Human-readable explanations

Explain each failure and which reader/writer direction it affects, derived deterministically from the engine. No AI.

### ST-006 Source navigation

Double-click a field or diagnostic to open its source: the working file when available, otherwise the historical text in a
read-only viewer or diff. Never invent a location; show the schema path when there is no exact line.

### ST-007 Filtering and reporting

Search by field or path, show only changes or only failures, copy a Markdown report, and copy selected rows. Reports name the
baseline, candidate and directions, and omit default values unless asked, because these can be sensitive.

### ST-008 Policy configuration [A01]

Configure the required policy per project: BACKWARD, FORWARD, FULL, their three transitive forms, or NONE **[D2]**.

- Ask on first use; never assume the organisation's policy
- Keep the choice across IDE restarts, and allow it to change without editing schema files
- Show the policy prominently, marked as chosen by the user and not read from a Schema Registry

**[D2] Shared policy file.** The policy belongs to the team, so it is kept in `schematrace.properties` in the project folder, to be
committed like any other file. The file is optional, and is created or changed only when the user presses **Save for Team**. A policy
picked without saving applies only to that developer until the project closes, and is labelled so. A file with an unrecognised policy
counts as not configured.

### ST-009 Policy-specific verdict [A01]

Keep evaluating all three modes, and add a separate primary verdict.

| Verdict | Meaning |
|---|---|
| PASS | The policy is satisfied |
| FAIL | The policy is violated |
| UNKNOWN | Not enough information, or unsupported |
| NOT ENFORCED | The policy is NONE |
| NOT CONFIGURED | No policy has been chosen |

Failures outside the policy stay visible without failing it. Semantic warnings stay visible whatever the verdict.

### ST-010 Policy-aware explanations [A01]

Explain failures in terms of the policy and its effect on readers and writers, for example: "FORWARD compatibility failed because
the candidate schema removes field Order.currency, which has no default value in the baseline schema."

Navigate to the source where possible. Never change the schema, and never suggest weakening the policy in order to pass.

### ST-011 Developer editing workflow [A01]

While an `.avsc` file is edited:

- Compare it with a chosen Git baseline or local file, including unsaved changes
- Reanalyse when either side changes, with debouncing and cancellation
- Never show an old result as current, and never block the UI thread
- Always show exactly which baseline was used

**[D1]** IntelliJ saves files automatically by default, so reading unsaved text is a correctness requirement, not a selling point.

### ST-012 Historical and transitive compatibility [A01]

Support BACKWARD_TRANSITIVE, FORWARD_TRANSITIVE and FULL_TRANSITIVE. By default the candidate is checked against every distinct version
of the schema found in Git **[D4]**:

- Versions come from the main branch (the remote's as last fetched, else the local one) and from all local tags. Commits inside merged
  or unmerged branches are left out, because they were not released
- The user can choose specific branches, tags or commits instead
- If the history is known to be incomplete, as in a shallow or partial clone, the result cannot be PASS
- Earlier paths of a renamed file are not followed

Other policies compare with the main branch unless the user picks another reference.

- Show each version's result, the aggregate, the versions that failed and why, and which versions were included
- Do not treat Git history as the complete registry history. When coverage is unknown, say that only the supplied versions were
  checked, and do not claim registry compliance
- Any known incompatibility means FAIL. With none found but a required baseline unreadable, the aggregate is UNKNOWN

- **[D2]** A PASS names the versions checked and never implies that production consumers are safe. No versions found is UNKNOWN

### ST-013 Search and schema structure [A02]

- Search problems and changes by field path, ignoring case. A renamed field is also found by its old name
- A search narrows the lines only. The verdict, the version table and group summaries always cover everything, and a version that
  could not be read is never hidden
- All Changes can be shown flat (the default) or grouped by version and then by the schema's records, arrays, maps and unions. The
  choice is remembered for the project
- Only places with a change are shown, so a recursive type cannot expand without end. A type used in several places is listed once,
  where it first appears, as the tab's tooltip says
- Closed groups count the breaks, risks, unknowns and compatible changes inside them. A group is never marked as safe

### ST-014 Analysis transparency [A02]

- A permanent notice says that Schema Registry history, the versions consumers run and application code are not checked
- When a Git reference may have moved, the verdict is taken down until it has been checked again
- Without a main or master branch, the checked-out commit is used and a warning explains what that means
- Up to 500 versions are checked. More than that is Unknown unless one of them fails
- The window separates Avro's own answers from SchemaTrace's extra risk checks

## 5. Interface

**[A01]** The main question is "Does this change meet my team's compatibility policy?", not "What changed?". In order of priority:

1. Required policy
2. Baseline and candidate
3. Policy verdict
4. Backward, Forward and Full results
5. Semantic differences and warnings
6. Actionable explanations

Always state that only the selected versions were checked, and that registry policies and application behaviour were not. Stay
consistent with ConfigTrace: native components, light and dark themes, and familiar IDE interactions.

## 6. Architecture

| Module | Responsibility |
|---|---|
| `core` | Parsing, engine calls, policy verdicts, differences and reports. No IntelliJ APIs |
| `git-adapter` | Historical schemas |
| `intellij-plugin` | Tool window, file selection, settings and navigation |

Java 21, a pinned stable Avro version, Gradle modules, JUnit, Plugin Verifier, GitHub Actions, and macOS, Windows and Linux.
Analysis runs in the background with cancellation and stale-result protection. Reuse ConfigTrace patterns without changing those
repositories.

## 7. Acceptance scenarios

Standalone schemas with no other changes, aliases or defaults, verified against the pinned Avro version.

| Scenario | Backward | Forward |
|---|---|---|
| Identical schemas | Pass | Pass |
| Formatting-only change | Pass | Pass |
| Field order changed | Pass | Pass |
| Add nullable field with null default | Pass | Pass |
| Add required field with valid default | Pass | Pass |
| Add field without default | Fail | Pass |
| Remove field without default | Pass | Fail |
| Remove field with default | Pass | Pass |
| Change `int` to `long` | Pass | Fail |
| Change `long` to `int` | Fail | Pass |
| Change `int` to `boolean` | Fail | Fail |
| Add enum symbol, no enum defaults | Pass | Fail |
| Remove enum symbol, no enum defaults | Fail | Pass |
| Rename field without alias or default | Fail | Fail |
| Rename field with candidate alias, no defaults | Pass | Fail |
| Add union branch to existing union | Pass | Fail |
| Remove union branch from existing union | Fail | Pass |
| Invalid Avro schema | Unknown | Unknown |
| Unresolved external reference | Unknown | Unknown |
| Missing Git baseline file | Unknown | Unknown |

**[A01]** Policy verdicts:

| Required policy | Backward | Forward | Verdict |
|---|---|---|---|
| FORWARD | Fail | Pass | PASS |
| BACKWARD | Fail | Pass | FAIL |
| FULL | Pass | Fail | FAIL |
| FULL | Pass | Pass | PASS |
| FORWARD | Unknown | Pass | PASS |
| FORWARD | Pass | Unknown | UNKNOWN |
| FULL | Fail | Unknown | FAIL |
| FULL | Pass | Unknown | UNKNOWN |
| NONE | Fail | Fail | NOT ENFORCED |
| Not configured | Pass | Pass | NOT CONFIGURED |

Also test:

- Nested and recursive records, logical types (including decimal precision and scale), invalid defaults, duplicate fields,
  namespaces, large schemas, unsaved changes, missing Git or unsupported repositories, navigation and the Markdown report
- **[A01]** Changing the policy updates the verdict; invalid schemas never pass; warnings stay visible on PASS; the policy survives
  a restart; incomplete transitive history is identified; no claim of consumer discovery or deployment safety

Logical type or semantic changes the engine does not cover get a separate warning or Unknown.

## 8. Non-functional requirements

| Requirement | Acceptance criteria |
|---|---|
| Privacy | No telemetry, network requests or schema uploads |
| Safety | No checkout, staging or schema registration. The only file written is the policy file, on request **[D2]** |
| Reliability | Invalid or unsupported input never gives a false Compatible or **[A01]** PASS |
| Performance | Under one second for two typical schemas |
| Responsiveness | Never block the UI thread |
| Transparency | Show the policy and its origin, baseline, candidate, engine version and limitations |
| Security | Run no project build scripts; bound input; safe Git operations |
| Compatibility | Supported IDE versions verified before publication |

## 9. Out of scope for 0.1.0

Kafka and Schema Registry connections, automatic consumer discovery, production dependency mapping, schema registration, automatic
schema changes, Protobuf, JSON Schema and other formats, Avro IDL conversion, automatic resolution of external files, continuous
repository-wide scanning, governance dashboards, and paid features.

## 10. Roadmap

| Version | Candidate scope |
|---|---|
| 0.1.0 | Policy validation against the schema's Git history **[D4]**. P1 if time allows: two local files, reports |
| 0.1.1 | Feedback, usability and regression fixes |
| 0.2.0 | Multi-schema comparison, external references |
| 0.3.0 | Optional read-only Schema Registry policy and history |
| Future | Environment drift, other formats |

Everything after 0.1.0 is provisional.

## 11. Success metrics

Interview 5 developers alongside the first Git workflow, before polishing the rest **[D2]**, with 2–3 willing to trial. Then 50 downloads in 30 days, 200 in 90 days, 5
meaningful feedback reports, and no known critical compatibility defects at release. Measure without telemetry.

## 12. Definition of done

- [x] Competitor findings reviewed, and feasibility spike approved by Pavan
- [ ] Core acceptance tests passing, including policy verdicts
- [ ] Git comparison, single and transitive, tested; unsupported cases handled honestly
- [ ] Policy prompt, persistence and live editing tested in the IDE **[A01]**
- [ ] Light and dark themes tested, and manual smoke test completed
- [ ] Windows, Linux and macOS CI, and Plugin Verifier, passing
- [ ] Example schemas, README and screenshots completed
- [ ] Privacy and scope limitations documented
- [ ] Plugin ZIP ready for submission

## Decisions

Approved by the product owner on 1 January 2027 **[D2]**:

1. Lead with policy validation against Git history.
2. Transitive compatibility (ST-012) is P0, for explicitly selected local Git references.
3. Support all seven policies, including NONE.
4. Comparing two local files (ST-001) is P1.
5. The team's policy is kept in an optional, committable file, written only on request.
6. Keep the Avro engine's verdict, and show semantic warnings prominently.
7. Keep the read-only adapter for the installed Git.
8. Recheck competitor trial test 3. Done: both plugins were right; see [the findings](competitor-findings.md#hands-on-trial).
9. Set up CI on all three systems and check dependency isolation early.

Order of work: transitive policies in the core, with tests; a minimal IntelliJ workflow; a demonstration with the payments example;
developer interviews; then the remaining P0 work, documentation and packaging.

Added afterwards on the same day **[D3]**: the full list of schema differences (ST-004) is P0, with harmless changes marked as such.

Changed on 2 January 2027 **[D4]**: SchemaTrace finds a schema's versions in Git itself, replacing the explicit selection in decision 2.
Manual selection remains. Developer interviews no longer come before the release.

**[A02]**, 2 January 2027: search, schema structure and transparency (ST-013 and ST-014), from user feedback shared with the
ConfigTrace plugins and a code review. For 0.1.1.
