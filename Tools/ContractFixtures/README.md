# Contract fixtures

Writes `contract-fixtures/*.json` from the Swift SDK types. The Kotlin tests compare against these files, so the two languages cannot drift apart unnoticed.

```bash
swift run --package-path Tools/ContractFixtures ContractFixtures contract-fixtures
```

Run it after changing a wire type and commit the result. CI fails when the files are out of date. `*.minimal.json` leaves optional values out; `*.full.json` sets every value.
