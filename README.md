# SchemaTrace-for-Avro
Validate Avro schema changes against your team's required compatibility policy before committing, without leaving IntelliJ. Works offline.

**Status: in development, not released.** The first workflow is built: open a schema, choose your team's policy, pick one or more Git
versions, and see whether the change is allowed.

- All seven policies: `BACKWARD`, `FORWARD`, `FULL`, their `_TRANSITIVE` forms, and `NONE`
- Compares with local Git branches, tags and commits. It never checks anything out or downloads anything
- Shows a result for each version, explains which field breaks which readers, and links to the line
- Lists every change and marks it as breaking, a semantic risk or harmless
- Warns about changes Avro accepts but that alter meaning, such as a different decimal scale
- Saves the policy to `schematrace.properties`, for the team to commit, only when you press **Save for Team**

A PASS covers only the versions you selected. SchemaTrace does not read a Schema Registry or know which versions your consumers use.

## Try it

```bash
examples/create-demo-repo.sh ../payments-demo
./gradlew :intellij-plugin:runIdeExample -Pexample="$(cd ../payments-demo && pwd)"
```

Then open `src/main/avro/PaymentSettled.avsc` and **View → Tool Windows → SchemaTrace**. The
[payments example](examples/README.md) explains what to change and what to expect.

## Documents

[Requirements](docs/product-requirements.md) · [Feasibility spike](docs/feasibility-spike.md) ·
[Competitor findings](docs/competitor-findings.md)
