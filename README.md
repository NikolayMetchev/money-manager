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
| `bazel run //screens/desktop:app` | Run the desktop app |
| `bazel run --config=web //screens/web:serve -- 8080` | Serve the browser app on http://127.0.0.1:8080 |
| `bazel build --config=android //screens/android:debug` | Android debug APK |
| `bazel build //screens/cli:mm-jvm` | The `mm` command line ([commands and JSON](docs/cli-json.md)) |
| `bazel build //screens/desktop:installer` | This OS's desktop installer |
| `bazel run //:format` | Regenerate the BUILD files and format |

## License

Licensed under the [Apache License 2.0](LICENSE).
