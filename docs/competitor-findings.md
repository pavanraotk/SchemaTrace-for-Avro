# Competitor findings

Reviewed on 1 January 2027.

**Two plugins were tried hands-on** in IntelliJ IDEA 2026.3.2 on macOS: Schema Evolution Guard for Kafka 1.0.1 and Protobuf & Avro
Schema Guard 1.0.0. See [Hands-on trial](#hands-on-trial). No other product was installed or run. Everything outside that section
is labelled with its evidence:

- **Listing**: the JetBrains Marketplace page and public API
- **Docs**: the vendor's documentation or README
- **Source**: public source code, read but not run
- **Package**: file names and `plugin.xml` in the downloaded plugin ZIP, not decompiled or run

"Not advertised" does not mean "confirmed absent".

## The closest competitors were not in the brief

Four IntelliJ plugins that check Avro compatibility offline were released between 11 and 29 December 2026.

| Plugin | Price | Released | Downloads | Advertised overlap | Not advertised |
|---|---|---|---|---|---|
| [Protobuf & Avro Schema Guard](https://plugins.jetbrains.com/plugin/37283) | Paid | 11 Dec | 15 | Backward, Forward and Full; Git `HEAD`, a chosen file or pasted text as the baseline; line and column positions; quick fixes | Other branches, tags or commits; the official Avro engine (it advertises its own parsers) |
| [Schema Evolution Guard for Kafka](https://plugins.jetbrains.com/plugin/37326) | Freemium | 13 Dec | 31 | Two local files, field changes, jump to source, logical type and default warnings. Bundles Avro 1.12.2 (package) | Git baselines; unsaved edits ("saved" schemas only). Full mode and exports need Pro |
| [SpecCinch](https://plugins.jetbrains.com/plugin/37460) | Freemium | 17 Dec | 31 | Git `HEAD` or base branch comparison, commit-time gate. Avro is one of many formats | Reader/writer directions for Avro. Free tier shows five findings per audit |
| [Event Schema Evolution Guard](https://plugins.jetbrains.com/plugin/37933) | Free, MIT | 29 Dec | 9 | Backward, Forward, Full and transitive modes; inspections; Markdown export | Git baselines; the official engine (its package contains no Avro library) |

## Products named in the brief

| Product | Finding | Evidence |
|---|---|---|
| [Confluent plugin](https://plugins.jetbrains.com/plugin/21704) | 2.7 million downloads. Compares two **registry** versions as a plain text diff and shows the subject's compatibility mode. No local or Git comparison found | Source, docs |
| [Avro Schema Support](https://plugins.jetbrains.com/plugin/15728) | 774,000 downloads. Editing support for IDL and JSON. Describes its own `.avsc` inspections as "extremely limited". No version comparison advertised | Listing |
| [Schema Registry Viewer](https://plugins.jetbrains.com/plugin/22748) | Paid, 678 downloads. Compares registry versions. Last release supports IDE builds up to 233 (2023.3), so not 2025.3 | Listing |
| [Confluent Maven plugin](https://docs.confluent.io/platform/current/schema-registry/develop/maven-plugin.html) | `test-local-compatibility` works without a registry. The old version must already be a file, each schema gets one compatibility level, and only the first error is reported | Docs, source |
| [Expedia avro-compatibility](https://github.com/ExpediaGroup/avro-compatibility) | A library, last released in 2019. Its main additions, incompatibility types and locations, are now in Avro itself. Not needed | Docs |
| [SchemaGlow](https://github.com/goutamadwant/schemaglow) | A Python command-line tool, not a plugin. Uses one general rule set for all formats: a removed field is always "breaking" and a new required field only a "warning", which does not match Avro's rules | Docs |

## Policy features (Amendment 01)

This table is what vendors advertise or document. For what was observed, see [Hands-on trial](#hands-on-trial).

| Capability | Schema Evolution Guard for Kafka | Protobuf & Avro Schema Guard | Event Schema Evolution Guard | SpecCinch |
|---|---|---|---|---|
| Saved project policy | **Yes, Pro**: `evolution.properties` at the scan root sets the mode and baseline | Not advertised; modes are selectable | Partly: `.datadock-policy.json` overrides. Whether it sets the mode is not stated | Partly: `.speccinch.yml` custom rules, not Avro modes |
| Pass/fail against the policy | **Yes, Pro**: "policy results", optionally failing on warnings | Not stated | Not stated | Commit-time gate, not by Avro mode |
| Unsaved edits | **No**: "saved" schemas only | Inline diagnostics advertised; not stated for baseline comparison | Live inspection advertised; not stated for baseline comparison | Not stated |
| Git baseline | Not advertised | `HEAD` only | Not advertised | `HEAD` or base branch |
| Explanations tied to the policy | Not stated; offers migration guidance (Pro) | Not stated | Not stated | Not stated |
| Transitive checks | **Yes, Pro**: 2–16 versions, with a matrix of every pair | Not advertised | Yes, by listing | Not advertised |
| States what history was covered | Not stated | Not applicable | Not stated | Not applicable |

Outside the IDE, the **Confluent Maven plugin** already stores a compatibility level per schema in `pom.xml` and passes or fails the
build on it, without a registry. It supports the transitive levels (docs, source).

## Is the proposed workflow already provided?

**In parts, by different plugins, and more than the brief assumed.** Policy validation does not by itself set SchemaTrace apart:

- Schema Evolution Guard for Kafka advertises a saved policy, pass/fail and transitive checks using the official engine, but only
  in its paid tier, for saved files, with no Git baseline advertised.
- Protobuf & Avro Schema Guard advertises all three modes against `HEAD` or a file, but is paid, uses its own parsers, and mentions
  no saved policy.

Nor do offline use, two-file comparison or jumping to source.

No reviewed listing advertises this combination:

1. A policy judged against any local Git branch, tag or commit, using the official Avro engine
2. That verdict updating as you type, before saving
3. All of it free and open source
4. Unknown, Not configured and baseline coverage stated explicitly
5. The real cause inside nullable nested records (see [the spike](feasibility-spike.md#findings-that-change-the-brief))

The trial supports item 1: neither plugin offered a branch, tag or commit as a baseline. Item 2 was not tested. On item 4,
Schema Guard showed COMPATIBLE when it had no baseline. Item 5 is **not** unique: Schema Guard named the nested field correctly.

## Hands-on trial

Run on 1 January 2027 by Claude, clicking through the real plugins in the `payments-demo` project made by
`examples/create-demo-repo.sh`. Typing and restarting the IDE were not possible, so tests 6 and 7 were **not run**. The product owner
chose to close them without testing:

- **Test 6:** IntelliJ saves automatically by default, so unsaved edits are not treated as a difference between products.
- **Test 7:** both plugins are assumed to remember the policy, so remembering it is not claimed as an advantage.

**Correct** means the plugin gave the right answer, not that the schema change passed. An earlier version of this table said "Pass",
which made test 3 read as though both plugins had missed the break. The results were checked again: **both reported the
incompatibility**, so neither has a known defect there.

| # | Test | Schema Evolution Guard for Kafka | Protobuf & Avro Schema Guard |
|---|---|---|---|
| 1 | FORWARD, `remove-channel` against v4 | Correct: reported a failure | Correct: reported a failure (against `HEAD`) |
| 2 | FORWARD, `remove-currency` against v4 | Correct: compatible | Correct: compatible |
| 3 | FORWARD, `remove-currency` against v1 | Correct: "Policy failed", `$.currency READER_FIELD_MISSING_DEFAULT_VALUE` | Correct: BREAKING (1), on `currency` |
| 4 | Warns about decimal scale 2 to 4 | Warned: listed for review, consequence not explained | **No warning**: COMPATIBLE, no findings |
| 5 | BACKWARD, `order-created`, names `postcode` and `currency` | Partial: the failure is reported on `delivery` as `MISSING_UNION_BRANCH`; the nested field is a separate row | Correct, with the right lines |
| 6 | Unsaved edits | Not tested; the screen asks for "saved" schemas | Not tested; see the note on Analyze below |
| 7 | Policy remembered after a restart | Not tested, assumed yes | Not tested, assumed yes, although no use of IntelliJ's settings storage was found in the package |
| 8 | Git tag as the baseline | **Not possible**: files only | **Not possible**: `HEAD`, a file or pasted text only |
| 9 | FORWARD_TRANSITIVE over v1 to v5 | Correct: a matrix shows v1 and v2 failing | **Not possible**: no transitive modes |

Also seen in **Schema Guard**:

- With no baseline file chosen, or a file not committed at `HEAD`, it shows a green **COMPATIBLE**. The reason is in small text beside
  it. SchemaTrace's requirements call for Unknown.
- After the open file was reloaded from disk, the tool window kept the old result, unmarked, until Analyze was pressed. Saving
  automatically does not fix that, so a result that keeps itself up to date may still be a difference.

Also seen in **Schema Evolution Guard**:

- Pro features worked during the trial. It shows one mode at a time.
- Its "Breaking Changes" list mixes in BACKWARD failures when the policy is FORWARD_TRANSITIVE.
- Causes appear as Avro's own codes, with generic guidance.

The duplicate `"type"` key check and source navigation were not tried in either.

## Demand is unproven

The four direct competitors total 86 downloads, but the oldest is three weeks old. General Avro tooling is widely used, so
the audience exists; whether it wants this check inside the IDE is not shown by any of these numbers. The product owner's own experience at a large
financial institution supports the problem, but is one data point.
