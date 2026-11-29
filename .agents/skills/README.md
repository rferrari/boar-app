# Agent skills for boar-app

Task guides for coding agents (Claude Code, Codex, Cursor and others) working on this repository. Each skill is a
folder with a `SKILL.md`: its frontmatter says what it is and when to use it, and the body is the steps, built from the
repo's own docs and code. Start with [AGENTS.md](../../AGENTS.md), which maps the repository and lists these skills.

| Skill | Use it to |
|---|---|
| [boar-plugin](boar-plugin/SKILL.md) | make a new plugin, from its folder to a release build |
| [boar-tests](boar-tests/SKILL.md) | write and run the Kotlin tests so they compile and fail first |
| [boar-bench](boar-bench/SKILL.md) | evaluate a model on a connected phone, with the built-in questions or your own |
| [boar-pack](boar-pack/SKILL.md) | build a knowledge pack, put it on a phone, share it |
| [boar-offline-bundle](boar-offline-bundle/SKILL.md) | build the offline APK that carries its models |
| [boar-validate](boar-validate/SKILL.md) | check a finding or a fix claim before trusting it |
| [boar-release-gate](boar-release-gate/SKILL.md) | check the commits since the last tag before tagging a release |

## Using them

- Agents that read `.agents/skills` find them as they are.
- **Claude Code** reads `.claude/skills`. Link each skill once, which keeps any skills you already have there:
  ```bash
  mkdir -p .claude/skills && for d in .agents/skills/boar-*; do ln -sfn "../../$d" ".claude/skills/$(basename "$d")"; done
  ```
  `CLAUDE.md` loads `AGENTS.md`.
- Only `boar-*` folders are tracked (`.gitignore`). Skills you install yourself here stay local.

A new skill: a `boar-<name>/SKILL.md` with `name` and `description` frontmatter, short imperative steps, and only paths
that exist in the repository.
