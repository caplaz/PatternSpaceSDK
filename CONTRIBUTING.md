# Contributing

Thanks for helping improve PatternSpaceSDK.

## Development Setup

```bash
swift test
swift build
(cd kotlin && ./gradlew build)   # needs JDK 21
Tools/interop.sh                 # each client against the other language's server
python3 Tools/test-parity.py     # every Swift test needs a Kotlin test of the same name
```

A test that cannot exist in Kotlin goes into `Tools/test-parity-exceptions.txt` with the reason. After changing a wire type, regenerate the [shared fixtures](Tools/ContractFixtures/README.md).

Swift code is in `swift/`, Kotlin code in `kotlin/`. `Package.swift` must stay at the root for Swift Package Manager.

The Swift package has no third-party dependencies. The Kotlin modules use only kotlinx-coroutines and kotlinx-serialization. Please keep it that way unless the dependency materially improves safety or interoperability and is discussed first.

CI runs the Swift tests when Swift code changes, the Kotlin tests when Kotlin code changes, and the checks between the two when either does. The rules are in `Tools/ci-changes.sh`.

## Code Guidelines

- Keep public APIs small, typed, and documented in the README or protocol docs.
- Validate all network input before decoding or dispatch.
- Keep protocol parsing deterministic and bounded.
- Add or update tests for behavior changes.
- Make every change to the API or the protocol in both languages, with tests of the same name.
- Show both languages in the documentation. `Documentation/Swift.md` and `Documentation/Kotlin.md` have the same sections.
- Use Swift Testing in Swift and JUnit 4 in Kotlin for new tests.
- Do not commit secrets, tokens, certificates, or generated build output.
- Kotlin modules must not import `android.*` or `androidx.*`, and every public declaration must be marked `public`.

## Releases

Swift and Kotlin share one version. Before a final version, set `sdkVersion` in both `ProtocolMetadata` files to it and regenerate the fixtures; the workflow refuses the release otherwise. A maintainer starts the **Publish release** workflow on `main` with the version. It tests both languages, publishes the Kotlin packages, checks them from a separate project and creates the version tag last. Do not create version tags by hand.

A version number is used once. If a run fails after publishing something, it creates no version tag and lists what reached the registry. Then:

1. Delete the listed package versions on GitHub.
2. Name the version as withdrawn in the changelog.
3. Release the next number. The `reserved/<version>` tag stays, so the old number cannot be used again.

If only the last job failed, rerun that job.

## Pull Requests

Include:

- What changed
- Why it changed
- How it was tested
- Any compatibility impact for clients or servers

## Security

Do not file public issues for vulnerabilities. See [SECURITY.md](SECURITY.md).
