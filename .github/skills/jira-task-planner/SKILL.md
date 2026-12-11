---
name: jira-task-planner
description: "Plan and create Jira work items (Epic, Story, Task, Sub-task) for Selfcare (project SELC) from a feature, RFC, DR or request: understand, plan first, split into small independently releasable slices, then create the tickets only after confirmation. Use when the user asks to create tasks/tickets/epics/stories, split an activity, plan a sprint work or break down an RFC/DR. TRIGGER WORDS: crea task, crea ticket, epica, story, sub-task, scomponi, pianifica, breakdown, SELC ticket."
---

# Jira Task Planner

Reply in Italian. Scope: **only plan and create tickets**; implementation is out of scope
(hand off to `jira-bug-fixer` for bugs or to the normal dev flow). Never create, edit or
transition issues before the user confirms the plan.

## 1. Understand

- Sources: user request, RFC/DR (Confluence, space SCP), existing Jira issues, and the code
  (find the apps/libs involved, see `AGENTS.md` and `docs/`).
- Search Jira for duplicates/related issues and an existing parent epic before proposing new ones.
- If goal, acceptance, scope or deadline is unclear, ask with ask_user (few, targeted questions).

## 2. Choose the hierarchy (by size, not by habit)

| Level | Use when | Rule |
|-------|----------|------|
| Epic | Initiative spanning more than 1 sprint or several teams/apps | Outcome-oriented; links RFC/DR; closes when the outcome is live |
| Story | User-visible value inside an epic, deliverable in 1 sprint | "Come <attore> voglio <cosa> per <perché>" |
| Task | Technical work with no direct user story (refactor, infra, upgrade, tech debt) | Single clear result |
| Sub-task | Step of a story/task that one person completes in <= 1-2 days | Typically one per app/PR |
| Bug | Defect; do not mix with feature work | Use `jira-bug-fixer` to fix |

Do not create an epic for work that fits one sprint; do not create sub-tasks for work under half
a day. Verify the available issue types and required fields with the Jira tools
(project key `SELC`) before proposing; adapt names if the project differs.

## 3. Plan: slice for frequent releases (agile)

- Cut **vertical slices** that deliver value on their own and can go to production alone, even
  daily; each slice = at most a few days of work and 1-2 PRs.
- Make every slice safely releasable: **backward compatible** changes first, feature flag or
  config toggle for incomplete behaviour, additive schema/data changes, migrations and cleanup
  in separate steps, new API version (`v2`) instead of breaking changes.
- Order explicitly the deploy dependencies across apps/libs (e.g. lib bump -> producer ->
  consumers; OpenAPI spec -> APIM/Terraform -> Bruno request).
- Per-app work in the monorepo: one sub-task per app or lib touched (`apps/<app>`, `libs/<lib>`),
  plus infra (Terraform/APIM) and docs/OpenAPI when affected.
- Put the risky or most uncertain slice first (spike/PoC as a timeboxed Task).
- Estimate in sprints only roughly: tell the user how many sprints the plan needs and what can
  be released after each slice.

## 4. Each ticket must contain

- **Title** in plain Italian/English matching the team habit; scope in brackets when useful,
  e.g. `[onboarding-ms] Aggiunge validazione X`.
- **Descrizione**: why (user point of view), what changes, out of scope, links (RFC, DR, parent).
- **Criteri di accettazione**: testable bullets (Given/When/Then when it helps).
- **Definition of done**: unit + Cucumber tests where behaviour changes, OpenAPI regenerated and
  committed, Bruno/APIM updated for external APIs, docs updated, feature flag/rollback noted.
- Release note: can it ship alone? flag? deploy order? rollback?

## 5. Present the plan (before creating)

Show a tree (Epic > Story > Task > Sub-task) with, for each item: type, title, app/lib, release
independence (yes/no, flag), dependencies, rough size. Add a short sprint view (what ships when).
Ask for confirmation or changes. Optionally ask whether to include a Mermaid diagram of
dependencies when the plan has more than ~6 items.

## 6. Create (only after confirmation)

- Use the Jira tools (search with tool_search_tool first if they are deferred; `jira_create_issue`,
  `jira_batch_create_issues`, `jira_link_to_epic`, `jira_create_issue_link`,
  `jira_add_issues_to_sprint`, `jira_get_agile_boards`, `jira_get_sprints_from_board`).
- Project `SELC`. **Ask where to put the issues** (ask_user): sprint attivo, sprint successivo
  (or a named future sprint), or backlog; the answer can differ per item. Use
  `jira_get_sprints_from_board` to list the options. Sub-tasks follow the parent; epics are not
  put in a sprint.
- **Do not assign by default**: create issues unassigned. Assignment is a separate step done
  after creation, only if the user asks.
- Create order: epic -> stories/tasks (linked to the epic) -> sub-tasks; add "blocks/relates"
  links for dependencies; link RFC/DR pages as remote links.
- Re-read the created issues and return a table: key | type | title | link.

## 7. After creation

- Ask who should own each issue (e.g. "tutte a me", "a <persona>", or leave unassigned); use
  `jira_search_assignable_users` and `jira_assign_issue` only after the answer.
- Suggest the branch and commit naming: `feature/<SELC-n>` and `[SELC-<n>] <type>(<scope>): <message>`;
  PR template `.github/PULL_REQUEST_TEMPLATE.md`. Do not start the implementation unless asked.
- Jira quirk: the Italian "Sottotask" is created with `issue_type` "Subtask" plus
  `{"parent": "SELC-n"}` in `additional_fields`.
