#!/usr/bin/env python3
"""Every Swift test needs a Kotlin test of the same name in the class of the same name.

Swift's FooTests.swift belongs to Kotlin's FooTest.kt. A test that cannot exist in Kotlin is
listed in Tools/test-parity-exceptions.txt as "FooTests.name: reason". Kotlin may have more tests.
"""
import pathlib
import re
import sys

root = pathlib.Path(__file__).resolve().parent.parent


def swift_tests():
    for path in sorted((root / "swift/Tests").rglob("*.swift")):
        # "@Test(...)" may span lines and be followed by other attributes before "func".
        for match in re.finditer(r"@Test\b(?:(?!@Test\b).)*?\bfunc\s+(\w+)", path.read_text(), re.S):
            yield path.stem, match[1]


def kotlin_tests():
    for path in sorted((root / "kotlin").glob("*/src/test/**/*.kt")):
        for match in re.finditer(r"@Test\b(?:(?!@Test\b).)*?\bfun\s+(\w+)", path.read_text(), re.S):
            yield path.stem + "s", match[1]


exceptions = {}
listing = root / "Tools/test-parity-exceptions.txt"
for line in listing.read_text().splitlines() if listing.exists() else []:
    if line and not line.startswith("#"):
        name, reason = line.split(": ", 1)
        exceptions[tuple(name.split("."))] = reason

swift, kotlin = list(swift_tests()), set(kotlin_tests())
missing = [test for test in swift if test not in kotlin and test not in exceptions]
stale = [test for test in exceptions if test in kotlin or test not in swift]
print(f"Swift: {len(swift)} tests. Kotlin has {sum(t in kotlin for t in swift)} of them, "
      f"{len(exceptions)} are listed as exceptions, {len(missing)} are missing.")
for suite, name in missing:
    print(f"  missing: {suite}.{name}")
for suite, name in stale:
    print(f"  remove from the exceptions: {suite}.{name}")
sys.exit(bool(missing or stale))
