# Competitor findings

Reviewed on 1 January 2027.

**Nothing here was tested hands-on.** No competing product was installed or run. Each finding is labelled with its evidence:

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

Everything here is advertised or documented. **None of it is verified hands-on.**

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

1. A saved policy judged against any local Git branch, tag or commit, using the official Avro engine
2. That verdict updating as you type, before saving
3. All of it free and open source
4. Unknown, Not configured and baseline coverage stated explicitly
5. The real cause inside nullable nested records (see [the spike](feasibility-spike.md#findings-that-change-the-brief))

Items 1 and 2 are the strongest, and together they are what a developer needs *before committing*. Items 4 and 5 may exist in the
others; only trying them will tell.

## Trial still needed

Try **Protobuf & Avro Schema Guard** and **Schema Evolution Guard for Kafka**, including its Pro features if a trial is offered.

With `fixtures/order-created`:

| Check | Correct result |
|---|---|
| Backward / Forward | Fail / Pass |
| Required policy FORWARD | Passes, with the backward failures still visible |
| `delivery.postcode`, inside a nullable record | Named as a cause, at candidate line 13 |
| `currency` | Named as a cause, at candidate line 16 |
| `total`, decimal scale 2 to 4 | Warned about, even when the policy passes |
| Edit the candidate without saving | The result updates, or is marked out of date |
| Restart the IDE | The policy is remembered |
| Baseline from a tag or an older commit | Possible without copying files |
| A field with the key `"type"` written twice | Rejected, not analysed |

With `fixtures/forward-history`, where `v3` is the candidate:

| Check | Correct result |
|---|---|
| FORWARD, `v2` to `v3` | Passes |
| FORWARD, `v1` to `v3` | Fails on `currency` |
| FORWARD_TRANSITIVE over all three | Fails, naming `v1` |

If either plugin passes everything, the case for building SchemaTrace is weak.

## Demand is unproven

The four direct competitors total 86 downloads, but the oldest is three weeks old. General Avro tooling is widely used, so
the audience exists; whether it wants this check inside the IDE is not shown by any of these numbers. The product owner's own experience at a large
financial institution supports the problem, but is one data point.
