---
name: dr-writer
description: "Write a concise, schematic, easy-to-read Design Review (DR) for Selfcare on Confluence (space SCP, cloudId pagopa.atlassian.net) following the official DR template and the team's DR best practices, starting from an approved RFC, a Jira ticket and the monorepo code. Use when the user asks to write, shorten, review or update a DR / Design Review / Design Record. TRIGGER WORDS: DR, design review, design record, scrivi la DR, accorcia la DR, template DR."
---

# DR Writer

Reply in Italian. Audience: engineers AND non-experts (product, legal, security). Goal:
a DR that is understood at first read and is not boring. Never publish or edit Confluence
without explicit confirmation: show the Markdown draft first, then create the page as a
draft/under the right parent only after the user agrees.

## 1. Inputs and sources

- The approved RFC (use only the **chosen option**, drop the alternatives: link the RFC
  instead), the Jira ticket, and the code that is really touched (cite `file:line` only when it
  helps a reviewer; do not paste code).
- Process rules: page "DR: Design Review" (id 3081371818). Template reference: a recent DR in
  `SCP` (e.g. id 3495526860). Re-read both when unsure; find the latest with
  `type = page AND space = "SCP" AND title ~ "DR -" ORDER BY lastmodified DESC`.
- The Confluence page template cannot be applied through the API: recreate the same headings
  and order below.

## 2. Length budget (hard rule)

- Target **1,000-1,600 words** of text for the whole page, diagrams excluded; the latest DRs
  exceed 3,500 and are too long. If something does not fit, move it to a **child DR** or link
  the RFC/code instead of expanding.
- One idea per bullet, max ~20 words per sentence. Prefer tables, bullets and diagrams to
  paragraphs. No paragraph longer than 3 lines. No history of discarded options.
- Sections that do not apply: keep the heading and write one line ("Non applicabile: <perché>").

## 3. Structure (template order)

Header table: Team | Prodotto | Initiative canvas | Riferimento RFC (+ Jira, Reviewers, data
limite feedback).

0. **In breve** (added at top, max 5 lines, plain language): problema, soluzione scelta, impatto
   su utenti/sistemi, rischio principale, cosa serve dai revisori. Mark which sections need
   which reviewer (legal, security, privacy, product) with a tag.
1. **L'esigenza**: the need from the user's point of view, with 1-2 data points. No solution.
2. **L'esito atteso**: the reality after the change (vision), 2-3 bullets.
3. **Attori del sistema**: table Attore | Chi è (one line). Glossary of acronyms inline or a
   link to the product glossary.
4. **Casi d'uso**: *Must have* / *Nice to have* as "Come <attore> voglio <cosa> per <perché>".
   State WHAT, never HOW.
5. **Vincoli normativi**: bullets, or "Nessuno".
6. **Caratteristiche del sistema**: at least two, each: perché | come si osserva | come si
   affronta (table). Then **SLO**: availability as ratio of correct responses (not uptime), with
   formula, window and the metric/alert that measures it.
7. **Make or buy**: one line per off-the-shelf option examined and why discarded.
8. **Design di alto livello**: *Servizi cloud* (table), *Diagramma delle dipendenze*
   (C4 Context), *Diagramma delle componenti* (C4 Container; for each API/async component list
   endpoint or topic), *Diagramma dell'architettura* (C4 Deployment, only if simple enough to
   replace the container one), *Componenti impattate* (table App | Cosa cambia | Rischio).
9. **Vista dinamica**: one sequence diagram per main flow, with success AND failure branch;
   max 3-4 flows.
10. **Data layer**: ER diagram of the changed entities + table of field changes; migration and
    rollout plan as a numbered list. Link the Privacy Review (space `LEG`) for data
    classification.
11. **Business continuity & disaster recovery**: table Cosa si può rompere | Impatto |
    Mitigazione/rollback.
12. **Punti aperti e checklist**: open decisions with owner and deadline; editorial checklist.

## 4. Writing rules (team best practices)

- Explain the **why** first; requirements must not anticipate the solution.
- **No passive or impersonal forms** ("si rende necessario", "si deve", "si preferisce"):
  always name the subject ("Onboarding-ms verifica...", "Il team rilascia...").
- Plain words: define every acronym at first use; one-sentence analogy where a concept is hard.
- Highlight uncertainty ("Incerto:") and the parts needing specific reviewers.
- Separate strictly necessary from nice-to-have.
- Diagrams as code (Mermaid by default as in the DR guide; PlantUML if the user prefers),
  C4 for architecture, sequence for flows, ER for data. Keep them small (<= 8 nodes) and put the
  **source link** (repo file or collapsed code block) right under each diagram. Check the syntax
  before delivering.
- Update the DR after implementation so it reflects what was really built.

## 5. Quality gate before delivering

Check and report: word count within budget; every template heading present; no passive
forms; every diagram has its source; every acronym defined; open points have owner/date; the
RFC option matches; Jira and RFC links present; checklist items listed (Privacy Review,
subscription IDs if needed, cutover agreed with affected teams).

## 6. Output

Deliver the Markdown draft, the diagram sources and a 5-line summary (what is in, what was
left out or moved to a child DR, open points). Ask before publishing; after publishing return
the page link.
