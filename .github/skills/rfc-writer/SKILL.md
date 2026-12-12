---
name: rfc-writer
description: "Write, review or evolve an RFC or Design Record (DR) for Selfcare (Confluence space SCP) grounded in the real code of the monorepo. Use when the user asks to draft an RFC, compare solution options, review an RFC's length/quality, analyze Confluence comments, or turn an RFC into a DR. TRIGGER WORDS: RFC, DR, design record, proposta tecnica, opzioni A/B/C, soluzione, prolissa, commenti RFC."
---

# RFC / DR Writer

Reply in Italian. Documents go to Confluence (space `SCP`) via the Atlassian tools; never
publish or edit a Confluence page without explicit confirmation. Drafts are saved as Markdown
outside the repo (session `files/` or `~/Desktop` if the user asks).

## 1. Gather inputs

- Jira ticket (read it with the Jira tools), linked Confluence pages (RFC, DR, comments),
  and the apps involved (read `docs/apps/<app>.md` and `doc/<app>/knowledge.md` if present).
- Take the **structure from a reference RFC/DR** on Confluence indicated by the user (or the
  latest one in `SCP`): reuse its headings and order exactly; do not invent a template.

## 2. Ground it in the code

Before proposing options, read the code that the change touches (validation helpers,
entities, clients, OpenAPI specs) and cite concrete `file:line`. Check, for each option:

- which apps/endpoints/collections change and who calls them (BFF, functions, CDC, APIM);
- data model and Mongo impact (indexes, migrations/backfill, whole-document updates);
- multitenancy (`X-Tenant-Id`, AR vs PNPG), compatibility with existing data and default
  behavior (a product/config without the new field must behave as today);
- consistency between components that identify the same entity differently (e.g. taxCode +
  subunitCode vs origin + originId);
- impact on the frontend/users (no breaking API changes; otherwise a new `v2`), rollout order,
  rollback, observability and alerts.

## 3. Compare options

Present 2-4 options in a table (complexity, scalability, impact, risk, reversibility) with a
JSON/code example for each and the edge cases that break it. State a recommendation and why.
When the user pushes back with a counter-example, re-evaluate honestly and say if the option
no longer holds. Collect unresolved points in an "Open questions" list with an owner.

## 4. Style and quality bar

- Lead with the problem and the decision needed; avoid repeating the same argument in
  motivation, comparison and impact sections.
- Short sections, tables for comparisons, one example per concept; length proportional to the
  scope (a multi-component RFC ~2-3k words is acceptable if there is no repetition).
- Diagrams as code: PlantUML (C4 Context/Container/Deployment, sequence, ER) or Mermaid when
  the user prefers; keep them consistent with the text.
- For DRs include the sections the reference template requires (e.g. SLO/availability,
  security, observability, rollout); explain jargon in plain Italian if asked.

## 5. Review mode

When asked "is it too long / is the quality good": read the page, report word count, repeated
sections, missing decisions or open questions that block approval, and concrete cuts.
When asked to analyze comments: list each comment, who wrote it, whether it is addressed, and a
proposed reply or change. Do not post replies without confirmation.

## 6. Output

For the Design Review that follows an approved RFC, switch to the `dr-writer` skill.
Deliver the Markdown draft and a short summary of decisions, open points and next steps
(e.g. create the Jira sub-tasks, align with the people who commented).
