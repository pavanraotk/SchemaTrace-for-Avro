# Examples: "Am I allowed to make this change?"

A producer publishes `PaymentSettled`. Other teams consume it, and you don't know which version each of them uses. Your organisation
requires **FORWARD** compatibility: consumers on an old schema must be able to read what you publish with the new one.

Everything here is synthetic.

## The history

Every release followed the FORWARD policy against the one before it.

| Version | Change |
|---|---|
| `v1` | First release: `paymentId`, `amount`, `currency`, `status`, `attempt` |
| `v2` | Adds `channel`, without a default |
| `v3` | Gives `currency` a default |
| `v4` | Adds an optional `reference`. **This is the latest version** |

## Guess before you look

You are on `v4`. Which of these eight changes are allowed? Each is a file in `payments/changes`.

<details>
<summary>Show the answers</summary>

| Change | Against `v4` | Against every version | Why |
|---|---|---|---|
| `add-merchant-id` (required, no default) | PASS | PASS | Old consumers ignore fields they don't know |
| `remove-reference` | PASS | PASS | It always had a default |
| `remove-currency` | PASS | **FAIL on `v1`, `v2`** | Only consumers on `v3` or later have a default to fall back on |
| `remove-channel` | **FAIL** | **FAIL on `v2` to `v4`** | Those consumers require it. `v1` never had it |
| `add-refunded-status` | **FAIL** | **FAIL** | Old consumers don't know the new symbol, and the enum has no default |
| `widen-attempt` (`int` to `long`) | **FAIL** | **FAIL** | An old consumer can't read a `long` as an `int` |
| `rename-amount`, with an alias | **FAIL** | **FAIL** | The alias is in the new schema, which old consumers don't have |
| `change-amount-scale` (2 to 4) | PASS, **with a warning** | PASS, **with a warning** | Avro allows it, but old consumers read `12.3400` as `1234.00` |

`remove-currency` is the trap: it meets the policy against the latest version and still breaks consumers on `v1` and `v2`.

</details>

## Try it with real Git history

This creates a separate repository, with a commit and tag for each version:

```bash
examples/create-demo-repo.sh ../payments-demo
```

**In the plugin,** open the new folder with the command in the [main README](../README.md#try-it). Choose `FORWARD_TRANSITIVE`, select
`v1` to `v4`, and edit the schema.

**On the command line,** which checks one version at a time:

```bash
./gradlew -q :git-adapter:installDist
schematrace="$PWD/git-adapter/build/install/git-adapter/bin/git-adapter"
cd ../payments-demo
cp proposed-changes/remove-currency.avsc src/main/avro/PaymentSettled.avsc

"$schematrace" --policy FORWARD --git v4 src/main/avro/PaymentSettled.avsc   # PASS
"$schematrace" --policy FORWARD --git v1 src/main/avro/PaymentSettled.avsc   # FAIL
```

Or edit the schema yourself. `git restore src` takes you back to `v4`. The same repository can be opened in IntelliJ to try other
plugins.

A PASS covers only the version you compared with. It can't tell you which versions your consumers really use.
