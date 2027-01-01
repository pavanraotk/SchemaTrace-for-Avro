# Releasing SchemaTrace for Avro

Publishing a GitHub Release runs `.github/workflows/release.yml`. It tests, verifies and signs the plugin, attaches
the signed ZIP to the release and publishes it to the JetBrains Marketplace. The version comes from the tag, so
`gradle.properties` keeps `0.1.0-SNAPSHOT` for local builds.

| Tag | Plugin version | Marketplace channel |
|---|---|---|
| `v0.1.0` | `0.1.0` | None: signed only, then uploaded by hand |
| `v0.1.1` | `0.1.1` | Stable |
| `v0.2.0-beta.1` | `0.2.0-beta.1` | `beta` |

## Secrets (one time)

GitHub secrets belong to one repository, so those in the ConfigTrace repositories are not available here, and GitHub
never shows a saved value again. Add the original values under **Settings → Environments → New environment**, named
`jetbrains-marketplace`:

| Secret | Value |
|---|---|
| `CERTIFICATE_CHAIN` | Full contents of `chain.crt`, including the `BEGIN` and `END` lines |
| `PRIVATE_KEY` | Full contents of `private.pem`, including the `BEGIN` and `END` lines |
| `PRIVATE_KEY_PASSWORD` | The key's password |
| `PUBLISH_TOKEN` | A Marketplace token. Needed from `v0.1.1` |

The same key and token can serve all your plugins. Add yourself under **Required reviewers** to approve each release.

## First version

The plugin ID, `io.github.pavanraotk.schematrace`, can never change after the first upload.

1. Check that the Build workflow is green on `main`.
2. Publish a GitHub Release with the tag `v0.1.0` on `main`.
3. When the Release workflow finishes, download `SchemaTrace-Avro-0.1.0-signed.zip` from the release and
   install it once from disk as a last check.
4. Sign in at <https://plugins.jetbrains.com>, choose **Upload plugin** and upload that ZIP. Set the licence
   (Apache 2.0), source code link, tags and the screenshots in `docs/images`.
5. JetBrains reviews new plugins by hand. Once it is approved, replace the install note in the README with the Marketplace link.

## Later versions

1. Add the version at the top of `<change-notes>` in `plugin.xml` and merge it.
2. Check that the Build workflow is green on `main`.
3. Publish a GitHub Release with a tag such as `v0.1.1`.

The Marketplace accepts each version number once. If a release fails before **Publish to the Marketplace**, fix the
problem, delete the release and its tag, and publish it again. If that step succeeded, use the next version number.
