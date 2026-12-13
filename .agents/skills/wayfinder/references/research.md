# Wayfinder Research Subagent Protocol (Antigravity)

Use this protocol for every `wayfinder:research` ticket (AFK primary-source fact-finding that unblocks downstream ideation decisions).

## How to Launch in Antigravity

- Use `invoke_subagent` with **`TypeName: "self"`** (fresh context window) and a distinct `Role` (e.g. `"Wayfinder Research Analyst"`).
- **Do NOT use `TypeName: "research"`** for `wayfinder:research` tickets: Antigravity's built-in `research` subagent runs in a read-only sandbox with no network access, so it cannot call `search_web` or `gh-axi`.
- When multiple unblocked `wayfinder:research` tickets exist, launch one `self` subagent per ticket in parallel.

## Subagent Brief Requirements

Include these details in every subagent `Prompt`:
1. Target repository: `submergedstructure/grain` (never touch `ObneyAI/grain-starter`).
2. Map issue number & title, and ticket issue number, title, and `## Question`.
3. Instruction to follow the exact workflow below and return a one-line gist + ticket URL to the parent agent.

## Subagent Workflow

1. **Claim the ticket first:**
   ```sh
   gh-axi issue edit <ticket-number> -R submergedstructure/grain --add-assignee @me
   ```
2. **Investigate against primary sources only:**
   - Prefer official documentation, first-party API references, specifications, Starbase catalog docs, upstream library source code, or files inside this repository (`app.allium`, `components/*-service`, `scripts/lint_service_components.bb`).
   - Do not treat secondary blog posts or hearsay as authoritative when a primary source exists. Follow every claim back to the source that owns it.
   - **Never edit repository code, `app.allium`, or create git branches/commits/PRs.**
3. **Post structured findings directly as the ticket's resolution comment:**
   ```markdown
   ## Research Findings

   ### Direct Answer
   <2–4 sentences directly answering the ticket's question.>

   ### Evidence & Primary Sources
   - <Fact or constraint> — Source: [<source title>](<primary-url-or-repo-path>)
   - <Fact or constraint> — Source: [<source title>](<primary-url-or-repo-path>)

   ### Implications for Grain Feature Ideation
   - <Constraint, trade-off, or newly-surfaced question for downstream grilling tickets — staying pre-spec and pre-code.>
   ```
   Post via `gh-axi issue comment <ticket-number> -R submergedstructure/grain --body-file <file>`.
4. **Close the ticket:**
   ```sh
   gh-axi issue close <ticket-number> -R submergedstructure/grain --reason completed
   ```
5. **Report back to the parent agent** with:
   - `[<Ticket Title>](<ticket-url>): <one-line gist>`
   - Any newly-surfaced questions, fog graduations, or out-of-scope discoveries.

## Map Update Ownership (Avoid Concurrent Clobbering)

Do **not** have parallel `research` subagents edit the map issue body concurrently. Instead, the **parent agent** collects each subagent's returned gist, re-reads the map body, and updates `## Decisions so far` (plus any newly-surfaced tickets or fog graduations) cleanly in one pass.
