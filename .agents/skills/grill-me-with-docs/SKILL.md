---
name: grill-me-with-docs
description: >-
  Relentless pre-spec feature ideation interview that sharpens a desired feature
  in batched frontier rounds, records ubiquitous domain language in GLOSSARY.md
  and product trade-offs in docs/adr/, and hands off a structured Product Feature
  Brief to Grain without writing specs or implementation design.
---

# Grill Me With Docs (Product Feature Ideation)

Stress-test a feature idea through a structured, relentless interview until you and the user reach shared understanding — focusing strictly on desired product outcomes, actors, user journeys, and domain language while leaving all specification and implementation details to `grain`.

## Hard Boundaries

- **Desired features only.** Focus on user/operator outcomes, actors, user journeys, product-level expectations, explicit non-goals, and ubiquitous domain language.
- **Never edit specs or code, and never design Grain internals.** Do not modify `app.allium`, Grain Event Models, Clojure namespaces, Malli schemas, `deps.edn`, `scripts/lint_service_components.bb`, or tests — and do not design candidate commands, events, read models, processors, Starbase/WebMCP bindings, foundation protocols, or service-component ownership. All formal specification and implementation belong to `grain` (`elicit`, `event-model-elicit`, `decide-new-or-existing-service`, `grain-service`).
- **Protect Allium's authority.** `app.allium` is the sole behavioural specification. `GLOSSARY.md` holds pure domain vocabulary only, and `docs/adr/` holds high-level product/domain *why* trade-offs only.
- **Do not act beyond ideation.** When the design tree is settled, stop and present the **Product Feature Brief** for handoff — do not start specifying or building unless the user explicitly asks you to switch to `grain` / `elicit`.

## Procedure

### 1. Load References

Read these three reference files before asking your first question:

- [references/grilling.md](./references/grilling.md) — frontier-round interview loop, required batch format with numbered choices and recommendations, and Antigravity subagent fact-finding.
- [references/domain-modeling.md](./references/domain-modeling.md) — `GLOSSARY.md` and `docs/adr/` rules and strict separation from `app.allium`.
- [references/feature-ideation-lens.md](./references/feature-ideation-lens.md) — pure-product ideation lens, off-limits Grain details, and the **Product Feature Brief** handoff template.

### 2. Gather Product & Domain Facts First

Before asking the user anything, look up relevant product/domain facts yourself (directly or via an Antigravity `research` subagent):

1. Read `app.allium` for existing product behaviour, actors, entities, and contracts.
2. Read `GLOSSARY.md` and `docs/adr/` if they already exist.
3. Optionally check open `grain:feature` and `wayfinder:future` issues on `submergedstructure/grain` via `gh-axi` if the idea may overlap existing planned or deferred features.

Do **not** inspect `scripts/lint_service_components.bb`, `components/*-service`, or UI widget catalogs during ideation — keep the boundary clean. Never ask the user a factual question you can answer from product docs or `app.allium`.

### 3. Work the Design Tree in Frontier Rounds

Run the interview following [references/grilling.md](./references/grilling.md):

- Ask the entire current frontier of undecided questions in one **batched round**, each with **numbered answer choices** and a `➡️` recommendation worded so `yes` or a number works.
- Apply [references/feature-ideation-lens.md](./references/feature-ideation-lens.md) to probe outcomes, non-goals, actors, user journeys, product constraints, and vertical slicing — staying strictly above spec and implementation design.
- If the idea turns out to span multiple interconnected features or heavy fog, tell the user and recommend switching to `wayfinder` to chart a multi-session map.
- Apply [references/domain-modeling.md](./references/domain-modeling.md) throughout:
  - Challenge fuzzy or overloaded terms and check every term against `app.allium` and `GLOSSARY.md`.
  - Update `GLOSSARY.md` inline as soon as a domain term crystallizes.
  - Offer a product/domain ADR in `docs/adr/NNNN-<slug>.md` sparingly, only when all three ADR criteria hold.
- Recompute the frontier after each reply until every branch is settled and nothing is silently assumed.

### 4. Confirm and Hand Off to Grain

When the frontier is empty:

1. Confirm with the user that you have reached a shared understanding.
2. Output the structured **Product Feature Brief** defined in [references/feature-ideation-lens.md](./references/feature-ideation-lens.md).
3. Optionally offer to file the settled brief on `submergedstructure/grain` as a `grain:feature` issue (and any deferred spin-off ideas as `wayfinder:future` issues) — only create GitHub issues if the user says yes.
4. Point the user to `grain` (`elicit` + `event-model-elicit`, plus `decide-new-or-existing-service` if service ownership is unclear).
