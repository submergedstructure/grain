---
name: grill-me-with-docs
description: >-
  Relentless pre-spec feature ideation interview tailored to Grain that sharpens
  a feature idea in batched frontier rounds, records ubiquitous domain language
  in GLOSSARY.md and high-level boundary trade-offs in docs/adr/, and hands off
  a structured Grain Ideation Brief without writing specs or code.
---

# Grill Me With Docs (Grain Feature Ideation)

Stress-test a feature idea through a structured, relentless interview until you and the user reach shared understanding — thinking in Grain's conceptual model while keeping all specification and implementation details deferred to Grain's spec and build skills.

## Hard Boundaries

- **Feature ideation only.** Think in terms of actors, user intents, immutable domain happenings, information needs, live UI interactions, reactive/scheduled flows, and service boundaries.
- **Never edit specs or code.** Do not modify `app.allium`, Grain Event Models, Clojure namespaces, Malli schemas, `deps.edn`, `scripts/lint_service_components.bb`, or tests. Implementation and formal specification belong to `grain` (`elicit`, `event-model-elicit`, `decide-new-or-existing-service`, `grain-service`).
- **Protect Allium's authority.** `app.allium` is the sole behavioural specification. `GLOSSARY.md` holds pure domain vocabulary only, and `docs/adr/` holds high-level *why* trade-offs only.
- **Do not act beyond ideation.** When the design tree is settled, stop and present the **Grain Ideation Brief** for handoff — do not start specifying or building unless the user explicitly asks you to switch to `grain` / `elicit`.

## Procedure

### 1. Load References

Read these three reference files before asking your first question:

- [references/grilling.md](./references/grilling.md) — frontier-round interview loop, required batch format with numbered choices and recommendations, and Antigravity subagent fact-finding.
- [references/domain-modeling.md](./references/domain-modeling.md) — `GLOSSARY.md` and `docs/adr/` rules and strict separation from `app.allium`.
- [references/grain-ideation-lens.md](./references/grain-ideation-lens.md) — Grain conceptual lens, off-limits implementation details, and the **Grain Ideation Brief** handoff template.

### 2. Gather Workspace Facts First

Before asking the user anything, look up relevant facts yourself (directly or via an Antigravity `research` subagent):

1. Read `app.allium` for existing entities, actors, rules, surfaces, and contracts.
2. Read `scripts/lint_service_components.bb` for currently allowed `*-service` components.
3. Read `GLOSSARY.md` and `docs/adr/` if they already exist.
4. Inspect relevant `components/*-service` interfaces only as needed to verify existing capabilities and terminology.

Never ask the user a factual question you can answer from the repository or primary documentation.

### 3. Work the Design Tree in Frontier Rounds

Run the interview following [references/grilling.md](./references/grilling.md):

- Ask the entire current frontier of undecided questions in one **batched round**, each with **numbered answer choices** and a `➡️` recommendation worded so `yes` or a number works.
- Apply [references/grain-ideation-lens.md](./references/grain-ideation-lens.md) to probe actors, intents, domain happenings, information needs / live UI, automations, external capabilities, and service ownership — staying strictly above spec and code.
- Apply [references/domain-modeling.md](./references/domain-modeling.md) throughout:
  - Challenge fuzzy or overloaded terms and check every term against `app.allium` and `GLOSSARY.md`.
  - Update `GLOSSARY.md` inline as soon as a domain term crystallizes.
  - Offer an ADR in `docs/adr/NNNN-<slug>.md` sparingly, only when all three ADR criteria hold.
- Recompute the frontier after each reply until every branch is settled and nothing is silently assumed.

### 4. Confirm and Hand Off to Grain

When the frontier is empty:

1. Confirm with the user that you have reached a shared understanding.
2. Output the structured **Grain Ideation Brief** defined in [references/grain-ideation-lens.md](./references/grain-ideation-lens.md).
3. Point the user to the next Grain phase (`elicit` + `event-model-elicit` via `grain`, and `decide-new-or-existing-service` if a new service boundary was proposed).
