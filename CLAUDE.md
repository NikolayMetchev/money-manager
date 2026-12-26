# CLAUDE.md

This file provides guidance to Claude Code when working with this repository.

## Project Overview

Money Manager is a Kotlin Multiplatform personal finance app targeting JVM and Android.

## Design Principle: Generalize, Don't Add

**Prefer generalizing or reusing an existing feature over adding a new one.** The goal is a small set
of very composable, generic features that are easy to understand and configure — not a pile of
source-specific knobs.

**Why:** import features used to be added one source at a time (Wise, Monzo, Crypto.com, Binance,
Kraken, Coinbase, Bybit, Koinly, Curve), so the same few ideas ended up existing 3–6 times under
different names, with CSV and API each keeping their own copy. The import-strategy consolidation stack
(#897, #898, #899, #894) had to collapse them back into a handful of shared vocabularies (see
**Import Strategies**). It also turned up dead config (`fixedDirection` had an editor dropdown but did
nothing) and features that only built-ins could configure. Don't recreate that debt.

**How to apply:**
- Before adding a config field, rule type, pipeline or screen, look for the existing concept that
  already covers it — `StrategyRule`/`RuleAction`, `Condition`, `ValueExpr`, `LegGroupRule`, `FeeRule`,
  `ApiPaging`/`ApiDateWindowing`, `ApiAccountsSource`, the `ImportBatch` intents, the leg matcher —
  and extend or parameterize that.
- A new data source should be **configuration, not code**. If a source can't be expressed, find the
  missing *generic* capability and add it in a way every source can use, for CSV and API alike. Never
  put source-specific code outside a built-in strategy's config.
- If an existing feature is too narrow, replace it with the more general one and **retire the old one
  completely**: no parallel code paths and no legacy fields kept "just in case". Strategy configs aren't
  versioned (see **Import Strategies**), so a retired field is simply deleted.
- Keep vocabularies small and orthogonal so they compose: one way to ask "does this match?", one way
  to compute a value, one ordered rule list, one shared editor for each concept.
- Everything a built-in strategy can do must be configurable in the UI. If no editor can set it, it
  isn't a feature yet.
- When you're unsure whether two things should stay separate, say so and ask rather than adding a third
  variant. When unifying would change existing outcomes, leave them separate and document why, as #894
  did for the trade-side reconcilers.

## Technology Stack

- **Language**: Kotlin | **Build**: Bazel | **JVM**: 27 (bytecode as new as Kotlin targets)
- **Database**: SQLite via SQLDelight | **DI**: Metro 
- **UI**: Compose Multiplatform with Material 3
- **Object Mapping**: Mappie | **Code Quality**: Detekt, ktlint | **Logging**: Kermit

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
  rules, and the optimizer is most of R8's ~3 minutes); CI's PR installer builds pass it. The desktop app is shrunk by
  R8 in class-file mode; its keep rules work around two R8 bugs in that output (see `app/main/jvm/r8-rules.pro`).
- `--define=native_optimize=false` links the native executables (`mm`) as debug links against the compiler caches
  (`-g`, no `-opt`): ~15 seconds where the optimised, uncached link is ~8 minutes on BuildBuddy and ~14 on the macOS
  runner. Only the host's own target has caches, so the Windows `mm.exe` link is just unoptimised. CI passes it for
  debug links and leaves it off in production builds.
- `--define=bundle_native_cli=true` puts the host's native `mm` into the desktop installer
  (`//app/main/jvm:installer`: a deb, dmg or msi on its own OS only).

The desktop installer packages `:app_image_aot`, the app image with a JDK AOT cache per launcher, trained by running
each on the benchmark database (`//tools/bench-db:bench_db`); see `bazel/README.md`, "AOT caches". A cache is only
valid while the installed jars keep their pinned modification times.

On code pushes to main and on manual runs, `build.yml` builds the optimized native `mm` release assets
for Linux x64, Linux arm64, macOS arm64 and Windows x64. Each desktop OS builds its optimized, AOT-trained
JVM app image in parallel with its native CLI. Once both are ready, that OS's installer job downloads them,
packages them with `--define=prebuilt_desktop=true`, and smoke-tests the deb, dmg or msi. Release publishes
those installers and the standalone native assets.

**Startup tracking**: each Time startup job waits for its own platform’s binaries and the shared benchmark
databases and driver built on Linux. It runs `bazel/perf/startup_bench.sh` on Linux, macOS and Windows,
with and without the JVM AOT caches. The record job appends main's results to `startup.jsonl` on the
`perf-data` branch for `webpage/performance.html`. Release can proceed while the benchmarks run.

Releases: `//app/main/android:release` (R8, unsigned), `//app/main/jvm:installer`, and `//app/main/cli:mm-linux-x64`,
`:mm-linux-arm64`, `:mm-windows-x64`, `:mm-macos-arm64` (the Apple one only on macOS). The release smoke test,
`bazel test //app/main/android-smoketest:smoketest_test`, installs the debug-signed minified APK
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

**The v2 redesign** lives on the protected branch `v2.0.0` ([`docs/v2`](docs/v2/README.md)): work on it through PRs with
`v2.0.0` as their base, never by pushing. Those PRs run CI and Qodana as PRs into main do. A push to `v2.0.0` runs neither.
The work, in order, is in [`docs/v2/plan`](docs/v2/plan/README.md). The new app is built beside the old one, in `core/` (model, database, engine:
nothing that draws; `core/queries` is the one place pages and commands read the ledger), `pages/` (what each page shows) and `screens/` (how it looks; `bazel run //screens/desktop:app`), with test support in
`test/core/`. Neither app may use the other's code (`//bazel/checks:old_and_new_apart_test`).
Which v2 database is open is decided by `Databases` (`core/session`) over a `LedgerStore` (`core/db`), for every front end. Its copy in the
cloud is `CloudDatabases` (`core/cloud`), which `Databases` takes as its hooks. `core/sampledata` makes a database that shows every feature, and
`bazel build //tools/sample-db:sample_db` one for speed tests.
`//test/comparison` gives the same files to both and compares the balances. Every test of the old app is named in `docs/v2/plan/tests-by-name.txt`:
list one that is added, and say what covers it before one is deleted (`//bazel/checks:old_tests_listed_test`).

**Native**: on a pull request every Kotlin/Native job and Bazel target (the `_linuxX64`, `_linuxArm64`, `_mingwX64`, `_macosArm64` compiles and tests, the native `mm`, `bundle_native_cli`) is skipped: `bazel/ci/build_and_test.sh` leaves the native flag off (`NATIVE=false`). Label the PR `native` to run them; main and manual runs always do. Another label's event skips every job.

**macOS and Windows**: label a PR `mac` to run the macOS jobs (the macosArm64 native tests, the production `mm` and JVM app
image), or `windows` to run the Windows ones (the mingwX64 native tests, the production `mm.exe` and JVM app image), as
main does. Neither is part of a pull request otherwise, bar the native tests under `native`. A change to the toolchains or
to `MODULE.bazel`'s module versions can break them alone, so label it.

**Installer**: label a PR `installer` to package and smoke-test all three desktop installers. PRs skip AOT training
and R8 optimization, and only bundle the native CLI on Linux when the PR also carries the `native` label.
The Linux installer job checks that ServiceLoader providers survive shrinking. On main and manual runs the
Linux production JVM build runs that check on the optimized jars.

**Android**: likewise on a pull request no Android target is built or tested: the `_android` compiles and host tests, the device tests' APKs, the app, its lint and the smoke test (`ANDROID=false` in `bazel/ci/build_and_test.sh` leaves the android flag off, and `coverage.sh` leaves them out too) and not the Android Instrumented Tests job. Label the PR `android` to run them; main and manual runs always do. Another label's event skips every job.

**Web**: likewise the browser targets (`_wasmJs`, `_js`, their Node tests, `//app/main/web`) are left out of a pull request (`WEB=false` leaves the web flag off). Label the PR `web` to run them; main and manual runs always do. Another label's event skips every job.

**Dokka**: label a PR `dokka` to build `//webpage:site` (the KDoc, schema docs, strategy catalog and web app) as the Pages deploy does, without deploying. No other PR job builds it, and `static.yml` runs only once merged.

**Qodana** (`qodana.yml`, inspections in `qodana.yaml`) scans a PR in PR mode: it reports only problems in the files the
PR changes. It doesn't run on main; a manual run (`workflow_dispatch`) scans a branch in full. A change whose
effects reach other modules (a shared API, the DI graph, `qodana.yaml`, the inspection profile) should carry the
`qodana-full` label, which reruns the PR's scan in full; removing the label goes back to PR mode. Qodana has its own
workflow because label events start it: any other label's run skips, without cancelling the scan in progress.

**Pre-push**: Always run `bazel build //... && bazel test //...` locally before pushing.

## Project Structure

### Modules

| Module | Purpose |
|--------|---------|
| `bazel/` | The build: the Kotlin Multiplatform rules (`bazel/kmp`), the Gazelle extension that writes every `BUILD.bazel` (`bazel/gazelle/kmp`), the Maven resolver and its lockfiles, the module checks — see [`bazel/README.md`](bazel/README.md) |
| `utils/bigdecimal/` | Arbitrary-precision decimal arithmetic: `java.math` on JVM/Android, a java.math-identical (unscaled, scale) pair over ionspin's `BigInteger` on native and the browser (`nonJvmMain`) |
| `utils/currency/` | Currency formatting (locale-aware on JVM/Android, plain decimal + code on native and the browser) native and the browser pad to the minor unit the database's currency records |
| `utils/regex/` | `compileRegex`, the one way to compile a person's or a strategy's pattern, into a `PortableRegex`: Java's syntax (`(?i)`, `\Q…\E`, lookbehind) on every platform, and an invalid pattern is an `IllegalArgumentException`. It is `Regex` everywhere but Kotlin/JS, whose `Regex` is the browser's RegExp; there it runs Kotlin's own regex engine, copied into `jsMain` (its `README.md` says from where and what changed). `escapeRegex` quotes a literal as `\Q…\E` everywhere, so a saved pattern reads the same wherever it was made. Store a compiled pattern as `PortableRegex`, never `Regex` |
| `utils/browser/` | `BrowserLauncher` (opens the Google consent URL) and its one system implementation, `SystemBrowserLauncher`, over `openInSystemBrowser` per target: a process on the JVM, `fork`/`exec` on Linux, `NSWorkspace` on macOS, `ShellExecute` on Windows (Android has none: Google Identity Services). `linuxBrowserOpenCommand` is the Linux argv; under Hyprland a separate `hyprlandFocusCommand` also asks `hyprctl` to focus the browser (by its desktop entry's `StartupWMClass`), as `xdg-open` carries no activation token. `PrintUrlBrowserLauncher` is for headless/SSH |
| `utils/coroutines/` | `ioDispatcher`: `Dispatchers.IO` on the JVM and native, `Default` in the browser. Common code uses it, never `Dispatchers.IO` (a JVM member and a native extension, so the browser has none) |
| `utils/humanreadable/` | English file-size / duration / "time ago" formatting (replaces Human-Readable, whose localisation layer pulled ICU4J into the desktop build) |
| `utils/archive/` | Compress + password-encrypt the DB archive (`ArchiveCodec`); shared by remote backends and the credential vault. zlib is `java.util.zip` on JVM/Android and the platform zlib on native; crypto is the JDK provider or openssl3. `ArchiveGoldenTest` checks each platform reads the others' archives |
| `utils/sqlite3/` | The SQLite every native binary links statically: `CompileBundledSqliteTask` builds the pinned amalgamation (`sqlite_amalgamation.version` in `MODULE.bazel`, SHA-256 checked) with Kotlin/Native's own clang, and a cinterop klib embeds it. JVM and Android keep their own SQLite |
| `utils/files/` | Plain-file access over kotlinx-io `SystemFileSystem`, one implementation for JVM, Android and native: home dir and `~` expansion, `~/.moneymanager`, whole-file reads/writes, atomic replace, last-modified time. Use it instead of `java.io.File`/`java.nio.file` |
| `utils/localsettings/` (+ `di/`) | App-level settings kept outside any database (`lastDatabase`, remote bindings, vault path). Desktop JVM and native share one JSON file, `~/.moneymanager/settings.json` (`JsonLocalSettings` over a `SettingsText`), so the desktop app and the CLI see the same state; the browser keeps the same JSON in a `localStorage` item, and Android keeps SharedPreferences. The desktop app moves any old `java.util.prefs` values into the file on first use |
| `utils/credentialvault/` | The encrypted, password-protected credential file (API tokens, Google refresh tokens) that outlives the DB — see **Credentials** |
| `utils/parsers/{csv,qif,ofx,xlsx}/` | File-format parsers. `ofx` reads OFX 1.x (SGML, closing tags optional) and 2.x (XML) with its own small tokenizer, honouring a declared Windows-1252 character set |
| `utils/parsers/pdf/` | PDF text extraction and page rendering (`PdfRenderer`: page sizes, and a page drawn on white as RGBA pixels at the size asked, which the import detail screen's PDF tab shows; one `PdfiumSession` per platform serves both, as pdfium isn't reentrant): pdfium (bblanchon's prebuilt libraries, pinned in `MODULE.bazel`), whose calls one `Pdfium` walk makes over a per-platform binding: FFM on the JVM; on native `pdfium_loader.c` (`kmp_static_library`), which `.incbin`s the target's shared library (bblanchon ships no static one) and dlopens it once `PdfiumLibraryFile` has written it, with its license notices, under `~/.moneymanager/native/`, so `mm` stays one file; in the browser pdfium's WebAssembly build (the npm `@embedpdf/pdfium`, loaded on first use, so `extract` suspends); on Android JNA (`AndroidPdfium`) over bblanchon's Android builds, which the module's `:pdfium_android` packages as AAR parts (`jni/`, notices, keep rules; JNA itself is an `android_aars` AAR). `PdfLineBuilder` rebuilds layout lines from glyph positions (columns stay two or more spaces apart). `PdfiumTextExtractorTest` (commonTest) reads the same fixture on every platform, Android on a device (`:test_device`) |
| `utils/rest/` | Shared Ktor `ApiClient`, request signing, SCA challenge signing (`ScaCrypto`: RSA keys + SHA256withRSA on cryptography-kotlin, so native too; suspending, as WebCrypto has no blocking calls) and API traffic recording |
| `utils/httpclient/` | The one place the Ktor engine is chosen: `platformHttpClient()` runs on Ktor's `ktor-client-engine-defaults` (OkHttp on JVM/Android, Curl on Linux, Darwin on macOS, WinHttp on Windows; native TLS comes from the OS or the statically linked libcurl), found by engine discovery. Build every production `HttpClient` with it, never with a named engine. R8 keeps `OkHttpEngineContainer` for the ServiceLoader lookup |
| `utils/compose/{filePicker,scrollbar}/` | Platform file/folder pickers and scrollbar widgets. In the browser a picker is an `<input type=file>`, a save is a download, and folders are unsupported |
| `app/model/core/` | The flat `domain.model` package: entities, ids, `Money`, audit entries. Depends on nothing but `utils/bigdecimal` and `utils/files` (and, in the browser, the zone database `@js-joda/timezone`) |
| `app/model/calendar/` | Locations: `HolidayCalendar` (Strata's shape: a code like `GBLO`, zone, weekend days, explicit holidays and weekend working days), `CombinedCalendar` (a day is open only if every calendar is), `WeekendOnlyCalendar`. The app bundles no calendars: the catalog publishes OpenGamma Strata's, rendered 1950–2099 when it is published |
| `app/model/rules/` | The strategy vocabulary that CSV and API share: `StrategyRule`/`RuleAction` and their `RuleEngine`, `Condition`, `ValueExpr`, `AssetCodeRules`, `FeeRule`, `ForeignAmount`, `RuleEvaluator` — see **Import Strategies** |
| `app/model/{apistrategy,accountmapping,csv,qif,ofx,csvstrategy,importdirectory,passthrough,reconciliation,timeline}/` | One module per `domain.model` sub-package. All depend on `model/core` except `qif` and `ofx` (only `QifColumns`, `OfxColumns`); `csvstrategy`→`qif`+`ofx`+`accountmapping` |
| `app/model/repository/read/`, `app/model/repository/write/` | `*ReadRepository` / `*WriteRepository` interfaces. `write` depends on `read` (each write interface extends its read) |
| `app/db/schema/`, `app/db/read/`, `app/db/repository/`, `app/db/write/`, `app/db/core/` | SQLDelight schema; generated read SQL + Mappie mappers + JSON codecs; read repository impls; write SQL + impls; `DatabaseManager` and services |
| `utils/sqlite3/driver/` | SQLDelight drivers that both apps use: `fileSqliteDriver` (native) and `WebSqliteDriver` over `SqliteChannel` (browser) |
| `utils/sqlite3/worker/` | The browser's database worker, in JavaScript: sqlite-wasm (the npm `@sqlite.org/sqlite-wasm`) behind one message per request (`handler.mjs`), over OPFS in the app (`worker.mjs`) and over memory in the browser targets' tests (`memory.mjs`) |
| `app/db/rawsql/` | `RawSql`: the one place hand-written SQL runs (see **Database**); visibility-restricted to `app/db/core`, `app/db/write` and `app/query` |
| `app/db/seed/`, `app/db/schemaspy/` | Static seed SQL; SchemaSpy docs generator for the Pages site |
| `app/cryptodata/` | Bundled crypto asset catalog plus its refresher/installer (built by `tools/crypto-dataset`) |
| `app/tasks/` | The one progress type `Progress` (every import, download, DB open and cloud sync reports it), its `PhasedProgress`/`WeightedProgress` folding helpers, and `TaskManager`: background tasks as a `StateFlow`, deduped by key, with child tasks and cancellation. Pure coroutines, so the UI, CLI and TUI share it; the Compose `TaskPanel` (`app/ui/foundation`) only collects it |
| `app/terminal/` | Terminal widgets for `TaskManager` tasks on **Mosaic** (`TaskProgressView`), shared by the CLI and the TUI. Mosaic only lays out: `TaskProgressRenderer` composes each frame to text and draws it into `StderrRegion` on stderr (Mosaic's own runner writes to stdout and takes raw mode, which would break JSON output and prompts). `ProgressMode` picks live bars, plain lines (not a TTY, `NO_COLOR`, `TERM=dumb`) or nothing (`--quiet`); Ctrl-C cancels the tasks, leaves the summary and throws `TasksInterruptedException` |
| `app/tui/` | The full-screen terminal UI on **Mosaic**, run as `mm tui`: `runFullScreen` (its own runner: raw mode, alternate screen, and `KeyFilterTerminal` dropping keys Mosaic 0.18 would throw on), the `TuiApp` shell (tabs, `?` help, footer), `TuiController` (open, switch, close databases through a `TuiSessionHost` the CLI supplies) and `DialogPrompter`, the dialog `Prompter`. Screens are `TuiScreen` entries in `DEFAULT_SCREENS` (Status, Accounts, Transactions, Imports), rendering the shared presenters. Per open database the controller keeps a `SessionWork` (its `SessionImports`, a `TaskManager` and the scope they run on), cancelled and joined before the database closes, and reloads a cloud-backed one from the cloud (`reloadFromRemote`, close → download → reopen through the host). `DialogPrompter.inform` shows non-blocking text, such as the Google sign-in URL `mm tui` routes there through `SignInRelay`. The shell keeps the browsed account, so Accounts opens one in Transactions. No clikt, no CLI options |
| `app/session/` | Headless database bootstrap shared by the desktop app, Android and the CLI: `DatabaseSessions` resolves what to open at startup (`StartupTarget`: explicit `--db`, a cloud binding's kept copy or password restore, the last database, or first run), opens it into a `DatabaseSession` (the database, `DatabaseComponent`, the edit-gated `ImportEngine`, read-only `AppServices`), binds the credential vault and captures the cloud sync baseline. `SessionImports` builds the session's `ImportDirectoryService` and `ApiImportService` on one write lock and is the one way to run imports: `run(manager, ImportRequest)` does directories, APIs or both at once (each side isolated), unlocks the vault first, refreshes the materialized views once, and returns an `ImportRunOutcome` with its flattened `needsAttention`. `mm import`, the TUI and the desktop app all build one per session. `AppStartupHost` only adds the screens and prompts |
| `app/query/` | Non-UI read queries the desktop app, CLI and TUI share: `AccountQuery` joins accounts, owners, balances and the shadow flag, and `AccountSnapshot.filter(AccountQueryCriteria)` is the one owner/name (substring or regex)/asset/shadow/non-zero filter, and `resolveAccount(AccountRef)` the one "exactly one account" lookup. `TransactionQuery` pages one account's running balances both ways behind an opaque cursor (`page`, `pageBefore`, `pageContaining`), `TransactionDetailQuery` reads one row's legs, attributes, linked transfers and sources, and `parseDateBound` is the one way a typed date becomes a range end; `ImportDirectoryQuery` reports each folder's file counts. `@Serializable` JSON DTOs (`AccountJson`, `TransactionJson`, …, wrapped in `Envelope`) carry amounts as decimal strings |
| `app/presenter/core/`, `app/presenter/accounts/`, `app/presenter/people/`, `app/presenter/transactions/`, `app/presenter/imports/`, `app/presenter/status/` | Screen presenters shared by the Compose UI and the TUI (see **Presenters**). `core` holds the schema-error-aware flow collection (`collectAsStateWithSchemaErrorHandling`, `rememberFlowAsStateWithSchemaErrorHandling`, `GlobalSchemaErrorState`, `rememberSchemaAwareCoroutineScope`); one module per feature after that. Compose runtime only, so native too |
| `app/importdirectory/` | `ImportDirectoryService`: import-directory orchestration the desktop app, CLI and TUI share. "Download all" (concurrent, discovers subfolders while downloading, one failing folder never stops the rest), single-folder download and re-download, each folder a child task of the `TaskScope` it's given; plan + apply for CSV/QIF/OFX "import all" / "re-import all". Plans return the files that need a person (`NeedsAttention`: no strategy, a source account nobody set) instead of skipping them silently. Owns the write lock its concurrent runs share, so build one per session (`SessionImports`, `app/session`) |
| `app/apiimport/` | `ApiImportService`: API-connection orchestration the desktop app, CLI and TUI share. Creates missing connection rows from the unlocked vault (`ensureConnections`), downloads a credential's new session (secrets from the vault, incremental unless forced, the statement-region gate from `currentCountryCode()`), imports a session (then marks it imported and refreshes the materialized views), and "download & import all": every download a child task, one import queue. Sessions whose counterparties need confirming come back as `needsAttention` |
| `app/importengineapi/` | `ImportEngine` interface + `ImportBatch`/`ImportResult` model + `ImportEngine.*` write helpers (DB-free) |
| `app/importer/` | `ImportEngineImpl` — the **sole** DB writer (consumes write repositories): a thin facade whose `applyBatch` runs the batch as named phases, each its own collaborator (`BatchValidation`, `ConfigMutationWriter`, `ReferenceDataWriter`, `TradeImporter`, `AccountResolver`, `PersonResolver`, `TransferImporter`, `RerunSettlement`, `SourceObservations`, `ReconciliationCopier`, `HandEdits`), then the match and materialize steps |
| `app/csvimporter/`, `app/apiimporter/` | Parse/download sources and build an `ImportBatch` (DB-free, enforced). A QIF or OFX file (a document format, `ImportFileKind.isDocument`) is staged as a CSV import of its rows over its fixed columns (`stageDocumentImport`: `QifColumns`, one row per transaction or split; `OfxColumns`, one row per `STMTTRN`, its date-time split into Date, Time and UTC Offset), so from then on it is a CSV import like any other. A document is matched to a strategy as a whole (any one row may name the institution), and `documentKind()` tells a QIF or OFX strategy by its identification columns |
| `app/reconciliation/` | Source-agnostic reconciliation: leg matcher + shadow→real auto-link planner (DB-free, enforced) |
| `app/strategies/` | Built-in strategy/pass-through definitions in Kotlin — rendered to the `webpage/strategy-library` catalog site by `tools/strategy-catalog` on Pages deploys (DB-free, nothing checked in or seeded). The catalog also publishes the asset list: the ISO 4217 currencies and crypto coins with their aliases (see **Money and Currency Handling**) |
| `app/strategycatalog/` (+ `di/`) | Browse/install the published strategy catalog (`StrategyCatalogController`) |
| `app/sampledata/` | The sample data behind Settings' "Generate sample data": `generateSampleData` writes it all through the `ImportEngine` (DB-free). Visible to `app/ui/settings` only |
| `utils/importfilesource/{core,localfolder}/` | Shared `ImportFileSource` abstraction and local-folder / Android SAF implementations |
| `app/importfilesource/core/` | The old app's directory-specific factory and Drive folder picker interfaces |
| `app/remotestorage/core/` | Generic `RemoteStorageProvider` interface + factory (DB-free, backend-agnostic) |
| `utils/googledrive/` | Google Drive backend — Drive REST v3 over Ktor (every platform) |
| `utils/googledrive/loopback/` | The installed-app loopback sign-in (desktop and CLI): `LoopbackRedirectReceiver` on raw `ktor-network` sockets, which the browser has none of, and the vault-backed `googleDriveProvider`/`googleDriveTokenSource` built on it |
| `app/remotestorage/sync/` | Hydrate/push orchestration (`RemoteDatabaseSyncService`/`RemoteDatabaseController`) |
| `app/di/scope/`, `app/di/params/` | The `AppScope`/`DatabaseScope` markers, and `AppComponentParams`. Leaf modules, so contributing a DI module costs nothing else |
| `app/di/core/` | The `AppComponent` graph only. Metro merges contributors off its compile classpath (see **Dependency Injection**) |
| `app/db/di/`, `app/remotestorage/di/`, `app/strategycatalog/di/`, `utils/localsettings/di/`, `utils/credentialvault/di/` | Each feature's Metro modules, next to the code they provide |
| `app/importfilesource/di/` | Platform factories for import file sources (not Metro — the entry points call these directly) |
| `app/ui/core/` | Compose UI shell: app, navigation, setup wizard (JVM/Android only) |
| `app/ui/{foundation,components}/` | Platform UI helpers; shared widgets and dialogs (pickers, `SearchableDropdown`, account and person editors) that every screen uses |
| `app/ui/components/{rules,imports,pdf}/` | What only some screens share, each its own module so the other screens never compile against it: `rules` the rule editors (`StrategyRulesEditor`, `ConditionsEditor`, …) for the strategy editors; `imports` the import screens' staged-file lists, cards and re-import dialogs (it depends on `app/csvimporter`); `pdf` `PdfViewer` |
| `app/ui/{accounts,audit,categories,currencies,people,settings,transactions}/`, `app/ui/imports/{api,csv,importDirectory,payslips,reconciliation,timeline}/` | One module per feature screen |
| `tools/{strategy-catalog,crypto-dataset}/` | Build-time tools: catalog site renderer; crypto dataset builder |
| `tools/repo-scripts/` | The repository's scripts, in Kotlin: `repin` (what a version bump leaves stale, run by `bazel/renovate/repin.sh`), `dependency-snapshot` (GitHub's dependency graph from the lockfiles), `startup-bench` (the installed launchers' startup times), `accept-android-license` (records the Android SDK License, so Bazel downloads the SDK) and `check-tests` (no test of the old app gets lost on the way to v2). Run with `bazel run //tools/repo-scripts:repo-scripts-tool -- <script> <args>` |
| `test/app/db/read/`, `test/app/db/write/` | SQLDelight queries only tests need (row counts, audit history, schema introspection; fixture writes): `testReads`/`testWrites` on `MoneyManagerDatabaseWrapper`. Kept apart from `app/db/{read,write}` so production code can't reach them |
| `test/{app/db,app/ui,app/remotestorage,utils/credentialvault}/` | Test fixtures only (see **Testing**); `app/remotestorage` is the in-memory cloud store (`InMemoryStorageProvider`, `SingleProviderFactory`) |
| `app/main/jvm/` | JVM Desktop entry point |
| `app/main/web/` | Browser entry point (wasmJs and js) and `:dist`, the site: a loader that picks wasmJs where the browser has WasmGC, else js, with the database worker and npm packages beside it (see `bazel/README.md`, "Browser"), published by Pages at `<pages-url>/app/`. No import folders; the API screens show `LocalApiDownloadNotice` (most providers refuse requests from a web page, CORS), so downloads are for the desktop app and `mm` |
| `app/main/android/` | Android entry point |
| `app/main/cli/` | `mm`, the command-line client (Clikt): native executables for every native target, plus a JVM build the desktop installer starts as `mm-jvm` on its bundled runtime — see **CLI** |
| `app/main/android-smoketest/` | Self-instrumenting UiAutomator smoke test of the R8-minified release APK (`bazel test //app/main/android-smoketest:smoketest_test`, on a device) |

### Domain Entities

- **Account**: Financial accounts (checking, savings, credit card, cash, investment)
- **Category**: Transaction categories with parent/child hierarchy
- **Transaction**: Income, expense, and transfer records

## Money and Currency Handling

**BigDecimal-Only Policy**:
- **NEVER** use `Double` or `Float` for monetary calculations or parsing
- **ALWAYS** use `BigDecimal` for decimal parsing and arithmetic
- Use `BigDecimal(String)` constructor for perfect precision

**Storage**: Amounts stored as `INTEGER` in database (value × scale_factor). **Every** asset — crypto
*and* currency — is created at scale factor 1e18, not at the currency's ISO 4217 decimal-place count;
`CurrencyScaleFactors` (in `app/model/core`) documents why. Assuming 100 is how you get spurious
"Rounding necessary" failures, so `Currency.scaleFactor` has no default — always pass it explicitly.

**The asset list**: currencies are assets, so the catalog publishes them and the crypto coins as one `StrategyKind.ASSET_LIST`
artifact, "Assets and aliases" (`AssetListExport`, built by `assetListExport` in `tools/strategy-catalog`), which the catalog's
Assets chip and "Install all" bring. The app bundles no currency: a new database holds none (strategies name a currency by its
ISO code) until the list is installed. Its CURRENCY entries are every ISO 4217 currency of the Pages build's JDK, with each code's
ISO minor unit (`fractionDigits`, stored in `currency.fraction_digits`, which native and the browser format with) and the other
names statements write it as (curated in `IsoCurrencyTable`: `POUND STERLING`). Its CRYPTO entries are the bundled `coins.tsv`'s
coins (a coin sharing an ISO code is left out); a row whose third column names another code is an alias of it, a coin or a
currency (Kraken's `ZUSD`). Installing only adds missing assets and never renames or deletes; what it adds is SYSTEM-created
and its aliases are published by it (`AliasPublisher.ASSET_LIST`), and only those are the local copy the catalog compares, so
user-created assets, imported coins and a person's own aliases don't show up as a change. Test databases seed GBP, USD and EUR
as SYSTEM-created (`testCurrencies`, `test/app/db`).

**A database's own assets and aliases**: an import creates each crypto code it meets that the database lacks, named from
`coins.tsv`. A person edits aliases on the Assets screen, which also exports and imports `assets.json` (`StrategyKind.ASSETS`, `AssetExportService`): a
database's own assets and aliases, personal like the global mappings, so strategy sync carries it and the catalog refuses it.
An alias joins what is imported from then on: re-import to move what's booked. A trade whose two sides resolve to one asset
fails its import, as a trade needs two assets; a CSV row naming two codes an alias joined, for different amounts, is a row error for the same reason.

**People and aliases**: a person has aliases (`person_alias`, keyed by `personNameKey`, so a name belongs to one person). Merging person A into B (`ImportBatch.personMerges`, `PersonWriteRepository.mergePeople`) moves A's account ownerships, attributes and aliases to B, gives B A's name as an alias, and deletes A; `person_merge*` records exactly what moved so `personUnmerges` undoes it. `PersonResolver` and `getAccountOwnerNames` (so `isOwnHolder`) consult aliases, so a merged-away name never recreates a duplicate.

**Locations**: likewise none are bundled. A database's locations (`holiday_calendar` table) are installed from the
catalog (its Locations chip), and Settings → Locations and holiday calendars edits them. Tests use
`TestHolidayCalendars` (`test/app/model/calendar`). The database has a default location (`settings.default_location`,
like the default currency, chosen in the setup wizard from the device's country) that an account overrides with its
`location` attribute (the account editor's picker). A location naming no calendar fails a business-day import with a
clear error rather than guessing. The catalog publishes each Strata location as a `StrategyKind.HOLIDAY_CALENDAR` artifact
(`<code>.calendar.json`, rendered from Strata at publish time), and the strategy library syncs a database's locations
like its strategies: installing one replaces that location's copy, keyed by code.

**Key Classes**:
- `Money`: Value class storing amount as `Long` with associated `Currency`
- `Money.fromDisplayValue(BigDecimal, Currency)`: Create from user input
- `Money.toDisplayValue()`: Convert to BigDecimal for display

## Database

**SQLDelight** schema files: `app/db/schema/src/commonMain/sqldelight/com/moneymanager/database/sql/`

**Async queries**: the queries are generated with `generateAsync`, because the browser's worker driver can't block, so
every query and transaction suspends on every platform. Read with `awaitAsList`/`awaitAsOne`/`awaitAsOneOrNull`
(`app.cash.sqldelight.async.coroutines`), never `executeAs*`, which compiles but throws on an async result. A sync driver (Android's `AndroidSqliteDriver`)
takes `Schema.synchronous()`. **Never `withContext` inside a `transaction {}`**: the JVM and native drivers keep the
open transaction per thread, so a body that hops threads runs on another connection, outside it
(`SuspendingTransactionTest`).

**No raw SQL, avoid it at all costs**: reach for `RawSql` only when SQLDelight can't express the statement, and never for convenience (a test fixture write, a `last_insert_rowid()`, a one-off lookup are all `.sq` queries: `testWrites`/`testReads` for the ones only tests need). Every query is a SQLDelight `.sq` query. The only hand-written SQL runs through `RawSql`
(`app/db/rawsql`, visible to `app/db/core`, `app/db/write` and `app/query` only), and only for what SQLDelight can't
express: `mm sql`'s user-supplied SQL (`runReadOnlySql`), the per-import CSV staging tables (`CsvTableManager`: their
name and column count are chosen at runtime), `VACUUM INTO ?`, the driver's connection PRAGMAs and the size breakdown's
`dbstat`. SQL that only tests need lives in `test/app/db/read` and `test/app/db/write` (`testReads`/`testWrites` on the
wrapper), whose targets only tests can depend on.

**BETA — no DB versioning yet**: The app is in BETA and database versioning/migrations are not
implemented (tracked in [issue #426](https://github.com/NikolayMetchev/money-manager/issues/426)).
Until that lands, **do not make backward-compatible DB changes or write migration code**. The
database is recreated from scratch on schema changes (seeding runs only on fresh-database creation),
so existing local databases are expected to be deleted/recreated rather than migrated.

**Important**: Store booleans as INTEGER (0/1). Don't use `AS Boolean` in .sq files.

**Nullable columns are a code smell**: don't add one. A column that only some rows have a value for means those rows
are a different kind of thing. Put the value in its own table keyed by the row it describes, with every column
`NOT NULL`, so a row exists exactly when the value does and readers join to it.

**Drivers**: desktop JVM and native share `FileDatabaseManager` (`app/db/core`); only the driver differs
(`CachingJdbcSqliteDriver` over sqlite-jdbc; SQLDelight's native driver over `utils/sqlite3`). Android keeps
`AndroidDatabaseManager`. **Create-vs-open is decided by whether the file exists, never by `user_version`**:
the desktop app never set it, so every database it created reads as version 0, and SQLiter would take that as
"create the schema" (the native manager passes `NO_VERSION_CHECK`). A database file moves freely between the
desktop app and the CLI. The one runtime top-up: a database created before a `platform` row existed gains it on
that platform's first device write (`insertOrIgnorePlatform`). Every manager that creates its own schema does it
through `createSchema` (`DatabaseBootstrap.kt`), and a failed creation deletes the file.

**The browser** (`WebDatabaseManager`, `app/db/core` `webMain`) keeps its databases as files in OPFS, in a worker
(`utils/sqlite3/worker`) running sqlite-wasm's `opfs-sahpool` VFS (no WAL; a Web Lock keeps it to one tab). `WebSqliteDriver`
sends each statement over a `SqliteChannel` and is our own, not SQLDelight's web-worker-driver: that one binds a
`Long` as a JavaScript number, which rounds a 1e18-scale amount. 64-bit integers cross as decimal text both ways. The
worker has one connection per database, so writes take turns on a mutex (a transaction holds it throughout) and reads
never wait, seeing uncommitted rows. The browser targets' tests run the worker's own handler in-process over memory
(`MemorySqliteChannel`, `test/utils/sqlite3`).

**Mappie** generates type-safe mappers from database entities to domain models. Annotate mapper interfaces with `@Mapper`.

## Database Writes (the ImportEngine is the sole writer)

**Every database mutation goes through the `ImportEngine`.** The UI, importers, services, and DI
bootstrap never call a `*WriteRepository` directly. A caller builds an `ImportBatch` declaratively
(transfers + account/person/category/currency intents, CSV/API strategy + mapping + CSV staging +
API-session mutations, attribute-type names to resolve, settings) and calls `importEngine.import(batch)`,
reading generated ids back from `ImportResult`. Convenience `ImportEngine.*` extensions
(in `app/importengineapi`) wrap the common
one-item cases — `createCurrency`, `deleteCsvStrategy`, `createCsvImport`, `getOrCreateAttributeType`,
`setDefaultCurrency`, `insertApiRequest`, …

**Why:** one write seam means one `EditGate`, so writes can be blocked centrally when a cloud-backed
database is locked, and provenance/audit recording lives in a single place.

**Read vs write interfaces:** repositories come in `*ReadRepository` + `*WriteRepository` pairs (write
extends read). **Only `ImportEngineImpl` (`app/importer`) is injected with write repositories.** The UI
gets a fully read-only `AppServices` (every field a `*ReadRepository`) plus the prebuilt `ImportEngine`.
Both are built in `app/db/di` (`DatabaseComponent.toAppServices`, `DatabaseComponent.createImportEngine(editGate)`),
and `DatabaseSessions` (`app/session`) wires them up for every front end. In Compose,
reach it through `LocalImportEngine.current`.

The interfaces live in two modules — `app/model/repository/read` and `app/model/repository/write` — so a
module that only reads never even has the write interfaces on its compile classpath.

**Enforced by the build:** `app/model/repository/write` is visible only to the modules that define, implement or
inject the write repositories (`# gazelle:kmp_visibility` in its BUILD file): `app/db/core` + `app/db/write` (impls),
`app/di/core` + `app/db/di` (wiring), `app/importer` (the engine) and `test/app/db` (fixtures), so any other module
that depends on it fails analysis. Within `app/importer`, `kmp_forbid_reference` keeps `*WriteRepository` to
`ImportEngineImpl.kt` and the phases it delegates to (the files its BUILD file's `# gazelle:kmp_allow_reference` lines name):
the collaborators above and its match and materialize steps (`MatchSync.kt`, `ObservationMaterialization.kt`). A new
phase that takes a write repository adds its file there.

**The one exception:** `openDatabaseComponent` (`app/db/di`) records this device with `DeviceWriteRepositoryImpl`
before it builds the graph, and passes the `DeviceId` to `DatabaseComponent.Factory.create`. Every write-repo impl,
and so the engine, needs the `DeviceId`, so it can't come from the engine. Build a `DatabaseComponent` through
`openDatabaseComponent`, never `DatabaseComponent.create`.

**How to apply:** to add a write (new field, entity, or config), extend `ImportBatch`/`ImportResult`
and the engine phase that owns that kind of write (a new phase only for a new kind), add a helper if useful, and call it — never inject a `*WriteRepository` outside
the engine.

## Remote Storage (Cloud-backed databases)

A database can optionally be backed by remote storage (currently **Google Drive**). SQLite can't run
against a remote file, so a "cloud-backed database" is a **local working copy hydrated from the cloud on
open and pushed back on close** (plus an explicit "Sync now"). Before upload the DB is **shrunk**
(materialized views truncated, the `transfer_attribute` secondary indexes dropped, + VACUUM via the snapshot path; hydrating rebuilds both in `fullRefreshMaterializedViews`), **compressed and encrypted**; opening
re-hydrates it (decrypt → inflate → write local `.db` → rebuild materialized views).

**Layering — keep these separate (do not collapse them):**
- `utils/archive` — `ArchiveCodec.pack/unpack`: Deflate → PBKDF2-SHA256 → AES-GCM. Pure `commonMain`,
  backend-agnostic. Wrong password / tampering surfaces as `ArchiveDecryptionException`.
- `app/remotestorage/core` — generic `RemoteStorageProvider` (a *dumb* file store:
  `upload`/`download`/`list`/`delete`) + `RemoteStorageProviderFactory`. **DB-free and crypto-free** on
  purpose, so backends stay reusable and testable. Don't add DB/encryption methods here.
- `utils/googledrive` — Drive REST v3 over the shared **Ktor** client, all in `commonMain`
  (runs on JVM, Android, native **and** the browser; the Google Java SDK is JVM-only and not used). Sign-in is a
  `GoogleAccessTokenSource`: on desktop and in the CLI the installed-app loopback flow
  (`utils/googledrive/loopback`), with the redirect received on raw `ktor-network` sockets; on Android
  Google Identity Services; in the browser GIS's token model (`BrowserGoogleAccessTokenSource`, `webMain`): a popup
  grants an access token for the build's "Web application" client (`GOOGLE_OAUTH_WEB_CLIENT_ID`), held in memory
  only, with no refresh token, so the vault keeps nothing and a build without the client offers no Drive. The only platform-specific piece of the loopback flow is `BrowserLauncher`: `SystemBrowserLauncher` (`utils/browser`: JVM and native)
  or `PrintUrlBrowserLauncher` for headless/SSH use.
- `app/remotestorage/sync` — composes `DatabaseManager` + `ArchiveCodec` + a provider:
  `RemoteDatabaseSyncService` (the pipeline) and `RemoteDatabaseController` (session-scoped facade that
  reconstructs the provider via the factory and holds the in-memory password). `RemoteDatabaseController`
  is the single DI entry point exposed by `AppComponent`.

**Bring-your-own credentials**: the app ships **no** Google secrets. Each user supplies their own OAuth
client (Desktop type) via the in-app wizard; least-privilege `drive.file` scope. The refresh token (and granted
scopes) live in the credential vault keyed by OAuth client id (see **Credentials**); access tokens are
cached in memory only. Connection scope is **per database** — each binding stores its own OAuth client, so
different databases can use different Google accounts.

## Credentials (the vault file)

Secrets never live in the database, so wiping or recreating a database doesn't cost the user their tokens.
`utils/credentialvault` keeps them in one **encrypted, password-protected file** — `ArchiveCodec` again,
no new crypto — defaulting to `money-manager.credentials` next to the database (a user-chosen location
is remembered per database in `LocalSettings`). It holds API tokens / api secrets / SCA signing keys and
Google refresh tokens.

- **The password is never stored** — not in the DB, `LocalSettings` or logs; only in memory while unlocked.
- **Lazy unlock**: code that needs a secret calls `CredentialVault.requireUnlocked(reason)`, which raises an
  `UnlockRequest`; `CredentialVaultPromptHost` (mounted once by `AppStartupHost`) asks for the password, or
  where to create the file and with what password. Cancelling throws `CredentialVaultLockedException`.
  In Compose, reach the vault through `LocalCredentialVault.current`.
- **API credentials are keyed by strategy name**, not id: catalog installs give a strategy a fresh random id
  in every database. `api_credential` is just a secret-free connection row (id, strategy) that sessions
  hang off; `ImportEngine.ensureApiCredentials` creates it idempotently, and the API screens create rows for
  any installed strategy with vault secrets, which is how a recreated database reconnects.
- The vault is `AppScope` and re-bound (`bindToDatabase`) on every database switch, which locks it if the
  file changes. In the browser the vault's bytes live in `localStorage` (`LocalStorageVaultStorage`), one vault for
  every database, as its databases all share one store. Tests use `unlockedCredentialVault()` from
  `test/utils/credentialvault`.
- **Opt-in cloud backup**: `CredentialSyncController` (`app/remotestorage/sync`) uploads the vault file's
  already-encrypted bytes, as is, to Drive `Money Manager/Credentials/<vault file name>`. It runs on its
  own connection, like the strategy library. Sync is two-way against a per-vault-path baseline: the side
  that changed wins. When both sides changed, or a new device finds an existing backup, the two are merged
  with `CredentialBundle.mergedWith`: the newer API credential wins and the local Google account wins. A
  backup under another password needs that password once, and the local vault then adopts it
  (`CredentialVault.applyRemote`). `CredentialBackupSyncHost` syncs on unlock and after every change, and it
  never prompts.

## Import Strategies (CSV and API)

CSV and API strategies are built from the same small vocabularies. Extend these rather than adding
parallel ones (see **Design Principle**).

**Every per-record decision is a rule.** A strategy carries one ordered list of `StrategyRule`s, "if
`conditions` then `actions`" (`app/model/rules`), and the one `RuleEngine` runs it over each record: a CSV/QIF
row (`CsvStrategyConfig.rules`), an API transaction or ledger item (`ApiTransactionMappings.rules`), an API trade
or order (`ApiTradeMappings.rules`) or an API account item (`ApiAccountMappings.rules`). The bank-feed and
exchange pipelines read the same `RuleOutcome`, so an action means the same thing everywhere.

- Rules run in list order, and every rule whose conditions all hold applies its actions in order.
- An action either **rewrites the record** (`SwapValues`, `SetValue`), and later rules see the new value, or
  **claims an outcome slot**. A single-valued slot keeps the **first claim** (direction, exclusion, external id,
  trade side, conduit, …). A list slot collects every claim in order (account candidates, attributes, fees,
  legs).
- `Skip` drops the record and stops evaluation.
- Rule lists are first-match ordered: never sort them on export.

| Action | Does | Replaced |
|---|---|---|
| `SwapValues`, `SetValue` | rewrite the record. `SetValue` may name a column the file lacks (`CsvStrategyConfig.ruleColumns`): the mappings and the funding match then read it, so one strategy can cover exports that keep a value under different columns (`SetValue("Date", Read("Created Date", "Date (YYYY-MM-DD as UTC)"))`) | row preprocessing / column swaps, fixed base/quote assets |
| `Flip` | swaps the resolved source and target | `flipSourceAndTarget` |
| `SetDirection` | money in or out of the record's own account | `Direction` (amount sign / field / always outgoing), API `direction` |
| `Skip` | the record isn't imported | item filters (negated conditions), status filters |
| `Exclude` | imported, excluded from balances, with a reason | `declinedWhen`, `excluded` attribute mappings, Koinly's deleted rows |
| `Account(side, AccountNaming)` | an account candidate for SOURCE/TARGET/COUNTERPARTY/OWN; the first that names something wins | `AccountRulesMapping`/`AccountRule`, built-in counterparties, alias maps, `counterpartyAccountName`, merchant/counterparty name fields, API account-name rules |
| `ExternalId` | the record's stable id (a `{path}` template joins several fields) | `idExtraction`, `compositeIdFields` |
| `CounterpartyIsPerson`, `IgnoreCounterpartyId` | how the counterparty is identified | personal-beneficiary values, ephemeral id prefixes |
| `Attribute` | tags the record (`uniqueIdentifier` identifies it across imports) | `AttributeColumnMapping`, `customFields`/`uniqueIdentifierFields` |
| `Fee`, `Foreign` | a `FeeRule` / `ForeignAmount` the record reports; a fee is charged to the record's own account (on a CSV row, the `SOURCE` account before any flip, so a strategy whose deposits name the wallet as `TARGET` won't charge it) and paid into that account's fee account: the one whose `fee-account-for` attribute (-12) names it, else a new "<account> Fees" (only the tag finds it; an untagged namesake is just another account) (`AccountMatchKey.FeeAccountOf`, which hand-booked fees use too). A record whose `Fee` is included in its amount and is all of it is itself a fee, booked into the same account (Binance's and Bybit's fee rows, Santander's account fees): nothing names a fee account, and a renamed one keeps its tag. An account has at most one fee account (a unique index on the tag); merging two accounts merges their fee accounts too, or hands the survivor the other's, and undoing the merge undoes both | per-pipeline fee fields and their conditions, foreign-amount placement |
| `ThroughConduit` | the row `funder → payee` becomes `funder → conduit → payee` (Curve's own export) | `StrategyConduit` |
| `TradeSide` | a trade or order buys or sells its base asset | `sideField`/`buyValues`/`fixedSideBuy` |
| `Leg(group, role)` | the row is a debit/credit/by-sign leg of the named `LegGroupRule` | `legWhen`, `LegSide` |
| `LedgerTradeLeg` | a ledger row feeds `ApiLedgerTrades` instead of booking a transfer | Kraken/Coinbase `excludeWhen` |
| `ManualEntry(name, description, relationshipType, excludedFromBalances, counterparty)` | the record needs an amount only a person has (Wise's interest on an accrual charge, a Binance withdrawal whose fee is included): it is tagged with the `manual-entry` attribute, and Manual Entries asks for the amount and books a `Source.Manual` transfer linked to it by a `relationshipType` relationship (the record is the primary, so it stops being pending). A `fee` entry books into the record's own account's fee account (the one `Fee` charges go to); any other reverses the record. A `counterparty` names the account that takes the place of that fee account or of the record's other end (Wise's interest, implied by its assets fee, comes from `Wise Interest`, not the fee account). `excludedFromBalances` books the entry excluded, because the record's own amount already contains it. A record carries only the name, so every rule (in any strategy) asking for one name and relationship type is one entry (`manualEntryDefinitions`): Manual Entries lists their records once, and while those rules disagree it shows the difference and takes no amounts | `CompanionTransactionRule` |
| `Capture(path, pattern, target)` | a PDF line's named regex groups become columns; the line starts a row (`NEW_ROW`), continues it (`ROW`) or holds a value for every row (`DOCUMENT`). Every rule whose capture matches applies, in rule order, so one line can start several rows (a payslip's earning and deduction side by side), each carrying its own rule's `SetValue`s | — |
| `Balance(amount, currency, at)` | the balance the record's own account holds once it has happened, signed (`currency` defaults to the record's own; `at` is when the statement's running balance counts the record, read in the record's own timestamp format, else the record's time: Revolut's balance runs by `Completed Date`). Stored in `reported_balance` against the record (`ReportedBalanceWriter`), with the record's row or API item as its source, so it goes with the record whatever the record books, a re-import revises or deletes it, and an account merge moves it. CSV rows, the API bank feed, and an exchange's transfer and ledger items (its one account's balance, ledger trade legs included: Kraken's Ledgers `balance`, spot rows only, as an Earn sub-holding's row reports that sub-holding alone) | a column read only for ids or identification (Revolut's `Balance`) |

`ConditionOp` has `POSITIVE`/`NEGATIVE` for amount signs, plus `EXISTS`/`MISSING` for paths. Built-ins write
rules through small shorthands (`RuleShorthand.kt` in `app/strategies`: `onlyWhen`, `directionFromSign`,
`compositeId`, `tradeSideFrom`, …), which build plain rule data that the editor can change like any other.

What isn't a per-record decision stays structural config:

| Concept | Type | Replaced |
|---|---|---|
| "Does this row/item match?" | `Condition`, evaluated by one `RuleEvaluator` over CSV rows and JSON items (rule conditions, strategy selection, content-match rules) | row conditions, predicates, item filters |
| Reconcile windows | `SettlementWindow`: `Elapsed(seconds)` or `BusinessDays(days)`, counted on the combined calendars of every account on both records (the `location` account attribute, -11, else the database's default location, else weekends only). Every reconcile window, CSV (`crossSourceReconcileWindow`, `placeholderReconcileWindow`) and API (`reconcileWindows`, the internal-transfer `window`), edited by one `SettlementWindowEditor`. Trade-side windows (`TradeDedupePolicy.Fuzzy`, the conversion reconcilers, `LegGroupRule.reconcileWindowSeconds`) stay clock time: exchanges stamp trades to the second | `crossSourceReconcileWindowSeconds`, the hard-coded 5-minute and 3-day API windows, the placeholder window borrowed from `dateTolerance` |
| "Compute a value" | `ValueExpr`: ordered fallback columns/paths, extraction | per-field fallback/extraction settings |
| Asset tickers | `AssetCodeRules`: a strategy's suffix handling. Aliases belong to the asset, not the strategy: `asset_alias` rows edited on the Assets screen (`LUNC` → `LUNA`), then `coins.tsv`'s third column for a code no asset has. `resolveAssetCode` is the one lookup, for CSV and API alike, and a database alias wins even over an asset of that code; a code nothing knows is then read as an asset's name, or the longest leading run of its words that is one (Barclaycard's `EURO FRANCE` → EUR), unless the crypto catalog knows it as a ticker | separate CSV and API alias/suffix settings, each strategy's alias list |
| Multi-row grouping | `LegGroupRule` (name, key, window) with `Trade`, `ThroughAccount` or `Linked` assembly; a `Trade` with `acrossFiles` pairs its legs with those of the other staged files that have the same columns (Revolut keeps each currency in its own statement): the file applied first books the trade, the other dedupes onto it, and a leg with no partner staged yet is held back rather than booked; with `unpairedAsset` set, such a leg instead books a placeholder trade against that asset, tagged `manual-entry` (Manual Entries lists it for a person to name the currency and amount, and the real trade excludes it once its other side is staged); Manual Entries also offers the matching trade of a reconciliation source (same instant, same known leg) as the other side, and taking it books the trade, stores the reconciliation match and links the wallet; a Withdrawal fee entry is likewise offered the fee a source charged on the same movement (its net transfer plus its fee transfer equal the withdrawal exactly), booked and matched the same way; these suggestions are found once and kept in memory (`ManualEntrySuggestionCache`, redone only when the pending entries or the database change, like `ReconciliationCache`), name the source and wallet they come from, show a progress bar while they are being found, and link to the source's file row and to the Reconciliation tab (a navigation step of its own, so Back returns to Manual Entries), which finds the movement (`ReconciliationFocus`), opens its tree, scrolls it to the middle and marks it, as the CSV screen does for its row; a suggestion needs the source's wallet to be the account (linked, or named for it), and a fee already matched is not offered again; rows join it through `Leg` actions (no accounts + `fundingWhen` = link two rows as one pass-through, e.g. PayPal's card deposit → payment; `Linked` = every row of a key (the `Member` leg side) gets a relationship to the group's one anchor row, for a source whose rows name their parent, e.g. Koinly's `Parent ID`. `ThroughAccount`'s linking-only mode pairs two rows and `Linked` fans many onto one: kept apart because merging them would change PayPal's outcomes) | `ConversionConfig`, `TradeGroupConfig` |
| API fetching | One pipeline: `ApiAccountsSource` (`Downloaded`/`Single`) × `ApiDateWindowing` × `ApiPaging` (single/offset/before-cursor/forward-id/token), walked by one `PageWalker` | separate bank vs exchange paths and three hand-written pagination loops |
| API ledger trades | `ApiLedgerTrades` (which rows join one is `LedgerTradeLeg`) | `reconcileTradeAmounts*`, `unpairedTradeLeg*` |
| Transfer reconciliation | Decided over stored observations, never at import time: `MatchSync` (`app/importer`) runs the `ShapeMatcher` (records that disagree on shape: a conduit's statement, gross vs itemised, a split conduit movement, a fee row) and then the `ObservationMatcher`'s ordered `CrossSourceRules` (approximate twin, same accounts, bridge, unidentified counterparty, placeholder twin, other side), so either import order reaches the same result. A sync matches only what changed since the last one could affect (#1712): triggers mark changed observations and transactions (`MatchPending.sq`), and `ScopeClosure` follows every relation the match reads (candidate pairs, potential shape matches, shared transactions, owners, pins, stored links) until it stops growing, giving the whole-database answer for that closure; a changed matching configuration (strategies, calendars, shadow accounts), a container whose own accounts moved, or a closure past half the database matches more or everything. Tests run every sync against a whole-database one too (`MatchSyncCheck.COMPARE_WITH_WHOLE`, set by `DbTest` and the re-import oracle). Twins become one transaction with several observations (the named end wins the merge); a shape-changing match is an `ExclusionLink`, a `reconciled` relationship `Source.Reconciler` owns, whose primary is excluded and whose related ends can mark legs the conduit statement supersedes. An import only records what its own source says (`ImportDeduper` is left with same-source dedupe) | nine cross-source classifiers, `ImportDeduper.reconcile()` |

**Two exports of one account** (Wise's transaction history and its balance statement) are two strategies that write one
unique-identifier attribute type (`wise-id`), rewritten by a `SetValue` rule where they spell an id differently. A row never
updates a transfer only another CSV strategy recorded: with the same amount it is a duplicate (`UniqueKeyRule` pairs ids across
strategies that also agree on the asset and an account), and with a different one it is booked and left to the
`ShapeMatcher` (gross vs itemised, whatever each export calls the counterparty).
A CSV payee's account identifier (the statement's `Payee Account Number`, an IBAN) is an `AccountNaming.identifiedBy`: the
account holding it as its `account-external-id` takes the row whatever the payee is called, and otherwise the row's new
account is created holding it (`AccountMatchKey.ByExternalId`, as the API importers create counterparties), so merging that
account carries the identifier to the survivor. An API feed's counterparty naming takes one the same way, ahead of the
provider's own ids: Monzo names a payer abroad by the IBAN in `counterparty.account_number`, so euros from Wise land on the
account holding Wise's IBAN. A merge (or unmerge) of accounts or people re-runs matching (`ImportBatch.manualEdits`), so the
two records of a movement a merge puts on the same accounts become one transaction at once.

**SQLite reconciliation files** are stored verbatim in `import_sqlite_file`. On desktop and Android, the file detail screen
lists the original tables and reads their rows from a read-only snapshot. A SQLite strategy supplies a SELECT in
`CsvStrategyConfig.sqliteQuery`. Its result feeds the ordinary mappings and rules, and its reconciliation source
scopes all postings to shadow accounts. Return a `source_rows` column containing a JSON array such as
`[{"schema":"main","table":"entries","key":{"id":"42"}}]`. Keys can be composite, and a joined transaction can
reference several raw rows. Audit links resolve these references against the stored snapshot. Use
`decimal_ratio(numerator || '/' || denominator)` to project integer units as decimal text at ledger precision.
`sqlite_json_quote(value)` quotes raw row keys on Android versions without SQLite JSON functions.
GnuCash and Money Manager define their schema-specific queries in the built-in strategy catalog.

**PDF statements** are CSV strategies with `CsvStrategyConfig.pdfLines` (`PdfLineConfig`): one more rule list, run over
the statement's text lines (`text`, `page`, `line`) by the same `RuleEngine`, whose `Capture` rules `PdfRowAssembler`
(`app/csvimporter`) turns into the rows everything else reads. A PDF import is a CSV import whose original bytes and
extracted lines are kept (`pdf_import_blob`, `pdf_import_line`; `pdf_import_typed` marks lines typed by hand) (the import detail screen shows them as its PDF and Text tabs), restaged whenever the line rules change. The strategy
editor, opened on a PDF import, runs the line rules over its stored lines as they're edited (`PdfLinesPreviewer`),
and the rows they assemble are the columns and sample rows its other tabs read. Statements
without a year on each row use `DateTimeParsingMapping.yearFrom` (`ReferenceDate`): the latest date on or before a
reference column (the statement date). A unique-id export's placeholder (a card statement's "PAYMENT RECEIVED")
reconciles against the paying bank's record, in either order, as on `FuzzyAllFields`. The built-in American Express
(PDF) strategy is all configuration.

**Payslips** are PDF strategies too (the built-in UK Payslips, `UkPayslipStrategies`, all configuration). Each
employment (employer + employee number) books through its own `Payroll: <employer> #<employee number>` account, which nets to zero: the
employer pays the gross into it, and it pays each deduction out (HMRC, a pension, a loan) and the net to a placeholder,
which reconciles with the bank's record of the salary (`OtherSideRule`), in either order, so that record becomes
`Payroll -> bank`. Every payslip row carries the `payslip` (the employment), `payslip-line` (`PayslipLine`: gross,
earning, deduction, net) and `payslip-period` (`Week 12`, `Month 8`) attributes, so the Payslips tab reads any payslip
strategy. Expenses paid back with the salary (`General Expenses`) are `reimbursement` lines: in the breakdown like earnings, but left out
of the gross pay to date (`Payslip.pay`). Earnings are a **breakdown** of the gross pay: relationship type 7 (`BREAKDOWN_RELATIONSHIP_TYPE_ID`), each
item the PRIMARY of a link to its whole (a `Linked` `LegGroupRule`), and every item `Exclude`d, so it is shown but
never counted. A salary sacrifice into a pension (`SS-<provider>`, `Salary Exchange - <provider>`) stays an item but is counted:
it is booked from the employer into `<provider> Pension`, its own account, so the bank's record of the net pay still pairs. The transactions list badges a whole "Breakdown (N)", which opens its items under its row (`breakdownItems`), and each item "Part of" (`account_row_source`). The
same relationship is meant for a grocery receipt's items under its bill.

**One editor:** `StrategyRulesEditor` (`app/ui/components/rules`) edits every rule list: an ordered list of rule cards,
each with `ConditionsEditor` as "If" and its actions as "Then". A complete rule shows collapsed as its one-line `summary()` (`RuleSummary.kt`) until opened; one
that lacks an input or has no actions stays open. Its `RuleContext` (`CSV_ROW`, `API_TRANSACTION`,
`API_TRADE`, `API_ACCOUNT`) limits the add-menu to the actions that context reads. Both strategy editors keep every
rule list on one Rules tab, and their other tabs hold only field mappings: the CSV/QIF editor's has its one list, the
API editor's a section per list (`ApiStrategyConfig.ruleLists()`: downloaded accounts, the bank feed, then each data
endpoint, numbered as the Endpoints tab numbers them).

**Pass-through chains and conduit statements:** when a conduit's own export (PayPal) records money arriving
from or leaving to an unidentified card (a placeholder leg) and that matches a pass-through chain's leg into
the conduit, the `ShapeMatcher` (`ShapeReason.CONDUIT_STATEMENT`) excludes the placeholder and the chain's legs *beyond*
the conduit, because the conduit's statement names the real payee and currency. It also pairs one placeholder with
2–4 chain movements to the same merchant that sum to it (`SPLIT_CONDUIT`: Uber authorises £21.58, tops up £0.27; PayPal
records £21.85). Curve's export has no deposit rows, so each row is its own chain (a `ThroughConduit` rule), funded by a
per-card placeholder (`Curve card 7721`) that matches the card's movement into Curve the same way. The match is recomputed
from the stored observations on every sync, so both import orders reach the same result, and the conduit's onward legs stay
counted and supersede the card chain's guessed ones: a conduit always nets to zero.

**Two records of one transfer with no account in common:** a broker's `Freetrade Top Ups -> Freetrade ISA` and a bank's
`Monzo -> Freetrade Limited`. When no other rule pairs them, the matcher's `OtherSideRule` (`app/observationmatcher`, ranked
last) pairs them on asset, amount and time alone, inside the placeholder window (business days included), and the nearest
record wins. One side must be a placeholder (the observation's placeholder end: the `unidentified-counterparty` tag, whose
value says which end it is, or the end an exchange's generic funding account holds). The two are one transaction, real end
to real end, so either import order books `Monzo -> ISA`. Pass-through chain legs are never candidates, nor is a record
touching an account the other's source books, nor a movement two sources already record end to end. The named record must
hold its own account where the placeholder stands in (`ObservationFacts.ownEnd`, from its statement account): a bank line
`Santander -> Marcus` is never PayPal's withdrawal to an unknown bank, whatever the amounts and times say. Every import records
each transfer's statement account (`ImportTransfer.statementAccount`, stored in `entity_source_statement_account`; a merge
moves it to the survivor and `account_merge_statement_source` lets the unmerge move it back), and a record with none is
never a candidate.

A person-named counterparty (an `Account` naming with `person`) who owns the row's own account is a placeholder too: a statement
saying only "FROM <the holder>" moved money between two of the holder's accounts without saying which
(`StatementAccounts.isOwnHolder`, from `AccountReadRepository.getAccountOwnerNames`). So a Santander receipt "FROM <holder>",
on the holder's own account, reconciles against Marcus's "Withdrawal to <number>". A persisted mapping of the name still wins.

**Still separate, on purpose:** `TradeReconciler`, `ConversionTradeReconciler` and `ConversionGroupReconciler`
use genuinely different assignment rules, and `app/reconciliation`'s `LegMatcher` is a read-only report.
Merging any of them would change built-in outcomes.

**The file name is a column:** rules read `FILE_NAME_COLUMN` (`(file name)`) like any other, on every row of every staged file, for what only the name says. Freetrade's ISA and GIA exports have one set of columns, so one strategy picks the account with a `SetValue` per account type. `fileNamePattern` still selects the strategy.

**One strategy covers every version of an export:** `CsvStrategyConfig.optionalColumns` lists columns a later export
added. A file matches when it has every identification column and no column outside identification + optional
(`CsvImportStrategy.matchesColumns`), so an old and a new export select the same strategy rather than a copy of it. A
rule reads an optional column with `Condition(column, EXISTS)`; any other read of one a file lacks is blank, and the
editor keeps optional columns (and description fallbacks naming them) when saved against a file without them. Koinly's
`Parent ID`/`Method Name` are the example.

**Strategy configs aren't versioned either:** like the database, they carry no version and have no
migrations. A reshaped config simply stops decoding its old fields (`ignoreUnknownKeys`), so a database,
Drive library or catalog install from before the change is reinstalled rather than upgraded.

**Changing the engine:** the contract is that every built-in strategy imports exactly as before. Don't edit
an expected test result to make a refactor pass; report the divergence instead. Built-in configs don't
re-sync into databases that already installed them. Export lists must serialize in a canonical order, or
Drive strategy sync sees false conflicts, but never sort first-match-wins rule lists.

## Reconciliation Sources (Koinly, Accointing, …)

A CSV strategy with a `ReconciliationConfig(sourceName, linkableAccountPrefix)` is a **reconciliation
source** (built-ins: Koinly, Accointing). Its data never touches real accounts:

- Every account it resolves/creates is a **shadow account** tagged with the `reconciliation-source`
  account attribute (-9, value = source name). The mapper only sees that source's shadow accounts
  (`accountsVisibleTo`), and `ImportBatch.shadowSource` makes the engine match names only among them,
  tag what it creates, and reject a batch referencing any other account. Because real imports only load
  transfers on their own accounts for dedupe, shadow data is isolated in both directions — no exclusion
  attribute needed, trades included.
- Shadow **wallets** (names starting with `linkableAccountPrefix`) are linked to real accounts in
  `reconciliation_account_link` (many to many: wallets and real accounts joined by links form one link group, so Coinbase and Coinbase
  Pro can both be compared with the one Coinbase account),
  written via `ReconciliationLinkMutation`. The Reconciliation tab auto-links exact name matches and
  lists the rest as "needs attention" (link to an existing account or create one).
- `reconcile()` (`app/reconciliation`) matches legs per link group (`linkGroups`) on (asset, signed amount): exact
  second, then nearest within 24h, then summed per (group, asset, second) so a fee booked separately on
  one side still matches the other side's gross leg. Whatever is left is compared at the decimals both sides keep of that
  asset (the most any leg shows), nearest within 24h: a source stops short of the 18 places a real leg can hold, truncating some assets and
  rounding others, so the longer amount matches if cut or rounded to the shorter one. Below 4 places nothing is compared. A match a person makes is stored first: a
  `reconciliation-match` relationship (type 6, members of any transaction kind, written by `Source.Manual`), which
  `reconcile()` honours before computing anything (`LegMatch.matchId`), whatever its amounts and times. A transaction is in at most one match (a trigger enforces it, and `insertRelationship` merges an overlapping new match with the stored ones into one relationship), so a trade matched to two real rows is one relationship over all three. A transfer between two linked wallets is in the one relationship of both wallets' matches.
- The External Account Reconciliation screen has two tabs. **Unmatched**: near matches (**Accept** stores one),
  the source's rows Money Manager lacks (**Ignore** excludes them with the reason `"ignored in reconciliation"`,
  outside the source's owned set; **Select matching transactions…** picks real legs from around that time that no
  match claims, `pickerCandidates`; **Copy to Money Manager**, for a row the real accounts' own source never reported, books its trades and transfers on the real accounts as `Source.Reconciliation` (each wallet as its one linked account, a wallet's fee account as that account's fee account) and stores them as the row's match, `planCopy` and `copyToMoneyManager` in `app/reconciliation`. A copy is an observation of the source row's own record, in a `copy/<slot>` slot (`ImportBatch.reconciliationCopies`), so a re-import of the source updates it when the row changed, removes it when the row is gone or excluded (a hand edit on it is reported in `releasedOverrides`) and writes nothing when the row is unchanged; the source's own matching never reads it, but another source's record of the same movement joins it, the match's pin on the copy following it to that record's transaction), and real legs the source lacks (read-only). **Matched**: exact and stored
  matches (**Unmatch** deletes a stored one) and the ignored rows (**Un-ignore**).
- Rows the source marks deleted are imported **excluded** (an `Exclude` rule), like
  declined card payments. Trades can be excluded too (`trade_attribute`, honoured by
  `BalanceLegsSelect`, toggled by hand in `TradeExclusionDialog`), and a transfer's fee/pass-through
  legs inherit its exclusion. Imports declare the attribute types their source **owns**
  (`ownedAttributeValues`: the types a CSV strategy's `Attribute` and `Exclude` rules write); a re-import removes an
  owned value the row no longer reports — so a row un-deleted at the source comes back — and never touches other attributes.
- A source's tickers map onto Money Manager's through the assets' aliases (Koinly `KNCL` → `KNC`, in `coins.tsv`).
- Shadow accounts are hidden by default in the Accounts screen and in `AccountPicker` (tickbox to show).
- Keep it source-agnostic: no Koinly-specific code outside the built-in strategy's config.

**The Payslips tab** (Imports → Payslips, `app/ui/imports/payslips`) lists every employment's payslips from those
attributes, planned by `planPayslips` (`app/reconciliation`): a skipped tax period is missing (counted by pay day across a tax year's end, numbered in the year it falls in) where the pay
either side of the gap is more frequent (so fortnightly pay, or a change to it, is no gap; monthly pay is every month, so every month skipped is missing), net pay no bank record observes is unmatched,
and so is a salary payment out of an employer's account that no payslip explains. A missing payslip is filled in from the
one before it, and an unexplained salary payment from the nearest payslip (`fillInOn`, on the payment's day, its tax period counted on from a payslip of the same tax year, else from 6 April as that employment numbers them): `manualPayslipLines` renders it as the text lines UK Payslips reads, staged as a PDF import with no bytes
(`stageManualPayslip`) and imported like any other, so it matches and breaks down as a PDF one would. An imported payslip
is edited in the same form, from its own lines (`PayslipEditor`): its file is unimported (and left ignored, so it can be
restored; its records' history still names it, so it can't be deleted) and the edit imported in its place, or the file
imported again if the edit fails. A file holding more than that payslip is refused.

**Manual entry** is for a PDF the parser (OCR especially) got wrong: the import detail screen's "Manual entry…" button (any PDF import with bytes) opens `PdfManualEntry`, the rendered PDF (`PdfViewer`, `app/ui/components/pdf`) beside the payslip or P60 form (`ManualEntryDialog`: `PayslipForm`/`P60Form`, whose employer and employee number are editable there). `documentHints` reads a kind, pay day or tax year and employment from the file's lines, as loosely as OCR needs, and the form starts from the neighbours around that date: the payslip already imported for the day when it adds up, else `fillInOn`, which copies the lines of the nearest payslip that adds up (`Payslip.addsUp`), so a bad scan that read its tax or totals as earnings is never copied (`payslipPrefill`); a P60 year's own P60, else its payslips' sums with the tax code and NI letter and bands of the nearest year's P60 (`EmploymentP60s.draftFor`, `p60Prefill`). A person can change the employment or date and prefill again. Saving records the typed lines **against that same file** (`PdfManualEntryRecorder`): what the file booked is unimported, then `Repopulate` swaps in the typed lines keeping its id, checksum, times and bytes (so a folder never stages it twice), flags it in `pdf_import_typed` (`PdfImportSource.typedByHand`: a row exists exactly when the lines were typed; the detail screen says "Entered by hand"), and it is imported by whichever strategy matches. If nothing imports it, the file is put back as it was. "Edit payslip…" and "Edit P60" on a payslip or P60 whose file has bytes (`PdfEditTarget`) open the same entry and edit that file in place; typed-only ones keep the old form.

**Running totals** (`withRunningTotals`, `app/reconciliation`) are checked the way Statement Balances checks balances: each
`accumulated-*` figure a payslip prints against the sum of the payslips' own lines through the tax year, matched by figure
(`figureOf`, which the P60 check uses too; a salary sacrifice by its provider, so a renamed one stays one total) else by the
line's own label. A year starts from nothing
at its first period, else from the first total printed. A **break** is where the difference changes, so one wrong payslip
is one break; a break just after a missing payslip is shown and not counted (the gap is). A payslip lacking a running
total the employment prints is flagged. Filling in a missing payslip starts its totals as what adds up; editing an
imported one shows only what was read from it. The payslip shows each sum (`RunningTotalsCard`)
and each tax year a grid (`RunningTotalsGrid`), with a row for each skipped period. A row's first cell fills in what it lacks:
"Fill in missing" opens the payslip's editor with every missing total as what it should be, and a skipped period's "Fill in"
opens the fill-in form; saving returns to the grid. An edit highlights what differs from the payslip as saved
(`PayslipFormState.saved`).

**P60s** (the Imports → P60 tab, in `app/ui/imports/payslips`, which holds both) are PDF strategies too: the built-in UK P60
(`UkP60Strategies`, all configuration, read from an eP60's pdfium lines) books each figure of the year (pay, income tax, employee
National Insurance, and a loan when typed) through the same `Payroll: <employer> #<employee number>` account its payslips use,
dated 5 April and **excluded** (`P60_EXCLUSION_REASON`), so it is shown and never counted. Its rows carry the `p60` (employment),
`p60-line` (`P60Line`) and the tax code, NI letter and NI bands attributes, read by `getP60Transfers` (the tax year is the one
its date ends). Scanned P60s (Moorepay, ADP and substitute forms, read by the bundled OCR, which is told the scan's resolution)
are read by layout rules that each take a figure only where its line has the expected shape: a figure no rule reads is left
out, for Manual entry to fill in. A printed
P60's loan boxes put label and amount on different lines, so loans are read from a typed P60 only. `planP60s` (`app/reconciliation`)
checks each employment's tax year: the P60's pay, tax, NI and loans against the sums of that year's payslips (pay is each payslip's taxable pay, else its gross
pay, as the P60's pay box counts a payrolled benefit (`*Payrolled Medical`) the gross leaves out; a deduction is classified by its label; within a pound agrees), and lists a P60 with no payslips, payslips with no P60 and the
payslips' missing periods. A year with no P60 is filled in from its payslips (`TaxYearP60.suggested`) and an imported P60 edited in
the same form (`P60Editor`), sharing `TypedImportEditor` and `stageTypedPdf` with the payslips. A P60 read from a PDF is entered by hand the same way (see Manual entry above).

**The Reconciliation tab** (Imports → Reconciliation) holds everything an import leaves for a person to
resolve, as sub-tabs: External Account Reconciliation (the sources above), Manual Entries (the
`ManualEntry` rule action: records waiting for an amount a person types), Card Last-4, and Statement Balances. Statement Balances compares, per account and asset, the balances statements report (the `Balance` rule action) with the running balance of the account's counted legs (`checkBalances`, `app/reconciliation`), each leg counted at its record's balance time (`getTransactionBalanceTimes`) where a statement reports one: per instant, never per record, so the order of one second's records never shows; the first difference is the opening offset, and every later change in the difference is a break, listing the legs since the previous statement balance (each opens the account's transactions on it) and the statement balance's own row or API item. Card Last-4 Card Last-4 lists the funding references imports carry
(`findFundingReferences`): values in any CSV strategy's `fundingAttributeMatch` column, unassigned ones (that the
attribute type doesn't resolve) first, then each assigned one with its owner. Picking an account only marks a card
changed; **Apply** plans the moves (`planFundingReferenceMoves`: each value joins its account's token set,
`addAttributeToken`, so an account can own several cards, and a card picked wrongly leaves its old owner), matches every
card the imports carry against the planned values, and refuses a move whose card wouldn't end up owned by its account
alone (a pattern on the old owner still matching it). It then saves every change in one write and re-imports the files
of every card whose owner changed (a token can match other cards too, `7721` in `CARD-7721`), each once. It runs as a `TaskManager` task, shown with the
re-import dialog's progress indicators. A card an account
matches only by a pattern is changed in the account editor.

**Re-import keeps transaction ids** (#1510). Every staged file (CSV, QIF, OFX, Excel or PDF, `Reimports`) and API session
(`executeApiReimport`) re-imports through one shared re-run (`app/importengineapi`), with no separate preview: the dialog
shows what the source created and reports the changes once the run is done. The re-run reserves the ids of every transfer and trade the source created (`CsvImportMutation.Reserve`,
`ApiSessionMutation.Reserve`), resets its records, runs the normal import again and settles (`ImportBatch.settle`): each
record takes its transactions' ids back, so hand edits (person overrides), hand-set trade attributes and hand-made
relationships stay on them and nothing is replayed. A reserved transaction keeps its row until the settle, and a record
taking it back writes only what changed, so re-importing an unchanged source writes nothing. Whatever no record claims again is deleted, a hand-edited one among them
is reported in the run's `ImportPlan` (`releasedOverrides`, "hand-edited transactions no longer imported"), and accounts
the source created that are now empty are deleted. No other file is re-run with it (#1432): what other files' records
matched or reconciled against is matched again by the engine (`MatchSync`), and an observation from another file keeps
its transaction alive. Never re-run single rows: a file's rows claim the records they match one at a time, so a
row run alone can claim the record its neighbour explains (two like £800 payments became one). "Re-import all" sets aside
what every file it was given created in one batch (`executeRerun`, over each `RerunFile`), imports each again in import
order, then deletes empty accounts once; a file it can't run (strategy, account or currency gone) refuses the whole run
before anything is deleted (`RerunBlockedException`). Stopping it leaves the files not yet started reset, waiting
for their re-import. A transfer an API session created is only un-hidden. The shared re-run uses the normal importer
over whole sources.
## Dependency Injection

**Metro** provides compile-time DI. The graphs live in `app/di/core` (`AppComponent`,
`@DependencyGraph(AppScope::class)`) and `app/db/di` (`DatabaseComponent`,
`@DependencyGraph(DatabaseScope::class)`). Graphs must be `interface`, not `abstract class` or `object`.

**Binding containers, not module interfaces.** Every contributed DI module is a
`@BindingContainer object` holding `@Provides` functions. Metro warns on a `@ContributesTo` *interface*
with instance `@Provides` functions ("Consider making this a binding container with `@BindingContainer`
instead"), and the build compiles with `-Werror`, so that warning is a hard failure.

**DI modules live with the code they provide, not in a central hub.** `RemoteStorageModule` is in
`app/remotestorage/di`, `LocalSettingsModule` in `utils/localsettings/di`, the repository bindings in
`app/db/di`, and so on. Metro merges every `@ContributesTo(AppScope::class)` container it finds **on the
graph module's compile classpath** — `AppComponent` names none of them.

The consequence worth knowing: `app/di/core` depends on each feature DI module purely so Metro can
*see* it. Nothing there imports them. Drop one and the graph loses its bindings. Because a binding
container is *merged* into the generated `AppComponent` rather than made a supertype of it, those deps
are plain `deps` marked `# keep` (or `# gazelle:kmp_keep_dep`): nothing imports them, so Gazelle would
otherwise drop them.

To add a binding: put a `@ContributesTo(AppScope::class) @BindingContainer object` in *your* module
(Gazelle adds the Metro plugin from its imports; depend on `app/di/scope`), then add that module to
`app/di/core`'s deps with `# keep`.

## Packages

**One package, one module** — no package may be declared by the main sources of two modules. Gazelle
enforces this: a run fails when two modules' main sources declare one package. Split packages let `internal` leak across
a module boundary the compiler can no longer police, and hide which module owns a type. When splitting a
module, give the new one its own package (typically the old package plus a segment). Test source sets are
exempt: they compile separately, so sharing a package there costs nothing.

## Logging

**Kermit is the only logger** (it covers JVM, Android, iOS and every native target). Declare
`private val logger = Logger.withTag("<FileOrClassName>")` and log with `logger.i { }`, `logger.w(t) { }`,
`logger.e(t) { }`. Don't add another logging library or call `android.util.Log`/`println` for diagnostics.

Only **entry points** choose where logs go, through Kermit's global `Logger.setLogWriters(...)` and
`Logger.setMinSeverity(...)`. The desktop app installs `Slf4jLogWriter` (`app/main/jvm`), so logs reach
log4j's console and rolling-file appenders (`log4j2.xml`). Android keeps Kermit's default Logcat writer. A CLI
must write to stderr, never stdout, so logs can't corrupt its JSON output, and `--quiet` should drop
the writers or raise the minimum severity.

## CLI

`mm` (`app/main/cli`) opens databases through `DatabaseSessions` like the desktop app, so it adds only how it asks
the person. **Global options**: `--db` (default: the last database either front end opened, from the shared
settings file), `--format json|table` (table in a terminal, JSON when stdout is redirected), `--quiet`,
`--verbose`. **Exit codes**: 0 ok, 1 error, 2 usage, 3 partial failure or needs attention (`NeedsAttention`), 130 interrupted.
stdout carries only the result: prompts, warnings and errors go to stderr, and Info+ logs to
`~/.moneymanager/logs/mm.log`.

- **Query commands** (`accounts`, `balances`, `transactions`, `people`, `strategies`, `import-dirs`) only parse options and
  print. Filtering and resolution live in `app/query`. Every command's JSON is `{"schemaVersion":1,"data":…}` (plus
  `nextCursor` on a paged result), documented in `docs/cli-json.md`. Renaming or removing a field bumps `Envelope.SCHEMA_VERSION`.
  The golden tests (`QueryGoldens.kt`) guard the contract. Unknown or ambiguous names exit 2 with a message listing the candidates.
- **`sql`** runs one read-only statement through `runReadOnlySql` (`app/query`): the statement becomes a `TEMP VIEW`
  (SQLite's grammar only takes a select there, and the view gives the column names SQLDelight's cursor lacks) inside a
  transaction that is always rolled back; `singleStatement` refuses a second statement. It opens with
  `withSession(dropRestoredCopy = true)`, so a cloud database restored only for the query is deleted again on close.
- **Import commands** (`import dirs|apis|all`, `ImportRun`) resolve the names they're given, then run
  `SessionImports.run` (`app/session`), which the TUI's Imports tab runs too: `ImportDirectoryService.importAll` and
  `ApiImportService.downloadAndImportAll`, the same services the desktop screens use, built with one shared session
  write lock so that multi-batch imports do not interleave when `import all` runs both at once. The services hand
  back per-file, per-connection and per-session outcomes (`BulkApplyResult`, `ApiDownloadAndImportAllResult`) and
  everything a person must resolve (`NeedsAttention`, including unassigned card last-4). The CLI prints these and
  exits 3; it never guesses. Each run passes `refreshViews = false` and refreshes the materialized views once at the end.
- **Vault**: `VaultUnlocker` answers `CredentialVault.unlockRequest` for the life of a command (otherwise
  `requireUnlocked` hangs). Password from `--vault-password-stdin`, then `MM_VAULT_PASSWORD`, then a no-echo prompt;
  with no vault file it offers to create one at the default path (terminal only). It never stores the password.
- **Cloud-backed databases**: opened from the kept local copy (no password, no network) unless `--hydrate`
  re-downloads first. When the cloud password is known (`MM_REMOTE_PASSWORD` or a prompt) the remote is checked,
  so the edit gate refuses writes while it's ahead. On exit a changed copy gets the desktop close dialog's choices
  (`closeDecision`/`performClose` in `app/session`, shared with `Main.kt`) as prompts, or `--push/--no-push` and
  `--keep-local/--drop-local`. A refused or failed upload exits 3.
- **Shipping**: `bazel build //...` links only the host's release executable (`//app/main/cli:mm`). The release workflow uploads `mm-<os>-<arch>` (`.tar.gz` on Unix, keeping the exec bit; `.exe` on Windows)
  for all four targets, and each desktop installer carries `mm-jvm` (jpackage `--add-launcher`) and, with
  `--define=bundle_native_cli=true`, the host's native `mm` under `lib/cli` (`--app-content`).
- **Prompts**: every question goes through `Prompter` (`app/terminal`). `Console` answers it line by line on stderr; `mm tui`'s
  `DialogPrompter` answers it with dialogs. `VaultUnlocker` and `CliSession` (open, switch and close, plus the cloud close
  prompts) take a `Prompter`, so the TUI reuses them unchanged. Passwords supplied up front (`MM_*`) still come from `Console`.
- **`mm tui`** (`TuiCommand`) needs a terminal (exit 2 otherwise, or with `--vault-password-stdin`) and turns stderr logging off
  while it owns the screen.
- **Progress**: commands that run tasks wrap them in `CliRuntime.withProgress` (`app/terminal`). Every stderr write
  (`Console`, the log writer) goes through the one `StderrRegion`, so messages print above live bars and prompts clear
  them while the person types. Ctrl-C exits 130 after the summary; a second Ctrl-C exits at once.
- **User docs**: the guide is `webpage/cli.html` (Pages), with a summary in `README.md`, and `docs/cli-json.md` is the
  JSON contract. When you change a command, option, exit code, env var or release asset name, update all three.
- Clikt's two klibs both define a private `Context.selfAndAncestors()`, so the CLI's native binaries link with the
  compiler caches off (`disableNativeCache`, pinned to the Kotlin version).

## UI

**Compose Multiplatform** with Material 3. JVM, Android and the browser (wasmJs, js: `app/main/web`, #84). A screen a
front end can't back is left out by what it's given, not by platform checks: without an `ImportFileSourceFactory` (the
browser) the Imports screen's Files tab has no directories panel and the setup wizard no import-folders step. Likewise a caveat:
the browser provides `LocalApiDownloadNotice`, which the API screens show.

**Searchable dropdowns**: every one is built on `SearchableDropdown` (`app/ui/components`): rows as data, pinned rows such as
"+ Create …" above a capped, separately scrolling list, and the keyboard handled once (arrows, Enter, Escape, Tab). A
container's `onEnterKeyDown` leaves Enter to an open menu (`claimsEnterWhile`).

## Presenters

Screen state lives in a **presenter** that the Compose screen and the TUI tab both call, so neither front end
re-derives it: `@Composable fun presentX(…): XModel`, molecule-style, in `app/presenter/<feature>` (#942). A
presenter uses only the Compose runtime (no Compose UI, no Mosaic), so it compiles for native and its tests
run there too, driven by Molecule (a test-only dependency: both front ends are already compositions and call
the presenter directly).

- **Presenter**: filter/selection state, flow collection, loading, and what's derived from them. Input
  arrives as one `eventSink: (XEvent) -> Unit` on the model. Keep related state in one value, so a model
  never pairs a new input with a stale derived result.
- **View**: layout, scroll position, focus, dialogs, keys. Viewport-driven paging (page size from the viewport,
  near-edge triggers, scroll anchoring) stays in the view and reaches the presenter as events.
- Queries and filtering stay in `app/query` and services: a presenter composes them, it doesn't replace them.
- Module recipe: `# gazelle:kmp_targets android linuxArm64 linuxX64 macosArm64 mingwX64`, importing only the
  Compose runtime (`androidx.compose.runtime`); Gazelle adds the Compose compiler plugin from `@Composable`. `app/presenter/core` lifts Mosaic's JetBrains runtime so native binaries carry
  one runtime.
- Migrated: Accounts. People has its presenter (`app/query`'s `PeopleQuery`, the name/alias and account filters and the
  scroll target), which only the Compose screen renders so far. Transactions has its presenter (#944: a window of rows paged both ways around an anchor,
  capped at `MAX_PAGES`, optionally for one asset or centred on a transfer), which the TUI and the Compose transactions
  screen both render; the screen keeps its viewport, filters and dialogs, and sends `Reload` after an edit that already
  refreshed the balances. Opening an account never refreshes the materialized views (a refresh rebuilds every balance in
  the database): only `Refresh` does, and whatever writes refreshes when it finishes. Imports has
  its presenter (#945: starts `SessionImports` runs on a `TaskManager` passed in rather than `LocalTaskManager`), which
  the TUI renders; the desktop screens still start their own per-folder and per-connection runs. Status has its presenter
  (#946: the database, its cloud copy's `SyncState` and the vault, with upload/check/connect and vault lock/unlock;
  downloading reopens the database, so the front end owns it), which the TUI renders; the desktop's `CloudStorageCard`
  doesn't use it yet. `RemoteDatabaseController.bindingFor` (`app/session`) is the one "is this the cloud copy?" check.

**Remembered view state**: a filter or selected tab that should survive navigation and restarts is `rememberPersistedState(key, serializer) { default }` (`app/ui/foundation`), never a plain `remember`. It stores JSON under `ui.<key>` in `LocalSettings` through `UiStateStore` (provided by `AppStartupHost` as `LocalUiStateStore`; with no host it is per-view memory, so tests don't share state). A presenter takes the saved value and an `onFilterChange` callback (`presentAccounts`) rather than reading settings, so the TUI can ignore it. Drop ids that no longer exist on restore.

**Schema Error Handling**: Always use `collectAsStateWithSchemaErrorHandling()` instead of `collectAsState()` for repository Flows to catch and display database schema errors gracefully.

## Setup Wizard

A full-screen stepper (`app/ui/core/.../screens/setup/`) that guides a user through setting up a database:
strategy catalog (where the currencies and locations come from) → default currency and location (one step, from the
locale) → strategy cloud sync → import folders → API credentials. Each step body
is the same composable the feature uses elsewhere (`StrategyCatalogScreen`, `StrategyCloudCard`,
`ImportDirectoriesScreen`, `ApiConnectScreen`), so the wizard adds ordering and explanation, never a parallel
set of writes.

- **Trigger**: `settings.setup_wizard_completed` is a **per-database** flag, so a freshly created database
  runs the wizard, and re-running it from Settings ("Run setup wizard") is always available. "Skip setup"
  exits from any step and records completion.
- **The database-location step** happens before a database exists, so it lives in `FirstRunDatabaseSetupScreen`
  (rendered by `AppStartupHost`) and only appears in the wizard's indicator as an already-completed step.
- **Step list is dynamic** (`setupWizardSteps`): a step whose feature isn't wired in is dropped, and the API
  step only appears once the database has at least one API strategy — installing one mid-wizard adds it.
- Tests that render `MoneyManagerApp` must mark the flag (`MoneyManagerTestApp` does this by default), or the
  wizard takes over the screen.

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
  or a `@maven_kmp//:<alias>` library. What no import explains (a runtime-only library, a Metro contributor) is a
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

- **`test/` is for test support only**: modules under `test/` hold test fixtures and helpers consumed
  exclusively by test source sets. Production code (anything compiled into the shipped app, or main
  sources that production modules depend on) must never live under `test/` — give it its own module
  under `app/`, `utils/`, or `tools/` instead (e.g. the built-in strategy definitions live in
  `app/strategies`, not `test/app/strategies`).
- Tests in `commonTest` run on both JVM and Android
- A `DbTest` opens its database in `runDbTest { }`, not a `@BeforeTest`: the browser's test runner doesn't wait for
  a `@BeforeTest`'s result (only `@AfterTest` follows the test's own)
- Use `runComposeUiTest` for UI tests
- Android tests require manifest with `ComponentActivity` declaration
- Share commonTest sources with a device test via `# gazelle:kmp_device_test_srcs`
- **Android Device Tests**: `bazel test --config=device //app/ui/core:test_device` (or every one:
  `bazel test --config=device //...`; a naked `bazel test //...` leaves them out, and so does naming one without the config; each target cold-boots its own emulator, so for many wrap them: `bazel run --config=device //tools/android-device-test:with-emulator -- bazel test --config=device //...`) on a connected device, or with none on the API 36 emulator `tools/android-device-test` boots from `@android_emulator`.
  **Android emulator API level**: it is `MODULE.bazel`'s `android_sdk.levels` `target_sdk`; the system image follows it, so after
  changing it run `bazel/renovate/repin.sh` (CI no longer names a level).
- **No `,`, `(`, `)` or `'` in a backticked test name.** A comma or parenthesis in a `commonTest` name compiles on the JVM, so local runs pass, but fails Kotlin/Native's test compile ("name contains illegal characters"); an apostrophe in a directory shared with a device test (`kmp_device_test_srcs`) fails Android's D8. Only those CI jobs see it, and it turns main's Build and Test red, so no coverage is uploaded and every PR gets Codecov's "missing base report". Write "and" or reword. `bazel test //bazel/checks:test_names_test` fails on it (like `no_python_test`, it reads the working tree and runs only when the build targets this machine).
- **Test Stability**: Always call `waitForIdle()` after `waitUntilDoesNotExist()` to ensure recompositions complete before test ends

### Platform Support

- **JVM** ✅ | **Android** ✅ | **iOS** ⚠️ planned | **Web** ⚠️ in progress (#84) | **Native** ⚠️ in progress (CLI `mm`, #917)
- **Kotlin/Native** (`linuxX64`, `linuxArm64`, `macosArm64`, `mingwX64`): a module joins with
  `# gazelle:kmp_targets … linuxArm64 linuxX64 macosArm64 mingwX64` in its BUILD file. Only the CLI's dependency closure does, never `app/ui/*`. Once a module has
  a native target, JVM-only APIs in its `commonMain` (`java.*`, `System.*`, implicit `kotlin.jvm` imports) fail the
  build. `bazel test //...` runs the host's own (`:test_linuxX64` on Linux x64); CI's Native Tests jobs run the rest. The Apple target only links on macOS.
  Backticked test names can't contain `,` or `()` on native (or `'` on Android). Native klibs are named after the
  full project path (`app-db-core`), since same-named modules (`core`, `read`, `write`) would otherwise clash.
  Every module also gets `:<name>_metadata`, commonMain compiled alone against its deps' common metadata, which
  catches a JVM-only API in commonMain that each platform's compile accepts (`RegexOption.DOT_MATCHES_ALL`).
- **Browser** (`wasmJs`, `js`; #84, in progress): a module joins with `web` in its `kmp_targets` (both targets), and its
  tests then run in Node as `:test_wasmJs` and `:test_js`. Code the browser shares with native goes in `nonJvmMain`,
  code both browser targets share in `webMain`. So far: `utils/{bigdecimal,currency,humanreadable,files,httpclient}`, `utils/parsers/{csv,qif}`, `app/di/scope`,
  `app/model/*`, `app/importengineapi`, `app/tasks`, `app/cryptodata`, `utils/{regex,coroutines,rest}`,
  `utils/parsers/xlsx` (unsupported there, as on native), `utils/importfilesource/{core,localfolder}` (local folders build but
  can't be read: the browser has no file times), the importers
  (`app/{csvimporter,apiimporter,importer}`), `app/{reconciliation,strategies,query}`,
  `app/presenter/*`, the database (`app/db/{schema,seed,read,write,repository,core,di}`,
  `app/di/params`, `test/app/db`), `utils/{archive,localsettings,credentialvault}` (+ their `di`), `app/{importdirectory,apiimport,session}`
  `app/remotestorage/{core,sync}`, `utils/googledrive`, `app/strategycatalog` (+ `di`), and the Compose UI: `app/ui/*`,
  `app/ui/imports/*` and `utils/compose/*`, whose web tests stay off (`kmp_web_tests false`: Compose's tests need a
  browser canvas). In the browser the database picker lists the databases in the worker's store
  (`LocalBrowserDatabases`, which the entry point supplies from `WebDatabaseManager.listDatabases`) and asks for a name,
  like Android's. `ArchiveCodec` compresses with the browser's `CompressionStream` and encrypts with
  WebCrypto, so the browser reads the other platforms' archives (`ArchiveGoldenTest`). Mappie (2.4.21) maps the internal
  `var _hashCode` Kotlin/Wasm's `Any` declares when a mapper's source and target both come from other modules, which
  the wasm link rejects: such a mapper is written out (`AccountMapper`). The browser app is a `DeviceInfo.Web` host (OS and browser from the
  user agent; platform row `WEB`, 4). What only the browser lacks goes behind a shared helper rather than per call
  site: `compileRegex` for patterns, `ioDispatcher` for I/O, and suspending crypto (`sha256Hex`, `ScaCrypto`), since
  WebCrypto never blocks. kotlinx-datetime's zone database is the npm `@js-joda/timezone`, imported by
  `app/model/core`'s `webMain`, so every program linking the domain model can name a zone.
- **No classpath resources** (native has none): data a module ships is compiled into `commonMain` by
  `kotlin_constants` (`//bazel/kmp/constants`), wired with `# gazelle:kmp_generated_srcs`: the app version
  (`app/di/core`, from the root `VERSION`), the crypto catalog (`app/cryptodata/data/coins.tsv`) and the
  default Google OAuth client (passed through `xorObfuscate`, so the plaintext is never an action input).
- **Never write `/*` inside a block comment** (e.g. `app/ui/*` in KDoc): Kotlin nests block comments, so the
  rest of the file silently becomes a comment.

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
2. **Metro**: Keep the Kotlin version compatible with Metro (`KOTLIN` and `METRO` in `MODULE.bazel`; Renovate bumps
   them together). Graphs must be `interface`; binding containers `object`
3. **SQLDelight**: write queries are `suspend` and return `Long`, not `Unit`; read with `awaitAs*`, never `executeAs*`
4. **Kotlin bumps**: Kotlin, `rules_kotlin` and the Kotlin/Native pins move together — see
   [`bazel/README.md`](bazel/README.md), "Bumping Kotlin"
5. **`jvmAndroidMain`**: code shared by JVM and Android only goes in `src/jvmAndroidMain/kotlin` (tests in
   `src/jvmAndroidTest/kotlin`); `kmp_library` compiles it into both the JVM and the Android fragments
