# CLAUDE.md

This file provides guidance to Claude Code when working with this repository.

## Project Overview

Money Manager is a Kotlin Multiplatform personal finance app targeting the desktop (JVM), Android, the browser and the
command line. This branch, `v2.0.0`, is version 2: a new design ([`docs/v2`](docs/v2/README.md)) that replaced the old
app. The old app is on `main`; read it there (`git show origin/main:<path>`) and don't bring its code back.

## Design Principle: Generalize, Don't Add

**Prefer generalizing or reusing an existing feature over adding a new one.** The goal is a small set
of very composable, generic features that are easy to understand and configure — not a pile of
source-specific knobs.

**Why:** the old app added import features one source at a time, so the same few ideas existed 3–6 times under
different names. It also turned up dead config and features that only built-ins could configure. Don't recreate that debt.

**How to apply:**
- Before adding a config field, rule type, pipeline or screen, look for the existing concept that already covers it,
  and extend or parameterize that.
- A new data source should be **configuration, not code**. If a source can't be expressed, find the missing *generic*
  capability and add it in a way every source can use, for files and APIs alike. Never put source-specific code outside
  a built-in strategy's config.
- If an existing feature is too narrow, replace it with the more general one and **retire the old one completely**: no
  parallel code paths and no legacy fields kept "just in case".
- Keep vocabularies small and orthogonal so they compose.
- Everything a built-in strategy can do must be configurable in the UI. If no editor can set it, it isn't a feature yet.
- When you're unsure whether two things should stay separate, say so and ask rather than adding a third variant.

## Technology Stack

- **Language**: Kotlin | **Build**: Bazel | **JVM**: 27 (bytecode as new as Kotlin targets)
- **Database**: SQLite via SQLDelight
- **Dependency injection**: Metro (see **Dependency injection**)
- **UI**: Compose Multiplatform with Material 3
- **Code Quality**: Detekt, ktlint | **Logging**: Kermit

## Build Commands

Bazel runs through bazelisk, at the version in `.bazelversion`; nothing else needs installing (it downloads the JDK,
Kotlin, Kotlin/Native and the Android SDK's `compile_sdk` platform and adb). Android targets need the Android SDK License accepted once:
`bazel run //tools/repo-scripts:repo-scripts-tool -- accept-android-license` (a build that needs it fails naming that command). Device
tests boot an emulator Bazel downloads (`@android_emulator`, 2.5 GB, fetched on first use) when no device is connected, so it needs a usable hypervisor: `/dev/kvm` on Linux, Hypervisor.framework on a Mac, the Windows Hypervisor Platform on Windows (an Arm Mac or PC also accepts the Arm image's license once: `accept-android-license arm`). Only Linux x64 is exercised by CI; macOS and Windows are untested. A connected device or `ANDROID_SERIAL` always wins. A Mac needs the Xcode Command Line Tools (`xcode-select --install`; not Xcode itself). How the build itself works (the KMP rules, Gazelle, the resolver, bumping Kotlin) is in
[`bazel/README.md`](bazel/README.md). A cold `bazel build //...` takes well over 2 minutes, so never run it with a short
timeout; use at least 20 minutes.

| Command | Description |
|---------|-------------|
| `bazel build //...` | Build the JVM and common code: the JVM compiles, the commonMain metadata checks, the module and dependency checks. Android, Kotlin/Native and the browser are optional (see **Optional platforms**); `--config=all-platforms` builds everything, including every platform's compile and the host's `mm` |
| `bazel test //...` | The JVM tests, ktlint, detekt, the lockfile tests and the other checks; `--config=all-platforms` adds the Android host tests, the host's native tests, the browser tests and Android lint |
| `bazel run //app/main/jvm:app` | Run the desktop app |
| `bazel run //app/main/jvm:app_jfr` | Run the desktop app under Java Flight Recorder (method sampling); writes `profile.jfr` in the repo root on exit |
| `bazel run --config=web //app/main/web:serve -- 8080` | Serve the browser app (`//app/main/web:dist`) on http://127.0.0.1:8080 |
| `bazel build --config=android //app/main/android:debug` | Debug APK (`bazel-bin/app/main/android/debug.apk`; `adb install` it) |
| `bazel build --config=native //app/main/cli:mm` / `bazel build //app/main/cli:mm-jvm` | The host's native `mm` / the JVM `mm-jvm` (`bazel-bin/app/main/cli/mm-jvm/bin/mm-jvm`) |
| `bazel test --config=device //...` | Android device tests, on the device adb picks, else on the API 36 emulator Bazel downloads and boots |
| `bazel run //:format` | Regenerate the BUILD files (Gazelle), then ktlint -F |
| `bazel run //:gazelle` | Regenerate the BUILD files only |
| `bazel/renovate/repin.sh` | Re-pin every lockfile (after changing `MODULE.bazel`) |
| `bazel test --config=coverage --config=android $(bazel query 'attr(name, "^test_(jvm\|android)$", tests(//...))')`, then `bazel/kmp/testing/coverage.sh coverage.xml` | Coverage (the IntelliJ engine), one JaCoCo-format XML report |

Target naming: a module `//utils/files:files` builds as `:files_jvm`, `:files_android` and `:files_<target>`
(`_linuxX64`, `_linuxArm64`, `_macosArm64`, `_mingwX64`); its tests are `:test_jvm`, `:test_android` (host),
`:test_<target>` and `:test_device`, plus `:<name>_ktlint`, `:<name>_detekt` and `:<name>_unused_deps`. Narrow a run
to one module with `bazel test //utils/files/...`.

Flags and configs:
- **Optional platforms**: Android, Kotlin/Native and the browser (wasmJs, js) are off by default. Each is a flag (`//bazel/kmp/platforms:android|native|web`,
  `jvm` is on) and a target only one of them builds is `target_compatible_with = <PLATFORM>_ONLY` (`bazel/kmp/optional.bzl`): incompatible
  unless its flag is on. A wildcard skips an incompatible target, so a plain `bazel build //...` or `bazel test //...` does the JVM alone, and
  naming one (`bazel build //app/main/android:debug`) fails as incompatible without `--config=android`. The configs combine:
  `--config=android`, `--config=native`, `--config=web`, `--config=all-platforms`, and `--config=no-jvm` to leave the JVM out
  (`--config=no-jvm --config=android` is Android alone). Incompatibility spreads to whatever depends on a target, so only a platform's roots need
  it: the `kmp_*` macros add it to what they emit, so Gazelle needs no change, and a hand-written Android, native or browser target adds
  `target_compatible_with = ANDROID_ONLY` (and so on) itself.
- `--config=rbe` runs every action on BuildBuddy (Linux), from any OS (a Windows or macOS client builds and tests for
  Linux: the `rbe` config sets the executors' PATH and shell). It works from any OS because the build has no Python or
  C++: a `py_binary` brings Bazel's C++ launcher maker, which a non-Linux machine has no toolchain to analyse for Linux,
  so release tarballs are `kmp_tar` (`bazel/kmp/tar.bzl`, not rules_pkg) and the Java toolchain's proguard allowlister is
  a stub. `--config=cache` only uses its cache (any OS), and
  `--config=rbe-mac` (macOS) runs only the Kotlin/Native klib compiles there, on its Linux toolchain. Copy
  `user.bazelrc.example` to `user.bazelrc` and put your API key in `~/.bazelrc`
  (`common --remote_header=x-buildbuddy-api-key=…`, and `common --bes_header=…` with the same value, or BuildBuddy
  records no invocation). Without a key pass neither config: invocations would still stream to
  BuildBuddy, anonymously. The executors run our image (`bazel/platforms/rbe/Dockerfile`, published by
  `rbe-image.yml`, its digest pinned in `//bazel/platforms:rbe_linux_x64`), so the Compose UI tests run remotely too.
- `--stamp` writes the git commit into the release APK (`META-INF/version-control-info.textproto`); releases pass it.
- `--define=r8_optimize=false` skips R8's optimizer in `//app/main/jvm:release` (shrinking alone checks the keep
  rules, and the optimizer is most of R8's time); CI's PR installer builds pass it. The desktop app is shrunk by
  R8 in class-file mode; its keep rules work around R8 bugs in that output (see `app/main/jvm/r8-rules.pro`).
- `--define=native_optimize=false` links the native executables (`mm`) as debug links against the compiler caches
  (`-g`, no `-opt`): ~15 seconds where the optimised, uncached link is ~8 minutes on BuildBuddy and ~14 on the macOS
  runner. Only the host's own target has caches, so the Windows `mm.exe` link is just unoptimised. CI passes it for
  debug links and leaves it off in production builds.
- `--define=bundle_native_cli=true` puts the host's native `mm` into the desktop installer
  (`//app/main/jvm:installer`: a deb, dmg or msi on its own OS only).

On code pushes to main and on manual runs, `build.yml` builds the optimized native `mm` release assets
for Linux x64, Linux arm64, macOS arm64 and Windows x64. Each desktop OS builds its optimized JVM app image in parallel
with its native CLI. Once both are ready, that OS's installer job downloads them, packages them with
`--define=prebuilt_desktop=true`, and smoke-tests the deb, dmg or msi. Release publishes those installers and the
standalone native assets.

Releases: `//app/main/android:release` (R8, unsigned), `//app/main/jvm:installer`, and `//app/main/cli:mm-linux-x64`,
`:mm-linux-arm64`, `:mm-windows-x64`, `:mm-macos-arm64` (the Apple one only on macOS). The release smoke test,
`bazel test --config=device //app/main/android-smoketest:smoketest_test`, installs the debug-signed minified APK
(`//app/main/android:release_debug_signed`) on a device and drives first run; CI runs it with the other device tests in Android Instrumented Tests, whenever the android flag is on. Cut a release by bumping `VERSION`: every push to main that changes code checks whether `v<VERSION>` is tagged, and if not builds the release beside the usual CI, and once `CI Passed` succeeds the Release job tags the commit `v<VERSION>` and publishes it (`build.yml`; retry with "Re-run failed jobs").

**CI**: every workflow sets Bazel up through `.github/actions/bazel-setup` (on RBE without the disk cache, which
BuildBuddy's cache already holds). `build.yml`'s Build and Test, on Linux (RBE), is `bazel/ci/build_and_test.sh`:
`bazel test //...` (plus the linuxArm64 tests, which run on BuildBuddy's arm64 executors and are cached like any test) with `--config=coverage`, then the Kotlin
JVM and Android tests' merged coverage (`coverage.sh`). It also fails when the configured graph holds a deprecated target
(`cquery 'attr(deprecation, ".+", deps(//...))'`): Bazel only warns about one, and has no flag making that an error. It runs on a BuildBuddy runner (`bb remote`, Remote Bazel) resumed from a snapshot of an earlier run,
warm Bazel server and all, and the job fetches its outputs (`bazel/ci/fetch_artifacts.sh`); a fork's PR runs it on the
GitHub runner. Native Tests run Bazel on a Windows and a macOS runner (`rbe-windows`, `rbe-mac`: klib compiles, and on Windows the test links, go to BuildBuddy; BuildBuddy has no Windows or Mac executors on our plan, so those tests run on the runner and are cached in the remote cache; a fork's PR skips the linuxArm64 tests, which need an executor). Android Instrumented Tests use an API 36 emulator. Desktop Installer runs on Linux, macOS and Windows.
Auto-format PR runs `//:format` on every PR and pushes the fixes, so a stale BUILD file is regenerated, not reported. Dependency submission reads the lockfiles (`repo-scripts dependency-snapshot`), and
`renovate-pins.yml` re-pins Renovate's PRs.

**The v2 redesign** ([`docs/v2`](docs/v2/README.md)) is on the protected branch `v2.0.0` until it merges into main: work on
it through PRs with `v2.0.0` as their base, never by pushing. Those PRs run CI and Qodana as PRs into main do. A push to
`v2.0.0` runs neither. What is left, in order, is in [`docs/v2/plan`](docs/v2/plan/README.md).

**Startup time and the schema** are published: `tools/repo-scripts startup-bench` times the installed app on main's runners
(`bazel/perf`), shown on the site's performance page, and `//tools/schemaspy:docs` builds the database pages. The desktop
installer's AOT caches are trained by the startup probe (`MM_STARTUP_PROBE`, `app/main/jvm`) on the sample database;
`--define=aot=false` skips them, as PR builds do.

**Native**: on a pull request every Kotlin/Native job and Bazel target (the `_linuxX64`, `_linuxArm64`, `_mingwX64`, `_macosArm64` compiles and tests, the native `mm`, `bundle_native_cli`) is skipped: `bazel/ci/build_and_test.sh` leaves the native flag off (`NATIVE=false`). Label the PR `native` to run them; main and manual runs always do. Another label's event skips every job.

**macOS and Windows**: label a PR `mac` to run the macOS jobs (the macosArm64 native tests, the production `mm` and JVM app
image), or `windows` to run the Windows ones (the mingwX64 native tests, the production `mm.exe` and JVM app image), as
main does. Neither is part of a pull request otherwise, bar the native tests under `native`. A change to the toolchains or
to `MODULE.bazel`'s module versions can break them alone, so label it.

**Installer**: label a PR `installer` to package and smoke-test all three desktop installers. PRs skip R8
optimization, and only bundle the native CLI on Linux when the PR also carries the `native` label.
The Linux installer job checks that ServiceLoader providers survive shrinking. On main and manual runs the
Linux production JVM build runs that check on the optimized jars.

**Android**: likewise on a pull request no Android target is built or tested: the `_android` compiles and host tests, the device tests' APKs, the app, its lint and the smoke test (`ANDROID=false` in `bazel/ci/build_and_test.sh` leaves the android flag off, and `coverage.sh` leaves them out too) and not the Android Instrumented Tests job. Label the PR `android` to run them; main and manual runs always do. Another label's event skips every job.

**Web**: likewise the browser targets (`_wasmJs`, `_js`, their Node tests, `//app/main/web`) are left out of a pull request (`WEB=false` leaves the web flag off). Label the PR `web` to run them; main and manual runs always do. Another label's event skips every job.

**Dokka**: label a PR `dokka` to build `//webpage:site` (the KDoc, strategy catalog and web app) as the Pages deploy does, without deploying. No other PR job builds it, and `static.yml` runs only once merged.

**Qodana** (`qodana.yml`, inspections in `qodana.yaml`) scans every PR in full, so it can fail on a finding in a file the PR
doesn't change. It doesn't run on main; a manual run (`workflow_dispatch`) scans any branch. There is no PR mode: it reads
the base before the head in one project model, which leaves the files a PR changes unresolved.

**Pre-push**: Always run `bazel build //... && bazel test //...` locally before pushing.

## Project Structure

A module is a directory with a `BUILD.bazel` that Gazelle writes. Application code is in `app/`, `test/` and `utils/` only, and a module has the path and name v1 gave it where v1 had one.
The layers depend downwards only: `app/main`, `app/ui` and `app/tui` → `app/presenter` → the rest of `app/` → `utils/`.

| Directory | Holds |
|---|---|
| `bazel/` | The build: the Kotlin Multiplatform rules (`bazel/kmp`), the Gazelle extension that writes every `BUILD.bazel` (`bazel/gazelle/kmp`), the Maven resolver and its lockfiles, the module checks — see [`bazel/README.md`](bazel/README.md) |
| `app/` | The application, listed below |
| `utils/` | Platform helpers that know nothing of transactions: `bigdecimal`, `regex` (`compileRegex`, the one way to compile a person's pattern), `files`, `coroutines` (`ioDispatcher`), `archive` (compress and encrypt), `credentialvault`, `localsettings`, `rest` (SCA key pairs), `httpclient` (the one place the Ktor engine is chosen), `browser`, `computername`, `sqlite3`, `compose/*`, `parsers/{csv,qif,ofx,xlsx,pdf,ocr}` |
| `test/` | Test support only: `app` (ledgers, cloud storage and UI checks for tests), `utils`, and `app/comparison`, which gives made-up files to the app and checks the balances against those the old app gave (`main`'s, kept in `MainBalances.kt`) |
| `tools/` | `crypto-dataset` (the coin list), `strategy-catalog` (the published `strategy-library/`), `sample-db` (a database for speed tests), `repo-scripts`, `android-device-test`, `android-studio` |
| `webpage/` | The Pages site |

`app/` holds, from the bottom:

| Directory | Holds |
|---|---|
| `model/` | The types: `model/core`, `model/rules` (the vocabulary a strategy is written in), `model/accounts`, `model/setup`, and the repository interfaces in `model/repository` |
| `db/schema`, `db/read`, `db/write` | The `.sq` files: tables, views and triggers; `SELECT`s; and modifications, each divided by area ([layout](docs/v2/design/database/code.md)) |
| `db/core` | `LedgerStore`, and `LedgerDatabase`: an open database and its queries that read, as `read` |
| `db/writer` | `write`, the queries that write, for the engine alone (and test fixtures) |
| `db/repository`, `db/di` | The repository implementations, and the repositories over an open database |
| `observationmatcher`, `reconciliation` | Which records are one event, and pairing with a comparison source. Neither reads the database |
| `importengineapi` | What is asked of the engine and what it reports: `ImportRequest`, `ImportReport` |
| `di/` | The app's two Metro graphs (`di/core`), their scopes and what a front end hands to them (`di/params`) |
| `importer` | The engine: applies an `ImportRequest` |
| `strategies`, `strategycatalog` | The built-in strategies; a person's own and the published catalogue |
| `csvimporter`, `apiimporter` | Reading files, and reading APIs |
| `importdirectory`, `apiimport` | Folders, adding and reading again; downloading from connections |
| `query` | The one place pages and commands read the ledger |
| `session`, `remotestorage/` | `Databases`, and its copy in the cloud (`remotestorage/sync`, `CloudDatabases`) with Google Drive |
| `importfilesource`, `tasks`, `terminal`, `sampledata` | Where files come from, progress of long work, Mosaic parts, a database that shows every feature |
| `presenter/` | What each page shows and what can be done there, for every front end |
| `ui/`, `tui` | How it looks: the Compose screens (`ui/core` is the app's shell, `ui/components` and `ui/foundation` are shared), and `mm tui` |
| `main/` | The programs: `jvm` (desktop), `android` (with `android-smoketest`), `web`, `cli` (`mm`) |

## Dependency injection

Metro wires the app. `AppGraph` (`app/di/core`) holds what there is one of; its extension `DatabaseGraph` holds the pages,
reads and services of one open database. A front end says what only it knows in `AppParams` and `DatabaseParams`
(`app/di/params`) and takes everything else from a graph: don't construct by hand what a graph can provide.

Application code doesn't depend on Metro. A module that is wired in has a sister `di` module beside it
(`app/presenter/pay/di`), holding `@BindingContainer` objects contributed to `AppScope` or `DatabaseScope`. Metro merges
what is on the graph's compile classpath, so Gazelle adds every contributor to the graph module and exports what the graph
files import: neither needs a directive. A new binding goes in the sister module of what it provides. Generated code can
need a type that nothing imports, which strict deps reports: `kmp_export` it from the
module whose API has that type, such as the page module the `di` module provides.

Tests take their graphs from `test/app/di`: `withTestGraph` for a new database wired as the app wires it, and
`testAppParams` for a whole app over memory. A test says only what it is about.

## Money

- **NEVER** use `Double` or `Float` for monetary calculations or parsing. Use `BigDecimal` (`utils/bigdecimal`),
  constructed from a `String`.
- An amount is stored as its decimal text, so no asset has a scale.

## Database

The design is [`docs/v2/design/database`](docs/v2/design/database/README.md), and the modules that hold the `.sq` files are in
[`code.md`](docs/v2/design/database/code.md). No module holds both queries and modifications.

- **Only the engine writes**: a new write is a function in `app/importer`. The build refuses `app/db/writer` to any other
  module.

- **Async queries**: the queries are generated with `generateAsync`, because the browser's worker driver can't block, so
  every query and transaction suspends on every platform. Read with `awaitAsList`/`awaitAsOne`/`awaitAsOneOrNull`, never
  `executeAs*`, which compiles but throws on an async result. **Never `withContext` inside a `transaction {}`**: the JVM
  and native drivers keep the open transaction per thread.
- **No raw SQL** unless SQLDelight can't express the statement. Every query is a `.sq` query.
- **All ledger SQL is timed** in `app/db/core`. Add reads to the appropriate `app/db/read` module and writes to
  `app/db/write`, then use the existing ledger query objects so the driver times them automatically. If a read-only
  format probe needs a platform API, use the shared `timeSql` helper. The `LedgerSql` tag logs each statement's
  elapsed time and outcome at Info, including cursor consumption. Keep data in bound parameters. The log includes bound
  values in parameter order and shows binary values by byte count. Treat SQL logs as private ledger data.
  Desktop writes SQL timings to `~/.moneymanager/logs/ledger-sql.log` and `mm` writes them to `~/.moneymanager/logs/mm2-sql.log`.
- **Every query has a caller in the app.** A read only tests make lives in `test/app/db/read` (`database.testReads`);
  `bazel test //bazel/checks:query_callers_test` fails on a query no main source calls.
- **No versioning or migrations yet** (BETA): don't write backward-compatible changes.
- Store booleans as INTEGER (0/1). Don't use `AS Boolean` in `.sq` files.
- **Nullable columns are a code smell**: put a value only some rows have in its own table keyed by the row.
- Writes go through the engine (`app/importer`), which keeps the change history; pages and commands read through
  `app/query`.

## Databases, cloud and credentials

Which database is open is decided by `Databases` (`app/session`) over a `LedgerStore` (`app/db/core`), for every front end.
Its copy in the cloud is `CloudDatabases` (`app/remotestorage/sync`), which `Databases` takes as its hooks. Secrets never live in the
database: `utils/credentialvault` keeps them in one encrypted, password-protected file. The password is never stored.

## Imports

See [`docs/v2/design/import-engine`](docs/v2/design/import-engine/README.md). A strategy is configuration: rules over
records, the same vocabulary for files and APIs. Built-in strategies must import exactly as before when the engine
changes: don't edit an expected result to make a refactor pass; report the difference instead.

## Packages

**One package, one module** — no package may be declared by the main sources of two modules. Gazelle enforces it. When
splitting a module, give the new one its own package. Test source sets are exempt.

## Logging

**Kermit is the only logger.** Declare `private val logger = Logger.withTag("<FileOrClassName>")`. Don't add another
logging library or call `android.util.Log`/`println` for diagnostics. A CLI logs to stderr or a file, never stdout.

## CLI

`mm` (`app/main/cli`) is documented in [`docs/cli-json.md`](docs/cli-json.md) and [`webpage/cli.html`](webpage/cli.html). stdout carries only the result. When you change
a command, option, exit code, env var or release asset name, update it.

## UI

Compose Multiplatform with Material 3; the design is [`docs/v2/design/ui`](docs/v2/design/ui/README.md). What a page
shows and does lives in `app/presenter`, so `app/ui` and the terminal don't each re-derive it. Every dialog, list and control
that two pages use belongs in `app/ui/components`.

## Development Guidelines

### Dependencies

- **Always use the latest release** of a library, tool, Bazel module or action, including recent ones. Don't hold
  back to an older version because a release is new: Renovate keeps every version current (and automerges once CI
  passes), so pick the newest when adding or bumping something, never a deliberately older one.
- Every version lives in `MODULE.bazel`, never in a BUILD file: there is no Gradle version catalog. An app library is
  an `alias: "group:artifact:" + VERSION` entry of `maven_kmp.install(artifacts = …)`, its version a constant with a
  `# renovate: <group:artifact>` comment (libraries released together share one), then `bazel run @maven_kmp//:pin`.
  An npm package the browser code imports is a `maven_kmp.install(npm = …)` entry, its version a constant with a
  `# renovate-npm: <package>` comment (see `bazel/README.md`)
- The build's JVM tools (detekt, ktlint, Dokka, SchemaSpy, R8, AGP's tools, Android lint) are plain Maven
  artifacts: rules_jvm_external `maven.install`s in `MODULE.bazel`, with their versions written there and locks in
  `bazel/maven/`. After changing one, `REPIN=1 bazel run @<name>//:pin` (see `bazel/README.md`, "Maven tools")
- Don't write `deps` by hand: import the type and run `bazel run //:gazelle`, which resolves each import to a module
  or a `@maven_kmp//:<alias>` library. What no import explains (a runtime-only library) is a
  `# gazelle:kmp_keep_dep` directive; an API dep other modules see is `# gazelle:kmp_export`

### Code Style

- **Split a file that passes 1000 lines.** Break it along its real seams into cohesive files (one concept each, named for it, in the same package) rather than letting it grow. `bazel test //bazel/checks:file_length_test` fails on a Kotlin file over the limit (like `no_python_test`, it reads the working tree and runs only when the build targets this machine)
- **No redundant prefix on a name.** A file or class whose package already carries a prefix in some form drops it: in `com.moneymanager.csvimporter` write `LegLinking.kt`, not `CsvLegLinking.kt`; the package says it's CSV. Rename an offender when you touch it
- **No Python in the repo** (#1264): write a script as a subcommand of `tools/repo-scripts` (Kotlin), Starlark or small shell. Don't commit `.py` files or call `python`; `bazel test //bazel/checks:no_python_test` fails on it. The test reads the working tree, so it runs locally even with `--config=rbe`, and only when the build targets the machine running Bazel (`HOST_CONSTRAINTS`): `--config=rbe` from Windows or macOS skips it
- Run `bazel run //:format` before committing
- **Destructure with square brackets, never parentheses**: `val [a, b] = pair`, `.map { [a, b] -> … }`. Qodana's "Position-based destructuring should use positional syntax" fails the PR on every `val (a, b) = …`, and ktlint and the compiler accept both, so only Qodana catches it. Check what you write (and what you generate in tests) before pushing: `git diff origin/main -U0 | grep -E '^\+.*val \('`
- **JSON is `@Serializable` classes, never built by hand**: declare a `@Serializable` class for every JSON shape the code writes or reads (a stored snapshot, history content, a config) and use `Json.encodeToString`/`decodeFromString`. Never assemble or pick apart JSON with `buildJsonObject`, `putJsonArray`, `JsonPrimitive` or `jsonObject["…"]`: a class names every field once, documents the shape and is checked by the compiler. This includes JSON typed into the source as a string: a built-in strategy is constructed from the strategy data classes, never written as JSON text
- Import types explicitly, never use fully qualified names in code
- Comments should explain "why", not "what" - prefer self-documenting code
- Never skip the dependency checks (strict deps, `:<name>_unused_deps`)
- **Never use `@Suppress("DEPRECATION")`** to silence deprecated API warnings. Always migrate to the replacement API instead (e.g. use `LocalClipboard` instead of `LocalClipboardManager`).

### Testing

- **`test/` is for test support only**: its modules are used by test source sets alone.
- Tests in `commonTest` run on every platform the module has.
- Open a database inside the test's `runTest` body, not in a `@BeforeTest`: the browser's test runner doesn't wait for it.
- Use `runComposeUiTest` for UI tests.
- Android tests require a manifest with a `ComponentActivity` declaration.
- **Android device tests**: `bazel test --config=device //...`, on a connected device, or on the emulator
  `tools/android-device-test` boots from `@android_emulator`. The emulator's API level is `MODULE.bazel`'s
  `android_sdk.levels` `target_sdk`; after changing it run `bazel/renovate/repin.sh`.
- **No `,`, `(`, `)` or `'` in a backticked test name.** It compiles on the JVM and fails Kotlin/Native or Android's D8.
  `bazel test //bazel/checks:test_names_test` fails on it.

### Platform Support

- **JVM** ✅ | **Android** ✅ | **Web** (wasmJs, js) | **Native** (`mm`: linuxX64, linuxArm64, macosArm64, mingwX64) |
  **iOS** planned
- A module joins a platform with `# gazelle:kmp_targets` in its BUILD file. JVM-only APIs in the `commonMain` of a module
  with other targets fail the build.
- **No classpath resources** (native has none): data a module ships is compiled into `commonMain` by `kotlin_constants`
  (`//bazel/kmp/constants`), wired with `# gazelle:kmp_generated_srcs`.
- **Never write `/*` inside a block comment**: Kotlin nests block comments.

### Common Issues

1. **Java**: everything runs on, and the desktop app bundles, `MODULE.bazel`'s `JDK` (Azul Zulu 27, which Bazel
   downloads; Zulu because it ships the `jmods/` jlink reads, which Temurin dropped in 24). Renovate bumps
   it to every release, LTS or not, and `repin.sh` (`repo-scripts repin jdk`) rewrites the archives and `.bazelrc`'s
   `remotejdk_<n>`, and `.tool-versions` (for asdf/mise) to the Linux x64 Zulu build. `JDK` keeps the full Java
   version, including security build components. Each platform pins its newest available build up to that version
   within the same major.minor.patch release; a platform with no build in that release fails the repin. Lagging
   platforms are checked again on every repin. Javac runs on it through `//bazel/kmp/java:java_toolchain`. Code compiles for that JDK, or for the newest
   Java the Kotlin compiler targets if that is older. `repo-scripts repin bytecode` sets it after every JDK
   or Kotlin bump in `.bazelrc`'s `java_language_version`s, the Java toolchain's `source_version`/`target_version` and
   the Kotlin toolchain's `jvm_target` (`bazel/kmp/BUILD.bazel`).
   A plugin that can't handle the new bytecode (or Kotlin) fails that Renovate PR's build
2. **SQLDelight**: write queries are `suspend` and return `Long`, not `Unit`; read with `awaitAs*`, never `executeAs*`
3. **Kotlin bumps**: Kotlin, `rules_kotlin` and the Kotlin/Native pins move together — see
   [`bazel/README.md`](bazel/README.md), "Bumping Kotlin"
4. **`jvmAndroidMain`**: code shared by JVM and Android only goes in `src/jvmAndroidMain/kotlin` (tests in
   `src/jvmAndroidTest/kotlin`); `kmp_library` compiles it into both the JVM and the Android fragments
