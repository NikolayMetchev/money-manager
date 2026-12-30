# Money Manager

A personal finance money manager built with **Kotlin Multiplatform** and **Compose Multiplatform**, targeting the desktop, Android, the browser and the command line.

> ⚠️ **BETA**: This app is under active development. There is no database versioning/migration yet
> ([#426](https://github.com/NikolayMetchev/money-manager/issues/426)), so the database is recreated
> from scratch on schema changes. Don't store data you can't afford to lose.

## Goals

* Explore what can be achieved with Kotlin Multiplatform and Compose Multiplatform
* Support all types of accounts a person can have — banking, pensions, investments, crypto
* Automate data entry as much as possible — this is the feature I want to be the distinguishing factor
* Once there is a version that can do anything useful, contributions will be very welcome

## Version 2

Version 2 is a new app, built to the design in [`docs/v2/design`](docs/v2/README.md). A database made by version 1 isn't
converted: make a new one and add your files again, as [here](docs/v2/differences/database/README.md#existing-databases).
The old database isn't touched, and version 1 still opens it.

## Features

* Track accounts, balances and transfers across currencies, investments and crypto.
* Import CSV, QIF, OFX, Excel, PDF and SQLite files or download from JSON APIs. Use built-in strategies or create your own.
* Match records from different sources into one transaction, reconcile with statements or comparison data, and review open questions.
* Use categories and spending reports to explore payments, and the Pay page to check payslips and annual totals.
* Follow a transaction back to its source evidence and review or undo changes in History.
* Keep an optional compressed, encrypted copy of your database on Google Drive.

## Platform support

| Platform | App |
|---|---|
| Linux, macOS, Windows | Desktop app and command line |
| Android | Android app |
| Browser | [Web app](https://nikolaymetchev.github.io/money-manager/app/) with browser-local storage and optional Google Drive sync |
| iOS | Planned |

## Command line

`mm` opens the same database as the desktop app. Use it to inspect accounts and transactions, run imports, sync your
database or open the terminal UI with `mm tui`. Commands print tables in a terminal and JSON when piped. Download the
native CLI for Linux x64 or ARM64, macOS ARM64 or Windows x64 from the [releases page](https://github.com/NikolayMetchev/money-manager/releases).
See the [command and JSON reference](docs/cli-json.md).

## Scanned PDF imports

The desktop app, Android app and CLI use bundled Tesseract OCR to read pages without visible embedded text. Import the
PDF as usual, then open the PDF from Sources to check the extracted lines against the scan.

## Technology Stack

* **Language**: Kotlin (Multiplatform) · **Build**: [Bazel](https://bazel.build)
* **Database**: SQLite via [SQLDelight](https://github.com/sqldelight/sqldelight)
* **UI**: Compose Multiplatform with Material 3
* **HTTP**: Ktor Client · **Serialization**: kotlinx.serialization
* **Money**: `BigDecimal`-only policy — never `Double`/`Float` for monetary values

## Building & Running

Install [bazelisk](https://github.com/bazelbuild/bazelisk) (as `bazel`); Bazel downloads the JDK, Kotlin and the Android
SDK itself. [`CLAUDE.md`](CLAUDE.md) has the platforms, their flags and the project's layout.

| Command | Description |
|---------|-------------|
| `bazel build //...` / `bazel test //...` | Build and test the JVM targets (`--config=all-platforms` for everything) |
| `bazel run //app/main/jvm:app` | Run the desktop app |
| `bazel run --config=web //app/main/web:serve -- 8080` | Serve the browser app on http://127.0.0.1:8080 |
| `bazel build --config=android //app/main/android:debug` | Android debug APK |
| `bazel build //app/main/cli:mm-jvm` | The `mm` command line ([commands and JSON](docs/cli-json.md)) |
| `bazel build //app/main/jvm:installer` | This OS's desktop installer |
| `bazel run //:format` | Regenerate the BUILD files and format |

## License

Licensed under the [Apache License 2.0](LICENSE).
