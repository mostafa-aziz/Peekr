# Contributing to Peekr

Thanks for helping! Bug fixes, new features, docs and test improvements are all welcome.

## How it works

1. **Fork** the repository and create a branch for your change.
2. Make the change, build it and test it (see below).
3. **Open a pull request** against `main`. Describe what changed and how you tested it.
4. A maintainer reviews it. CI has to pass before it can be merged; the maintainer merges it.

You don't need write access: everything goes through pull requests from your fork. For a
bigger change (a new plugin, a new screen, a change to the protocol), open an issue first so we
can agree on the approach before you spend time on it.

## Building and testing

You need JDK 21 (the one bundled with Android Studio works) and the Android SDK.

```bash
./gradlew build                     # compile, lint and unit tests for everything (what CI runs)
./gradlew :desktop:run              # run the desktop app from source
./gradlew :sample:installDebug      # install the sample app on a device or emulator
```

Device tests are skipped unless you opt in, because they need an emulator or phone running the
sample app. Run the ones that cover your change, for example:

```bash
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*EndToEndTest*'
```

The full list is in the README under [Development](README.md#development). iOS Simulator tests need
a Mac; CI runs them on every pull request.

## Guidelines

- **Keep it focused.** One change per pull request is easier to review than several mixed together.
- **Match the existing style:** Kotlin official code style, short comments that explain *why*.
- **Add or update tests** for behaviour changes, and run `./gradlew build` before you push.
- **Changelog:** for anything users will notice, add a line under an `## [Unreleased]` heading at
  the top of [CHANGELOG.md](CHANGELOG.md) (Added / Changed / Fixed). The maintainer turns it into
  the next version's entry when releasing.
- **Screenshots:** if you change a screen, a before/after screenshot in the pull request helps a lot.
- **The SDK must stay small and safe:** no new dependencies in `peekr/` without discussing it
  first, and `peekr-noop/` must keep the same public API.

## Reporting bugs

Open an issue with what you did, what you expected and what happened, plus your OS, Peekr version
(bottom of the sidebar) and device or Simulator. A Peekr bug report file (`.peekr`, from the
**Bug report** button) is a great attachment.

By contributing, you agree that your contributions are licensed under the [Apache 2.0 license](LICENSE).
