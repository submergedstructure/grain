# Domain Modeling (Grain + Allium Separation)

Actively sharpen the domain's ubiquitous language and capture hard-to-reverse boundary trade-offs during ideation — without encroaching on `app.allium` or Grain implementation details.

## Strict Separation from `app.allium`

This repository maintains exactly one Allium specification at `app.allium`. Preserve a clean division of responsibilities:

| Artifact | Owns | Must NEVER Contain |
| --- | --- | --- |
| `app.allium` | Canonical behavioural specification: entities, attributes, rules, preconditions, state transitions, durations, invariants, surfaces, contracts. | *(Read-only during ideation — edited later via `elicit` / `tend`.)* |
| `GLOSSARY.md` | Pure ubiquitous domain vocabulary: 1–2 sentence plain-English definitions of *what a concept IS* + `_Avoid_` synonyms. | Entity fields/types, rules, preconditions, state lifecycles, durations, invariants, commands/events/read-models, or Clojure/Malli/SQL details. |
| `docs/adr/NNNN-<slug>.md` | *Why* a hard-to-reverse, surprising product, domain-boundary, service-ownership, or capability trade-off was chosen (and what was rejected). | Restatements of Allium behavioural rules (*what*) or Clojure/Malli/SQL/Datastar implementation plans (*how*). |

### Rules for Deferring to `app.allium`

1. **Read `app.allium` first.** Before introducing or refining any domain term, check whether `app.allium` already names an entity, actor, surface, or contract for that concept (e.g. `Account`, `SignInLink`, `Operator`, `Visitor`).
2. **Defer to canonical Allium names.** Do not invent a competing synonym for a concept already established in `app.allium`.
3. **Surface conflicts explicitly.** If the user uses a term that collides with or redefines something in `app.allium` or `GLOSSARY.md`, call it out immediately in the grilling round and let the user decide whether they mean the existing concept or a distinct new one.
4. **Feed forward into `elicit` / `tend`.** Terms captured in `GLOSSARY.md` during ideation serve as settled vocabulary input when the user later formalizes behaviour in `app.allium`.

## File Layout (Created Lazily)

- `GLOSSARY.md` at the repository root — create only when the first domain term is resolved.
- `docs/adr/NNNN-<slug>.md` — create `docs/adr/` only when the first qualifying ADR is accepted by the user.

## Active Disciplines During Ideation

### 1. Challenge Against Existing Language

When the user uses a term that conflicts with `app.allium` or `GLOSSARY.md`, stop and ask immediately:
> "Your glossary defines **Account** as X (and `app.allium` models it as `Account`), but here you seem to mean a billing organization. Are those distinct concepts?"

### 2. Sharpen Fuzzy or Overloaded Terms

When a vague or overloaded word appears ("item", "record", "user", "entry", "status"), propose a precise domain term and list rejected synonyms under `_Avoid_`.

### 3. Stress-Test With Concrete Scenarios

Probe boundaries between concepts with concrete domain scenarios ("If a member leaves an organization while an invite is pending, is that still an **Invitation** or a revoked record?") to sharpen definitions — without writing Allium rules yet.

### 4. Update `GLOSSARY.md` Inline

When a domain term is settled, update `GLOSSARY.md` right away rather than batching at the end.

#### `GLOSSARY.md` Format

```markdown
# Domain Glossary

Plain-English ubiquitous language for this application. Behavioural rules,
attributes, and invariants live exclusively in `app.allium`.

## Language

**Workspace**:
A tenant-scoped collaborative environment owned by an organization where members
manage shared work.
_Avoid_: Project, team, account

**Invitation**:
An explicit offer granting a named email address permission to join a
**Workspace**.
_Avoid_: Request, link, token
```

**Glossary rules:**
- **Be opinionated.** Pick one canonical term and put rejected synonyms under `_Avoid_`.
- **Keep definitions tight.** 1–2 sentences max. Define *what it IS*, never fields, lifecycles, durations, or rules.
- **Bold cross-referenced terms** (`**Workspace**`) inside other definitions so relationships read naturally.
- **Domain concepts only.** Exclude general programming or Grain framework terms (`command`, `event`, `projection`, `read model`, `Malli`, `Datastar`, `tenant context`).
- **Group under subheadings** under `## Language` only when natural domain clusters emerge.

### 5. Offer ADRs Sparingly

Only offer to create an ADR when **all three** criteria are true:

1. **Hard to reverse:** Changing course later carries meaningful product, data-model, or boundary migration cost.
2. **Surprising without context:** A future contributor will ask "why on earth did they choose this?"
3. **Result of a real trade-off:** Genuine alternatives were evaluated and rejected for specific reasons.

If any criterion is missing, skip the ADR. Ask the user before creating one (or include it as a question in the round).

#### What Qualifies During Grain Feature Ideation

- **Bounded context & service ownership trade-offs:** Why a capability belongs inside an existing service vs. warrants proposing a new service boundary.
- **Product & domain scope boundaries:** Explicit non-goals or tenancy/ownership decisions that constrain future features ("Invitations are per-workspace only, never cross-organization").
- **External capability & integration boundaries:** Choosing an external dependency category or provider-neutral foundation boundary with lasting implications.
- **Rejected non-obvious product alternatives:** Decisions a future reader might otherwise try to re-litigate.

#### What Does NOT Qualify During Ideation

- Behavioural rules, validation limits, or expiry windows (belong in `app.allium`).
- Clojure, Malli, SQLite/Postgres, Datastar, or Polylith implementation choices (handled later by Grain skills).

#### ADR Format (`docs/adr/NNNN-<slug>.md`)

Scan `docs/adr/` for the highest numeric prefix and increment by 1 (`0001-...`, `0002-...`).

```markdown
# {Short title of the decision}

{1–3 sentences: the context, what we decided, and why.}

## Considered Options

<!-- Optional: include only when rejected alternatives are worth remembering -->

- **{Option A}**: {Why it was rejected.}
- **{Option B}**: {Why it was rejected.}

## Consequences

<!-- Optional: include only when non-obvious downstream effects matter -->

- {Downstream effect on future features, specs, or service boundaries.}
```

Keep ADRs short — a single crisp paragraph is ideal when optional sections aren't needed. When a later decision supersedes an existing ADR, write a new ADR listing the old decision under `Considered Options` and delete the superseded ADR file (Git preserves history).
