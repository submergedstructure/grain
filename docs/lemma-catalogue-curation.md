# Polish Lemma Catalogue Curation Workflow

This guide documents the repeatable 3-pass parallel curation workflow used to build, validate, and publish the Polish **Lemma Profile** catalogue from `top_5000_lemmas.tsv` without context rot or FreeDict/IPA leakage. It can be re-run for future catalogue expansions (such as ranks 1,001–5,000).

## Overview

All **Lemma Profiles** follow the behavioural contract in [`app.allium`](../app.allium) and the Malli schema in [`components/lemma-service/src/app/lemma_service/interface/schemas.clj`](../components/lemma-service/src/app/lemma_service/interface/schemas.clj).

- **Live catalogue resource:** `components/lemma-service/resources/lemma-service/top_1000_catalogue.edn`
- **Fast automated test fixture:** `components/lemma-service/resources/lemma-service/representative_catalogue.edn`
- **Local resumable checkpoint workspace (gitignored):** `storage/lemma-curation/<run-name>/`

## Step 1: Prepare Grounded Batch Inputs

Generate clean, FreeDict-free batch inputs and exact corpus **Surface Form** frequencies from the TSV:

```sh
bb scripts/lemma_catalogue_prepare.bb \
  --tsv /Users/jamiep/Documents/subtlex/outputs/top-5000-lemmas/top_5000_lemmas.tsv \
  --start-rank 1 \
  --end-rank 1000 \
  --batch-size 25 \
  --out-dir storage/lemma-curation/top-1000
```

This script:
- Discards `in_freedict` and `freedict_translations` completely.
- Preserves exact TSV ranks, canonical single-word Polish headwords (`:lemma`), and deterministic slugs (`:slug`).
- Computes exact integer corpus frequencies (`max(1, round(combined_occurrences * pct / 100))`) and selects 1–6 candidate **Surface Forms** with `pct >= 0.5%` (filtering out rare homograph/letter-name corpus noise such as `jak -> jaków` or `w -> wu`).
- Writes `index.edn` (all canonical slugs in scope), `ground_truth.edn`, `inputs/batch-01.edn`..`batch-NN.edn`, and `pilot/input.edn` (25 diverse calibration lemmas).

## Step 2: Pilot Calibration Batch

Before fanning out across the full rank range, run the 25-lemma `pilot/input.edn` batch through Pass 1 → Pass 2 → Pass 3 and inspect the output for:
- Plain-English A1–B2 learner tone and concise summaries.
- Clean separation between **Core Senses** (everyday A1–B2 usages) and **Extended Senses** (optional B2–C1 less common, formal, literary, specialized, colloquial, or secondary-POS usages).
- Inherently reflexive verbs (such as `bać się`, `starać się`, `dziać się`) displaying `<verb> się` in `:lemma` (and in cross-Lemma connection labels targeting them) while retaining their canonical single-word `:slug` and foregrounding `się` in `:summary`, `:grammar :reflexive-note`, and `:patterns`.
- Accurate Polish grammar cues (verb aspect, noun gender, case government, fleeting vowels, plural-only nouns) and zero FreeDict/IPA leakage.

Validate the pilot output after each pass:

```sh
bb scripts/lemma_catalogue_validate.bb \
  --input storage/lemma-curation/top-1000/pilot/pass3.edn \
  --expected-input storage/lemma-curation/top-1000/pilot/input.edn
```

## Step 3: Three-Pass Parallel Batch Execution

Process batches of 25 lemmas in parallel waves, writing each batch to its own resumable checkpoint file (`pass1/batch-XX.edn` → `pass2/batch-XX.edn` → `pass3/batch-XX.edn`) and validating each batch immediately after writing.

Check checkpoint progress at any time:

```sh
bb scripts/lemma_catalogue_merge.bb --work-dir storage/lemma-curation/top-1000 --status
```

### Editorial Rubric: Pass 1 (Core Profile Generation)

For each lemma in `inputs/batch-XX.edn`, produce a complete **Lemma Profile** map in `pass1/batch-XX.edn`:
- `:slug`, `:rank`: copy verbatim from input. Copy `:lemma` verbatim from input except for inherently reflexive verbs, which display `<verb> się` as `:lemma` while retaining the single-word `:slug`.
- `:summary`: one crisp plain-English glanceable line naming the core translation(s) and key grammatical takeaway. For inherently reflexive verbs (e.g. `bać`, `starać`, `dziać`), foreground `się` immediately (e.g. `"to be afraid of (bać się) — obligatory reflexive verb governing the genitive case"`).
- `:senses`: 1–3 everyday A1–B2 **Core Senses**, ordered by everyday usefulness and grouped naturally by learner `:pos`. Each sense has:
  - `:pos` in `{:verb :noun :adjective :adverb :preposition :pronoun :conjunction :particle :numeral :interjection :expression}`
  - `:gloss`: concise plain-English translation
  - `:when-to-use`: plain-English guidance on when to pick this meaning
  - `:patterns`: 1–2 natural Polish usage patterns (`{:polish "..." :english "..."}`)
  - `:register`: omit when neutral; only use `"colloquial"`, `"formal"`, `"literary"`, `"specialized"`, `"dated"`, `"slang"`, `"vulgar"`, `"ironic"`, or `"regional"` when genuinely marked.
- `:extended-senses`: set to `[]` in Pass 1 (Pass 2 owns Extended Sense evaluation).
- `:grammar`: POS-tailored Polish grammar essentials:
  - Verbs: always include `:verb-aspect` (`:imperfective`, `:perfective`, or `:biaspectual`), plus `:aspect-partner`, `:reflexive-note`, `:government`, and `:structural-note` where helpful.
  - Nouns: always include `:noun-gender` (`:masculine-personal`, `:masculine-animate`, `:masculine-inanimate`, `:feminine`, or `:neuter`), plus `:number-note` (uncountable, plural-only, suppletive plural) and `:structural-note` (fleeting vowels, locative shifts, animacy accusative).
  - Prepositions/adjectives/pronouns/adverbs/conjunctions/particles/numerals: include `:government` and/or `:structural-note`.
- `:pitfall`: optional English-speaker pitfall, false friend, or irregular stress note; omit when not genuinely helpful.
- `:surface-forms`: 1–6 forms copied **verbatim** (`:form` and exact `:frequency`) from the batch input, dropping any corpus homograph/noise form that does not belong to the lemma's valid senses, paired with a plain-English `:label` (e.g. `"I am afraid (present 1st sg, with 'się')"`).
- `:connections`: 0–3 high-value cross-**Lemma** links (`:aspect-partner`, `:confusable-contrast`, `:fixed-expression`), never targeting the profile itself, with `:in-catalogue` and `:target-slug` checked against `index.edn`.
- Strictly **zero** FreeDict text and **zero** IPA symbols.

### Editorial Rubric: Pass 2 (Extended Sense Review & Enrichment)

Review each Pass 1 batch (`pass1/batch-XX.edn`) and write `pass2/batch-XX.edn`:
- Evaluate whether each lemma has genuine B2–C1 **Extended Senses** (less common, formal, literary, specialized, colloquial/slang, idiomatic, or secondary-POS usages that would clutter Core Senses but help intermediate/advanced learners).
- Add 1–3 structured `:extended-senses` only where genuinely warranted; keep `:extended-senses []` when a lemma's everyday Core Senses already cover its useful meanings cleanly.
- Reject pure dictionary/corpus noise: single-letter names (`w` = letter W), SI/unit abbreviations (`w` = watt), and obscure unrelated homographs (`jak` = yak).
- Ensure zero gloss overlap between `:senses` and `:extended-senses`, and move any genuinely B2–C1/rarer sense out of `:senses` into `:extended-senses` if Pass 1 over-stuffed Core Senses.

### Editorial Rubric: Pass 3 (Quality & Cross-Catalogue Consistency Audit)

First run the cross-catalogue reciprocity audit across all completed Pass 2 batches:

```sh
bb scripts/lemma_catalogue_merge.bb \
  --work-dir storage/lemma-curation/top-1000 \
  --pass-dir storage/lemma-curation/top-1000/pass2 \
  --audit-reciprocity
```

Then review every Pass 2 batch in parallel to write `pass3/batch-XX.edn`:
- Verify Polish spelling, diacritics, grammar accuracy (verb aspect, noun gender, case government, inflection notes), and naturalness of every Polish example pattern.
- Verify uniform tone, concise summaries, clean Core vs. Extended separation, controlled register labels, and reflexive `się` foregrounding.
- Fix all one-sided in-catalogue `:aspect-partner` connections reported by the reciprocity audit so every in-catalogue aspect pair links reciprocally (`A ↔ B`).
- Confirm `:in-catalogue` and `:target-slug` match `index.edn` and zero self-links exist.

## Step 4: Merge, Validate, and Publish

Merge all Pass 3 batches into the live classpath EDN and run the full strict validator:

```sh
bb scripts/lemma_catalogue_merge.bb \
  --work-dir storage/lemma-curation/top-1000 \
  --out components/lemma-service/resources/lemma-service/top_1000_catalogue.edn

bb scripts/lemma_catalogue_validate.bb \
  --input components/lemma-service/resources/lemma-service/top_1000_catalogue.edn \
  --full
```

Load or refresh the live catalogue in an application context via the operator API:

```clojure
(require '[app.lemma-service.interface :as lemmas])
(lemmas/load-live-catalogue! ctx)
```

Verify with repository checks and Polylith tests:

```sh
allium check app.allium
./scripts/lint.sh
clojure -M:poly check
clj-kondo --lint bases components projects development
clojure -M:poly test :all
```
