# Grain Ideation Lens & Handoff

Use Grain's conceptual architecture to shape sharp, well-scoped feature ideas — while leaving formal specification (`app.allium`, Grain Event Models) and implementation (Clojure, Malli, Datastar, Polylith) completely to Grain's downstream skills.

## How to Think in Grain During Ideation

Probe a feature along these conceptual dimensions (only the ones relevant to the idea):

1. **Goal & Explicit Non-Goals**
   - What user or operator outcome does this deliver?
   - What adjacent capabilities are deliberately excluded for now?

2. **Actors & User Intents** *(future commands & Allium surfaces)*
   - Who initiates actions (e.g. `Visitor`, `Operator`, authenticated member, external webhook)?
   - What concrete intents can each actor express?
   - At the product level, who is authorized to perform each intent (account-scoped, tenant-scoped, operator-only)?
   - What high-level rejection/failure cases matter to users?

3. **Domain Happenings** *(future immutable events)*
   - What meaningful business facts occur as a result of those intents?
   - Grain is **event-sourced**: committed history is preserved, never deleted. If something can be undone, corrected, or revoked, think in terms of a compensating domain happening (e.g. "revoked", "superseded", "archived"), not "deleted from the database".

4. **Information Needs & Live UI** *(future read models, queries & Starbase views)*
   - What views, lists, summaries, or detail screens do actors need to make decisions?
   - Which views benefit from live reactivity when new domain events occur?
   - Can standard Starbase UI components (dialogs, forms, tables, tabs, etc.) cover the interaction, or is there an unusual UX requirement that would need careful justification later?
   - Should any interactive controls be exposed to browser agents (WebMCP) with explicit action allowlists and human confirmation policies?

5. **Automations & Time** *(future todo processors & periodic tasks)*
   - Should any domain happening automatically trigger a follow-up workflow or side effect?
   - Does anything need to happen on a recurring schedule per tenant (e.g. expirations, digests, reminders)?

6. **External Capabilities & Foundation Boundaries**
   - Does the feature need an external capability (email, payments, storage, search, notifications) that may target multiple providers (local dev vs. production)?
   - Grain models these as provider-neutral foundation protocols — during ideation, identify *what* capability is needed and what local-dev behaviour is expected, without designing Clojure protocols yet.

7. **Candidate Service Ownership**
   - Check `scripts/lint_service_components.bb` for currently approved services (currently `status-service`, `user-service`) and inspect their existing boundaries.
   - Ask whether this feature clearly fits an existing service or represents a distinct bounded context.
   - **Never approve or scaffold a new service during ideation.** If a new service boundary seems warranted, record it as a *candidate* and flag `decide-new-or-existing-service` as a required step before implementation.

## Strictly Off-Limits During Ideation

Stop yourself if you drift into any of these — they belong to later Grain phases:

- Writing or editing `app.allium` syntax (entities, `rule`, `surface`, `contract`, `@invariant`).
- Authoring `event_model.clj` or Grain trace links.
- Choosing Malli schema shapes, Clojure namespaces, function names, Polylith brick layouts, `defcommand`/`defevent`/`defread-model` declarations, SQL/cache storage details, Datastar signal syntax, or test suites.
- Creating throwaway code spikes or prototypes.

## Grain Ideation Brief (Handoff Template)

Output this structured brief when `grill-me-with-docs` concludes (or post it as the closing summary comment when a `wayfinder` map reaches its destination):

```markdown
## Grain Ideation Brief: <Feature Name>

### Goal & Non-Goals
- **Goal:** <1–2 sentences on the outcome>
- **Non-Goals:**
  - <Explicitly excluded item>

### Actors & Intents (Candidate Commands / Surfaces)
- **<Actor>**: <Intent> — <high-level authorization & key product expectation>

### Domain Happenings (Candidate Events)
- **<Past-tense business fact>**: <what changed in the domain; note compensating facts rather than deletion>

### Information Needs & Live UI (Candidate Read Models / Views)
- **<View / screen>**: <who sees it, what questions it answers, live-update need, Starbase / WebMCP notes if relevant>

### Automations & Time (Candidate Processors / Periodic Tasks)
- <Reactive trigger or per-tenant schedule, or "None">

### External Capabilities & Foundation Boundaries
- <Capability needed + local-dev vs. production expectations, or "None">

### Candidate Service Ownership
- <Existing service fit, or proposed new bounded context flagged for `decide-new-or-existing-service`>

### Domain Docs Updated
- `GLOSSARY.md`: <added/updated terms, or "No changes">
- `docs/adr/`: <links to new/updated ADRs, or "No changes">

### Recommended Next Step in Grain
1. <If proposing a new service> Run `decide-new-or-existing-service` to confirm service ownership.
2. Run `grain` → `elicit` (to formalize behaviour in `app.allium`) and `event-model-elicit` (to map the Grain Event Model topology).
3. Proceed through `propagate` and `grain-service` once behaviour and topology are validated.
```
