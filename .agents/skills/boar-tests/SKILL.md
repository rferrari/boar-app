---
name: boar-tests
description: Rules for writing and running boar-app's Kotlin tests (engine/src/test) so they compile and fail first. Use before writing or changing any test in android-native, and before committing one.
---

# Writing boar-app tests

These rules come from mistakes made in this repo. Follow every one before you run Gradle or commit.

## 1. Test names: no `. ; : / \ [ ] < >`

Kotlin backtick names become JVM method names. These characters fail to compile
("Name contains illegal characters"):

    .  ;  :  /  \  [  ]  <  >

Write versions and decimals with an underscore or in words: `2_1_0`, `1_15 spacing`, "five oh". Write a pause as
` - `, not `:` or `;`. Lists go with commas.

Before running Gradle on new or changed tests, run:

    python3 .agents/skills/boar-tests/check_test_names.py android-native/engine/src/test

It prints each bad name; fix them all before going on. Run it again just before `git commit`.

## 2. Strings in assertions

- `$` inside a Kotlin string starts a template. To match code that contains `${x}` or `$id`, write `\${x}` / `\$id`.
- A test file written from Python: `\\n` in the Python source gives `\n` in the Kotlin file.

## 3. Source-scan tests (they read app files as text)

- `substringAfter(marker)` returns the WHOLE text when the marker is missing, so a test can pass for nothing. Assert the
  marker exists first: `assertTrue(src.contains(marker))`, then take the substring.
- Check a section, not the whole file, when the same words may appear elsewhere.

## 4. Running

- Run Gradle from `android-native/` (`cd android-native`): the wrapper is there, and `test.log` and the result XML
  below are relative to it. The name checker above runs from the repo root.
- Engine tests read `../app/src/...`; Gradle doesn't track those files, so a run can be skipped as up to date. Always
  pass `--rerun` when a test reads app sources:
  `timeout 590 ./gradlew -q :engine:testDebugUnitTest --rerun --tests '*Name*'`
- Check the exit status first: anything but 0 is a failure. `timeout` returns 124 when it stops a run, often with no
  message at all:
  `timeout 590 ./gradlew -q :engine:testDebugUnitTest --rerun --tests '*Name*' > test.log 2>&1; echo "exit $?"`
- Then read the output. Quiet mode prints `N tests completed, M failed` on failure, but sometimes only
  `There were failing tests` / `BUILD FAILED`: `grep -E "^e:|tests completed|failing tests|BUILD FAILED" test.log`.
  Passed means exit 0 and no match. When in doubt, read
  `engine/build/test-results/testDebugUnitTest/TEST-*<Name>*.xml` for `<failure`.

## 5. Fail first, really

- Run the new test before the fix and see it fail for the right reason (an assertion, not a compile error in the
  test itself).
- If the fix is already written, prove it on the code before the fix without risking it. Either use a scratch
  worktree of the commit before the fix (`.agents/skills/boar-validate/SKILL.md`, step 1), or first save the working
  file (`cp path /tmp/fix-copy`), then put the old one back (`git show HEAD:path > path` when the fix isn't committed
  yet, `HEAD~1` when it is), run with `--rerun`, and copy the saved file back.
- Never commit while the last Gradle output had `e:` lines.

## 6. Before committing

1. `check_test_names.py` passes.
2. The full engine suite passes with `--rerun`.
3. `:app:compileDebugKotlin -Pboar.experimentalFeatures=true` has no `e:` lines.
