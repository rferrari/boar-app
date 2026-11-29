/**
 * Removes every match of [re] (a global regex), again and again until the text stops changing, so that removing one
 * match can't put together another ("<!-<!-- -->- x -->" leaves "<!-- x -->" after one pass). CodeQL:
 * js/incomplete-multi-character-sanitization. On text without such nesting the result is the same as one pass.
 */
export function stripAll(s, re, by = "") {
  let prev;
  do {
    prev = s;
    s = s.replace(re, by);
  } while (s !== prev);
  return s;
}
