---
name: wayfinder
description: >-
  Plan a large, multi-session Grain feature ideation effort as a shared map of
  decision tickets on GitHub Issues (submergedstructure/grain), resolving one
  decision at a time until the feature is clear enough to hand off to Grain.
---

# Wayfinder (Grain Feature Ideation)

When a feature idea is too large or foggy for a single `grill-me-with-docs` session, Wayfinder charts the unknowns as a **shared map** of **decision tickets** on GitHub Issues (`submergedstructure/grain`) and resolves them one at a time until the route to Grain specification is clear.

## Hard Boundaries

- **Ideation and decisions only — never build.** Each ticket resolves a product, domain, or Grain-boundary decision, never a slice of implementation work.
- **Never edit specs or code.** Do not modify `app.allium`, Grain Event Models, Clojure namespaces, Malli schemas, `deps.edn`, `scripts/lint_service_components.bb`, or tests, and do not build code prototypes or spikes. All formal specification and implementation happen later through `grain` (`elicit`, `event-model-elicit`, `decide-new-or-existing-service`, `grain-service`).
- **Protect Allium's authority.** Follow [../grill-me-with-docs/references/domain-modeling.md](../grill-me-with-docs/references/domain-modeling.md) so `GLOSSARY.md` stays pure domain vocabulary deferring to `app.allium`, and `docs/adr/` stays restricted to high-level *why* trade-offs.
- **Target `submergedstructure/grain` only.** Never file, comment on, label, or edit issues in `ObneyAI/grain-starter` or any other repository.

## Refer by Name

Every map and ticket has a human-readable **name** (its issue title). In everything the human reads — narration, round questions, `## Decisions so far`, and `## Out of scope` — always refer to it by its linked name (`[Ticket Title](url)`), never a bare `#42` list.

## References to Load

- [references/github-tracker.md](./references/github-tracker.md) — exact `gh-axi` commands, repo guard, sub-issues, native blocking, and frontier query for `submergedstructure/grain`.
- [references/research.md](./references/research.md) — Antigravity AFK background subagent protocol for `wayfinder:research` tickets.
- [../grill-me-with-docs/references/grilling.md](../grill-me-with-docs/references/grilling.md) — batched frontier-round HITL interview protocol with numbered choices and `➡️` recommendations.
- [../grill-me-with-docs/references/domain-modeling.md](../grill-me-with-docs/references/domain-modeling.md) — `GLOSSARY.md` / `docs/adr/` discipline and Allium separation.
- [../grill-me-with-docs/references/grain-ideation-lens.md](../grill-me-with-docs/references/grain-ideation-lens.md) — Grain conceptual lens and closing **Grain Ideation Brief** template.

## The Map

The map is a single GitHub issue in `submergedstructure/grain` labelled `wayfinder:map`. Its tickets are native GitHub **sub-issues** of the map.

The map is an **index**, not a store: each decision's full answer lives in its ticket's resolution comment; the map holds only a one-line gist + link under `## Decisions so far`. Open tickets are **not** listed in the map body — they are discovered via the open sub-issues / frontier query.

```markdown
## Destination

<1–2 lines: what clear Grain ideation outcome finishes this map (the feature scope and Grain Ideation Brief ready to hand into `elicit` and `event-model-elicit`).>

## Notes

- Target repo: `submergedstructure/grain`
- Scope: Pre-spec Grain feature ideation only (no `app.allium` or code edits).
- Consult: `wayfinder`, `grill-me-with-docs` references (`grilling.md`, `domain-modeling.md`, `grain-ideation-lens.md`).
- Standing preferences: <effort-specific constraints or focus areas>

## Decisions so far

<!-- One line per resolved ticket: gist + link to the closed ticket -->

- [<Closed ticket title>](<url>): <one-line gist of the resolved decision>

## Not yet specified

<!-- In-scope fog too coarse to ticket yet; graduates into tickets as the frontier advances -->

## Out of scope

<!-- Work consciously ruled beyond the destination; closed, never graduates -->
```

## Ticket Types

Every ticket is a sub-issue of the map with `## Question` in its body and **exactly one** `wayfinder:<type>` label (never triage or implementation labels):

- **`wayfinder:grilling`** *(HITL — default)*: A design/domain decision resolved through live batched-round grilling with the human, using [grilling.md](../grill-me-with-docs/references/grilling.md), [domain-modeling.md](../grill-me-with-docs/references/domain-modeling.md), and [grain-ideation-lens.md](../grill-me-with-docs/references/grain-ideation-lens.md). The agent never answers HITL questions on the user's behalf.
- **`wayfinder:research`** *(AFK)*: Primary-source fact-finding (docs, third-party APIs, Starbase catalog, existing repo/Grain capabilities) that a decision waits on. Resolved by a background Antigravity `self` subagent per [references/research.md](./references/research.md), posting structured findings directly on the GitHub issue (no throwaway git branches).
- **`wayfinder:task`** *(HITL or AFK)*: **Non-code** prerequisite work required to unblock a decision (e.g. verifying vendor sandbox limits, confirming legal/compliance constraints, gathering sample domain records). Never implementation or prototyping. Drive AFK if possible; otherwise hand the human a crisp checklist.

*(There is intentionally no `prototype` ticket type — code and UI spikes are outside feature ideation.)*

## Claiming, Blocking, and Frontier

- **Claim first:** Assign the ticket to `@me` before doing any work so concurrent sessions skip it.
- **Native blocking:** Wire dependencies with GitHub's native `--add-blocked-by` edges so the frontier is visible in GitHub's UI.
- **Frontier:** Open, unassigned sub-issues of the map with zero open blockers, in map order.

## Fog of War vs. Out of Scope

- **Ticket when** you can state the question sharply now, even if it is blocked by another ticket.
- **`## Not yet specified` (fog) when** the area is in scope toward the destination, but too coarse to phrase as sharp tickets until earlier decisions settle. Do not pre-slice fog into speculative tickets.
- **`## Out of scope` when** an area or existing ticket turns out to sit beyond the destination. Close any such ticket (`--reason not_planned`), add one line explaining why with a link under `## Out of scope`, and keep it out of `## Decisions so far`.

## Invocation Modes

Never resolve more than **one** HITL ticket per session. (Parallel AFK `wayfinder:research` subagents are the only exception.)

### Mode 1: Chart the Map

Triggered when the user invokes `wayfinder` with a loose, large feature idea.

1. **Load references and local Grain facts.** Read [references/github-tracker.md](./references/github-tracker.md), [grilling.md](../grill-me-with-docs/references/grilling.md), [domain-modeling.md](../grill-me-with-docs/references/domain-modeling.md), and [grain-ideation-lens.md](../grill-me-with-docs/references/grain-ideation-lens.md). Inspect `app.allium`, `scripts/lint_service_components.bb`, `GLOSSARY.md`, and `docs/adr/` (if present).
2. **Name the destination.** Grill in batched rounds (numbered choices + `➡️` recommendations) to pin down the exact feature ideation destination and scope boundary. Update `GLOSSARY.md` / offer ADRs inline if domain terms or hard-to-reverse boundaries settle.
3. **Map the frontier (breadth-first).** Grill breadth-first across the Grain ideation dimensions (actors/intents, domain happenings, live UI/views, automations, external capabilities, candidate service ownership) to surface the decision areas, dependencies, and fog.
   - **Check size:** If this surfaces no real fog and the whole feature fits cleanly in one session, **do not create a map** — tell the user and offer to finish directly with `grill-me-with-docs`.
4. **Create the map issue** (`wayfinder:map`) on `submergedstructure/grain` with `## Destination`, `## Notes`, empty `## Decisions so far`, sketched `## Not yet specified`, and any initial `## Out of scope`.
5. **Create tickets in two passes:**
   - **Pass 1:** Create each sharp ticket with its single `wayfinder:<type>` label and link all of them as sub-issues of the map.
   - **Pass 2:** Wire native `--add-blocked-by` edges and add any cross-references using real issue numbers (never placeholder `#<n>` references).
6. **Fire parallel `wayfinder:research` subagents.** For each unblocked `wayfinder:research` ticket just created, launch a background Antigravity `self` subagent following [references/research.md](./references/research.md). As subagents finish, record their one-line gists under `## Decisions so far` in the map body sequentially so concurrent writes never clobber each other.
7. **Stop.** Charting is one session's work; do not hand-resolve HITL tickets in the charting session. Present the linked map and frontier summary to the user.

### Mode 2: Work Through the Map

Triggered when the user invokes `wayfinder` with a map (URL, issue number, or title). A specific ticket is optional.

1. **Load references and the map** (low-res map body only — do not eagerly read every child ticket body).
2. **Select and claim the ticket.** Use the user-named ticket if given; otherwise run the frontier query in [references/github-tracker.md](./references/github-tracker.md) and pick the first open, unblocked, unassigned sub-issue. **Claim it immediately** (`--add-assignee @me`) before doing any work.
3. **Resolve according to its `wayfinder:<type>` label:**
   - Read the label (the ticket body never repeats the type).
   - Zoom related or closed tickets on demand only.
   - For `wayfinder:grilling`: run batched frontier rounds with numbered choices + `➡️` recommendations, updating `GLOSSARY.md` inline and offering ADRs sparingly per [domain-modeling.md](../grill-me-with-docs/references/domain-modeling.md).
   - For `wayfinder:research`: run [references/research.md](./references/research.md).
   - For `wayfinder:task`: execute AFK non-code prerequisite or give the human a precise checklist and wait for completion.
4. **Record the resolution:**
   - Post the settled answer as a comment on the ticket and close it (`--reason completed`).
   - Re-read the latest map body (another session may have edited it) and append `- [<Ticket Title>](<url>): <one-line gist>` under `## Decisions so far`.
5. **Advance the map:**
   - Create any newly-surfaced tickets and wire sub-issue + blocking edges in a second pass.
   - Graduate any newly-specifiable fog out of `## Not yet specified` into tickets (removing the graduated item from fog).
   - Close any ticket exposed as beyond the destination (`--reason not_planned`) and record it under `## Out of scope`.
   - Update or close any tickets invalidated by the new decision.
   - Launch background `self` subagents for any newly unblocked `wayfinder:research` tickets.
6. **Check for Destination Reached:**
   - If the open sub-issues list **and** `## Not yet specified` are both empty, confirm with the user that the map has reached its destination, post the closing **Grain Ideation Brief** (from [grain-ideation-lens.md](../grill-me-with-docs/references/grain-ideation-lens.md)) as a comment on the map issue, close the map if the user agrees, and point them to `grain` (`elicit`, `event-model-elicit`, and `decide-new-or-existing-service` if needed).
