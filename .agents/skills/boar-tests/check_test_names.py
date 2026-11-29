#!/usr/bin/env python3
"""Finds Kotlin backtick test names the JVM rejects (". ; : / \\ [ ] < >") before Gradle does.

Usage: check_test_names.py [file-or-dir ...]   (default: android-native/engine/src/test)
Exit 1 and one line per bad name when any is found.
"""
import os, re, sys

BAD = set('.;:/\\[]<>')
NAME = re.compile(r'fun\s+`([^`]*)`')

def files(paths):
    for p in paths:
        if os.path.isfile(p):
            yield p
        elif not os.path.isdir(p):
            sys.exit(f"{p}: no such file or directory")  # a misspelled path must not pass as "no bad names"
        else:
            def fail(e): sys.exit(f"{p}: {e}")
            for root, _, names in os.walk(p, onerror=fail):
                for n in names:
                    if n.endswith('.kt'):
                        yield os.path.join(root, n)

def main():
    here = os.path.dirname(os.path.abspath(__file__))
    repo = os.path.abspath(os.path.join(here, '..', '..', '..'))
    paths = sys.argv[1:] or [os.path.join(repo, 'android-native/engine/src/test')]
    bad = 0
    for f in files(paths):
        for i, line in enumerate(open(f, encoding='utf-8'), 1):
            for m in NAME.finditer(line):
                chars = sorted(set(m.group(1)) & BAD)
                if chars:
                    bad += 1
                    print(f"{f}:{i}: illegal {' '.join(repr(c) for c in chars)} in `{m.group(1)}`")
    sys.exit(1 if bad else 0)

if __name__ == '__main__':
    main()
