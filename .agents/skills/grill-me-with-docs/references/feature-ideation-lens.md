# Feature Ideation Lens & Handoff

Use a pure product and user-behaviour lens to sharpen desired features — while leaving formal specification (`app.allium`, Grain Event Models) and implementation design (commands, events, read models, processors, Starbase/WebMCP, service ownership, Clojure, Malli, Datastar, Polylith) completely to `grain` and its downstream skills.

## How to Ideate Desired Features

Probe an idea along these product dimensions (only the ones relevant to the feature):

1. **Outcome & Explicit Non-Goals**
   - What concrete outcome becomes true for users or operators once this exists?
   - What adjacent capabilities belong to a later implementation step, a deferred future feature (`wayfinder:future`), or explicitly out of scope?

2. **Actors & Desired Journeys**
   - Who initiates actions or experiences the outcome (checking existing actors in `app.allium` such as `Visitor` or `Operator`)?
   - What are the core end-to-end user journeys?
   - At the product level, who is allowed to do what, and what rejection, permission, or failure experiences matter to users?

3. **Domain Concepts & Vocabulary**
   - What real-world concepts are involved, and how do they relate?
   - Use concrete domain scenarios to challenge fuzzy terms and settle ubiquitous language in `GLOSSARY.md` (deferring to canonical names already in `app.allium`).

4. **Product Constraints, Timing & External Touchpoints**
   - What user-visible expectations matter around visibility, immediacy, deadlines, reversals/corrections, or history?
   - Does the product rely on an external capability (e.g. email delivery, payments, third-party data) from a user/business standpoint — and what product constraints or compliance rules apply? *(Describe the user-facing need only; never design protocols, adapters, or providers.)*

5. **Vertical Slicing & Sequencing**
   - Is this small enough to specify and build as one coherent `grain` cycle?
   - If not, how should it slice vertically into ordered implementation steps: **walking skeleton first** (thinnest end-to-end feature that delivers real user value), then **incremental vertical capabilities** in dependency order, deferring **automations and polish** to later steps or `wayfinder:future`?

## Strictly Off-Limits During Ideation

Stop yourself if you drift into any of these — they belong to `grain` (`elicit`, `event-model-elicit`, `decide-new-or-existing-service`, `grain-service`):

- Writing or editing `app.allium` syntax (entities, `rule`, `surface`, `contract`, `@invariant`).
- Authoring `event_model.clj` or Grain trace links.
- Designing candidate commands, events, read models, projections, queries, todo processors, or periodic tasks.
- Choosing Malli schema shapes, Clojure namespaces, function names, Polylith brick layouts, SQL/cache storage details, Datastar signal syntax, Starbase/WebMCP component bindings, foundation protocols, or service-component ownership (`scripts/lint_service_components.bb`, `components/*-service`).
- Creating throwaway code spikes or prototypes.

If a subtle behavioural minutia (exact rounding, thresholds, timeouts) or technical question comes up that does not block product clarity, note it briefly under **Deferred to Grain** rather than designing it during ideation.

## Product Feature Brief (Handoff Template)

Use this structure as the body of every `grain:feature` GitHub issue emitted by `wayfinder` (and as the closing summary of `grill-me-with-docs`):

```markdown
## Outcome & User Value

<1–3 sentences: why this feature step exists and what concrete outcome becomes true for users or operators once it ships.>

## Actors & Desired Journeys

- **<Actor>**: <Core journey or capability in plain product language — what they want to accomplish, key happy-path expectation, and meaningful product-level rejection or edge expectations.>

## Scope & Explicit Non-Goals

- **In scope for this step:**
  - <Concrete product capability included in this vertical slice>
- **Out of scope / deferred:**
  - <Capability left to a later step, parked in `wayfinder:future`, or explicitly excluded>

## Step Order & Prerequisites

- **Builds on:** <Linked prerequisite `grain:feature` issue(s) mirroring `--add-blocked-by`, or "None (walking skeleton / standalone)">
- **Unlocks:** <Linked downstream `grain:feature` issue(s), or "None">

## Context & Settled Decisions

- **Map:** <Link to parent `wayfinder:map` issue, or "Single-session `grill-me-with-docs`">
- **Decisions:** <Links to relevant closed Wayfinder decision tickets, or "None">
- **Domain vocabulary (`GLOSSARY.md`):** <Added/referenced canonical terms, or "No changes">
- **Product trade-offs (`docs/adr/`):** <Links to relevant ADRs, or "No changes">

## Deferred to Grain

<!-- Optional: include only when specific behavioural edge cases or technical questions were consciously noticed and left to Grain -->

- <Detail intentionally left for `elicit`, `event-model-elicit`, or `decide-new-or-existing-service`>

## Next Step in Grain

Pass this feature brief to `grain`:
1. Run `elicit` to formalize behaviour in `app.allium` and `event-model-elicit` to design the Grain service topology (and `decide-new-or-existing-service` if service ownership is unclear).
2. Derive tests with `propagate` / `event-model-propagate` and implement with `grain-service`.
3. Close this `grain:feature` issue once verified and merged.
```
