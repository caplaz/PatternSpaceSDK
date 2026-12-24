# Swift side of the shared checks

A separate Swift package, so that none of it reaches SDK users.

## ContractFixtures

Writes `contract-fixtures/*.json` from the Swift SDK types. The Kotlin tests compare against these files, so the two languages cannot drift apart unnoticed.

```bash
swift run --package-path Tools/ContractFixtures ContractFixtures contract-fixtures
```

Run it after changing a wire type and commit the result. CI fails when the files are out of date. `*.minimal.json` leaves optional values out; `*.full.json` sets every value.

## SDKInterop

The Swift client and host for `Tools/interop.sh`, which runs each language's client against the other's server. The Kotlin side is `kotlin/sdk-server/src/test/java/com/patternspace/sdk/server/InteropMain.kt`. A case belongs in both.
