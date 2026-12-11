import { describe, it, expect } from "vitest";
import { bipDocument, eipDocument, ethOrgDocument, markdownText, mediawikiText } from "./repo-docs.mjs";

const eip = `---
eip: 7805
title: Fork-choice enforced Inclusion Lists (FOCIL)
description: Allow a committee of validators to force-include a set of transactions
author: A (@a)
status: Draft
type: Standards Track
category: Core
created: 2024-11-01
---

## Abstract

FOCIL lets **16 validators** build [inclusion lists](./eip-1.md).

![diagram](../assets/eip-7805/a.png)

<!-- a comment -->
## Copyright

Copyright and related rights waived via [CC0](../LICENSE.md).
`;

describe("markdownText", () => {
  it("keeps the words of links and emphasis, drops images, comments and html tags", () => {
    const t = markdownText("See [the spec](x.md), **bold** and `code`.\n\n![img](a.png)\n\n<!-- c -->\n<details>hidden <b>x</b></details>");
    expect(t).toContain("See the spec, bold and code.");
    expect(t).not.toContain("a.png");
    expect(t).not.toContain("<!--");
    expect(t).not.toContain("<b>");
  });
});

describe("eipDocument", () => {
  it("titles an EIP with its number, title, status and month, and keeps its CC0 licence", () => {
    const d = eipDocument(eip, { kind: "EIP", url: "https://github.com/ethereum/EIPs/blob/abc/EIPS/eip-7805.md" });
    expect(d.title).toBe("EIP-7805: Fork-choice enforced Inclusion Lists (FOCIL) (Draft, 2024-11)");
    expect(d.number).toBe(7805);
    expect(d.license).toMatch(/^CC0/);
    expect(d.text.startsWith(`# ${d.title}\n\n`)).toBe(true);
    expect(d.text).toContain("Allow a committee of validators");
    expect(d.text).toContain("FOCIL lets 16 validators build inclusion lists.");
    expect(d.text).not.toContain("Copyright and related rights");
  });

  it("refuses an EIP without the CC0 waiver", () => {
    expect(eipDocument(eip.replace("waived via [CC0](../LICENSE.md)", "reserved"), { kind: "EIP", url: "u" })).toBeNull();
  });

  it("names an ERC as ERC", () => {
    expect(eipDocument(eip.replace("eip: 7805", "eip: 20"), { kind: "ERC", url: "u" }).title).toMatch(/^ERC-20: /);
  });
});

const bip = (license) => `<pre>
  BIP: 341
  Layer: Consensus (soft fork)
  Title: Taproot: SegWit version 1 spending rules
  Authors: Pieter Wuille <pieter.wuille@gmail.com>
           Jonas Nick <jonasd.nick@gmail.com>
  Status: Deployed
  Type: Specification
  Created: 2020-01-19
  License: ${license}
</pre>

==Introduction==

===Abstract===

This document proposes a new '''SegWit''' version 1 output type, see [[bip-0340.mediawiki|BIP 340]] and [https://example.org the list].

<source lang="python">
def f(): pass
</source>
`;

describe("bipDocument", () => {
  it("titles a BIP and keeps a licence on BIP 2's lists", () => {
    const d = bipDocument(bip("BSD-3-Clause"), { url: "u" });
    expect(d.title).toBe("BIP-341: Taproot: SegWit version 1 spending rules (Deployed, 2020-01)");
    expect(d.license).toBe("BSD-3-Clause");
    // BSD and MIT keep the copyright holders with the text: the BIP's authors, without their e-mail addresses.
    expect(d.text).toContain("Authors: Pieter Wuille, Jonas Nick");
    expect(d.text).not.toContain("@gmail.com");
    expect(d.text).toContain("## Abstract");
    expect(d.text).toContain("This document proposes a new SegWit version 1 output type, see BIP 340 and the list.");
    expect(d.text).toContain("def f(): pass");
  });

  it("refuses a BIP whose licence isn't allowed for redistribution here", () => {
    expect(bipDocument(bip("OPL"), { url: "u" })).toBeNull();
    expect(bipDocument(bip("GPL-2.0+"), { url: "u" })).toBeNull();
  });

  it("reads the older Created/License layout and public domain", () => {
    expect(bipDocument(bip("PD"), { url: "u" }).license).toBe("Public domain");
  });
});

describe("ethOrgDocument", () => {
  it("takes the page title from its front matter", () => {
    const md = `---\ntitle: Proof-of-stake (PoS)\ndescription: An explanation of proof-of-stake.\nlang: en\n---\n\nProof-of-stake underlies [Ethereum's consensus](/developers/docs/consensus-mechanisms/).\n`;
    const d = ethOrgDocument(md, { url: "u" });
    expect(d.title).toBe("Proof-of-stake (PoS) (ethereum.org)");
    expect(d.text).toContain("An explanation of proof-of-stake.");
    expect(d.text).toContain("Proof-of-stake underlies Ethereum's consensus.");
  });

  it("drops the heading anchors ethereum.org adds", () => {
    const d = ethOrgDocument(`---\ntitle: PoS\n---\n\n## What is PoS? {#what-is-pos}\n\nText.`, { url: "u" });
    expect(d.text).toContain("## What is PoS?\n");
    expect(d.text).not.toContain("{#");
  });

  it("skips a page that isn't English", () => {
    expect(ethOrgDocument(`---\ntitle: Prova\nlang: it\n---\n\ntesto`, { url: "u" })).toBeNull();
  });

  it("keeps comparisons in code: a < and a later > are not a tag (CodeRabbit, EIP-1559)", () => {
    const md = "Text <b>bold</b>.\n\n```python\nassert gas_used <= gas_limit\nassert base_fee > 0\n```\n\nInline `a < b` and `c > d`.";
    const t = markdownText(md);
    expect(t).toContain("assert gas_used <= gas_limit\nassert base_fee > 0");
    expect(t).toContain("a < b and c > d");
    expect(t).toContain("Text bold.");
  });

  it("leaves e-mail addresses in angle brackets out", () => {
    expect(markdownText("Ask Alice <alice@example.org> first.")).toBe("Ask Alice first.");
    expect(mediawikiText("Ask Bob <bob@example.org>.")).toBe("Ask Bob .");
  });

  it("keeps comparisons in a MediaWiki code block", () => {
    const t = mediawikiText("<source lang=\"cpp\">\nif (a < b && c > d) return;\n</source>\nDone <ref>x</ref>.");
    expect(t).toContain("if (a < b && c > d) return;");
    expect(t).not.toContain("<source");
  });

  it("reads a Markdown BIP whose preamble is a fenced block (BIP 3)", () => {
    const md = "```\n  BIP: 3\n  Title: Updated BIP Process\n  Authors: Murch <murch@murch.one>\n  Status: Deployed\n  Type: Process\n  Assigned: 2025-01-09\n  License: BSD-2-Clause\n  Version: 1.4.0\n```\n\n## Abstract\n\nThis BIP updates the process.\n";
    const d = bipDocument(md, { url: "https://github.com/bitcoin/bips/blob/x/bip-0003.md" });
    expect(d).not.toBeNull();
    expect(d.title).toBe("BIP-3: Updated BIP Process (Deployed, 2025-01)");
    expect(d.license).toBe("BSD-2-Clause");
    expect(d.text).toContain("Authors: Murch");
    expect(d.text).not.toContain("murch@");
    expect(d.text).toContain("This BIP updates the process.");
    expect(d.text).not.toContain("License: BSD");
  });

  it("names a BIP's code licence, and refuses code under a licence not allowed here", () => {
    const pre = (code) => `<pre>\n  BIP: 340\n  Title: Schnorr\n  Author: P <p@x>\n  Status: Final\n  Created: 2020-01-19\n  License: BSD-2-Clause\n  License-Code: ${code}\n</pre>\n\nText.`;
    expect(bipDocument(pre("BSD-2-Clause OR MIT OR CC0-1.0"), { url: "u.mediawiki" }).license).toBe("BSD-2-Clause; code: BSD-2-Clause OR MIT OR CC0-1.0");
    expect(bipDocument(pre("GPL-3.0"), { url: "u.mediawiki" })).toBeNull();
  });
});

describe("code and addresses (CodeRabbit, second review)", () => {
  it("keeps a code block's indentation", () => {
    const md = "Text.\n\n```python\ndef f(x):\n    if x:\n        return 1\n```\n";
    expect(markdownText(md)).toContain("def f(x):\n    if x:\n        return 1");
  });
  it("keeps an html comment written inside code", () => {
    expect(markdownText("```html\n<!-- keep me -->\n<b>x</b>\n```\n")).toContain("<!-- keep me -->");
    expect(mediawikiText("<pre>\n<!-- keep me -->\n</pre>")).toContain("<!-- keep me -->");
  });
  it("protects tilde fences and longer fences, closed only by a matching fence", () => {
    expect(markdownText("~~~\nif a < b and c > d:\n~~~\n")).toContain("if a < b and c > d:");
    expect(markdownText("````\n```\nx <y> z\n```\n````\n")).toContain("x <y> z");
  });
  it("drops mailto links in MediaWiki, the address with them", () => {
    const t = mediawikiText("Author: Satoshi [mailto:s@example.org s@example.org] and Hal [mailto:h@example.org Hal F]");
    expect(t).not.toMatch(/@|mailto/);
    expect(t).toContain("Hal F");
  });
  it("keeps an html comment written in inline code", () => {
    expect(markdownText("Write `<!-- x -->` to hide text.")).toContain("<!-- x -->");
  });
  it("drops a Markdown link whose label is an e-mail address", () => {
    const t = markdownText("Contact [s@example.org](mailto:s@example.org) or [Hal](mailto:h@example.org).");
    expect(t).not.toMatch(/@|mailto/);
    expect(t).toContain("Hal");
  });
  it("protects an indented fence, as in a list", () => {
    expect(markdownText("- step:\n\n  ```\n  x = <value>\n  ```\n")).toContain("x = <value>");
  });
  it("drops nested angle-bracket addresses too (CodeQL)", () => {
    expect(markdownText("By Hal <<h@example.org>>.")).not.toMatch(/@|<|>/);
  });
});
