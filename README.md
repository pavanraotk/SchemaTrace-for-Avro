# SchemaTrace for Avro

[![Build](https://github.com/pavanraotk/SchemaTrace-for-Avro/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/pavanraotk/SchemaTrace-for-Avro/actions/workflows/build.yml)
[![Licence](https://img.shields.io/github/license/pavanraotk/SchemaTrace-for-Avro)](LICENSE)

An IntelliJ IDEA plugin that answers one question before you commit: does this Avro schema change meet my team's compatibility
policy? It checks the change against the versions already in Git, and works offline.

> **Install:** needs IntelliJ IDEA 2025.3 or newer, and Git. Once 0.1.0 is released, download the `-signed.zip` file from the
> [releases page](https://github.com/pavanraotk/SchemaTrace-for-Avro/releases), then go to **Settings → Plugins → ⚙ → Install Plugin
> from Disk…**. It is not on the JetBrains Marketplace yet.

![Removing a field passes against the two newest versions of a schema but fails against the two oldest](docs/images/ide-window.png)

## How it works

1. Open an `.avsc` file and **View → Tool Windows → SchemaTrace**.
2. Choose the policy your team requires: `BACKWARD`, `FORWARD`, `FULL`, their `_TRANSITIVE` forms, or `NONE`. **Save for Team**
   writes it to `schematrace.properties`, for you to commit.
3. Read the verdict. It updates as you edit.

**You don't have to choose versions.** Transitive policies check every distinct version of the schema on your main branch and in local
tags. Other policies compare with the main branch. You can pick branches, tags or commits instead.

**It explains failures.** Each one names the field, who can no longer read what, and the line. Double-click it to go there.

**It labels every change** as breaking, a semantic risk, or compatible with no known semantic risk. A semantic risk is a change Avro accepts but that can alter what a
value means. Here the policy passes, yet consumers on the old decimal scale would read 12.3400 as 1234.00:

![The policy passes with one semantic risk, a changed decimal scale](docs/images/semantic-risk.png)

**It copes with large schemas.** Search by field path, or turn on **Group by Schema Structure** in the All Changes tab to see changes
inside the records, arrays, maps and unions around them. Closed groups show what they contain.

![Searching for currency: compatible with v4 and v3, but it breaks v2 and v1](docs/images/schema-structure.png)

## What it does not do

- A PASS covers only the versions listed in the result. SchemaTrace does not read a Schema Registry or know which versions your
  consumers use
- Versions are found at the file's current path, so those from before a rename are not. If the clone is known to be missing history,
  the result is Unknown rather than a pass
- "Compatible" is about reading the data. Code that uses the schema is not checked
- Without a main or master branch, it uses the commit you have checked out, and says so
- It never fetches, checks out or changes anything in Git, never edits your schemas, and sends nothing anywhere

Verdicts come from the official Apache Avro library.

## Try it from source

```bash
examples/create-demo-repo.sh ../payments-demo
./gradlew :intellij-plugin:runIdeExample -Pexample="$(cd ../payments-demo && pwd)"
```

This opens a schema with four released versions in a separate copy of IntelliJ. The [payments example](examples/README.md) explains what
to change and what to expect.

## Documents

[Requirements](docs/product-requirements.md) · [Feasibility spike](docs/feasibility-spike.md) ·
[Competitor findings](docs/competitor-findings.md) · [Releasing](docs/releasing.md)

Apache Avro is a trademark of the Apache Software Foundation. SchemaTrace is an independent project, not affiliated with or endorsed by it.
