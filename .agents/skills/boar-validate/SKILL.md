---
name: boar-validate
description: Check a finding or a fix claim in boar-app before anyone trusts it, by trying to disprove it on clean code and proving a fix's test fails before and passes after. Use when handed a bug report, a review finding, a security claim or a "fixed" commit to verify, or before calling your own fix done.
---

# Validating a finding or a fix

You validate what others hand you: a bug report, a review finding, a "fixed in abc123". You don't file findings of
your own, and you never post, comment or merge. A maintainer decides every outward action. Your output is a verdict
with evidence.

## 1. Set up clean code

Work in scratch worktrees, never in a working copy someone is using:

```bash
git worktree add .validate/base <base-commit>      # the code before the fix (or the commit the finding is about)
git worktree add .validate/head <fix-commit>       # the code with the fix, when there is one
echo .validate/ >> .git/info/exclude                # keep them out of git status
cp android-native/local.properties .validate/base/android-native/   # gitignored, but Gradle needs it
cp android-native/local.properties .validate/head/android-native/
```

Unit tests and Kotlin compiles run without the git submodules. Building an APK needs them.

**A brand-new feature has no base where its test can run:** on the parent commit, the class doesn't exist, so the test
only fails to compile. Make the base a commit of your own first: the test, plus a stub of the code that compiles and
does nothing (returns null or false). That commit is the base, and the commit with the real logic is the head.

Never edit source to make a claim come true. Write your own test files in the scratch worktree, and report them with
your verdict. When you're done:
- copy your tests and evidence out of the worktrees;
- then remove them with `git worktree remove --force .validate/base` (and `head`). `--force` is needed because they
  now hold your untracked test files; use it only on these scratch worktrees.

## 2. Deterministic checks first

- Do the cited files, lines and functions exist at that commit?
- Does the test or patch parse and compile?
- A tool that "succeeded" can still carry an error in its output: read the text, not only the exit code.

## 3. Try to disprove it

- **A finding** survives only with a test that shows it on unmodified code. Write the smallest one that fails because of
  the bug. If you can't make it happen, it's not confirmed.
- **A fix** is confirmed only when:
  1. its test **fails on the base** commit (run it, read the assertion that fails: a compile error doesn't count);
  2. the same test **passes on the fix** commit;
  3. no source was changed just to make the test pass;
  4. the test isn't tautological: it would fail if the fix were reverted. Prove that by reverting or mutating the fix
     in the scratch worktree and watching the test fail.
- Then try to break the fix: nearby inputs, other languages (the app answers in English and Portuguese), empty and
  huge values, the cases the fix didn't name. Random inputs (fuzzing) help for parsers and matchers.

For running Kotlin tests, follow `.agents/skills/boar-tests/SKILL.md` (`--rerun`, test names, reading failures).

## 4. Reachability

Can it happen in a **release build**, and for whom?
- Is the code in a release? Plugins are only in builds with `-Pboar.experimentalFeatures=true`, and only those listed in
  `android-native/app/src/labs/released.txt`. Debug-only code doesn't ship.
- Who triggers it: any user, a user with a setting on, someone with the unlocked phone, a malicious file the user
  imports, nobody?
- For a dependency finding: the dependency path, and whether it ends up in the APK.

## 5. Dedup

Same root cause as a known issue, or as another item you're checking? Link it; don't count it twice.

## 6. Verdict

One per item:

| Verdict | Means | Give |
|---|---|---|
| **confirmed** | It's real (a finding) or it works (a fix) | the source trace (file:line) and what you observed: the failing and passing runs |
| **needs_validation** | You couldn't settle it | the exact fact still open, and what would settle it (a phone, a real model…) |
| **rejected** | It's wrong | what disproved it |

Add a severity for confirmed findings (high, medium, low, info) and one line on who is affected.

## 7. Always list what you did NOT check

For example:
- a real phone;
- a real model (most tests run without one);
- TalkBack and screen rendering;
- the real release signing and build flags;
- an upgrade from the previous release.

A verdict without this list overstates what you know.

## Output

A short report: the range or commits checked, a table of items and verdicts, the evidence per item (test names and the
commands you ran), the findings with severity, the NOT-checked list. Keep secrets, keys and personal data out of it.
