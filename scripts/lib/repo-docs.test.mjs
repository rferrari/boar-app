import { describe, it, expect } from "vitest";
import { bipDocument, eipDocument, ethOrgDocument, markdownText } from "./repo-docs.mjs";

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
});
