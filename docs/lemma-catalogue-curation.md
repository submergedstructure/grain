# Polish Lemma Catalogue Curation Workflow

This guide documents the repeatable 3-pass parallel curation workflow used to rank, curate, validate, archive, and publish the Polish **Lemma Profile** catalogue from **KWJP100** without context rot or FreeDict/IPA leakage. It can be re-run for future catalogue expansions (such as ranks 1,001–5,000).

## Corpus Source & Attribution

Frequency rankings and per-rank cumulative corpus coverage percentages are derived from **KWJP100** (*Korpus Współczesnego Języka Polskiego*, 2011–2020, Institute of Computer Science, Polish Academy of Sciences / IPI PAN), distributed via [`ipipan/kwjp100-varia`](https://github.com/ipipan/kwjp100-varia) under **[CC-BY 4.0](https://creativecommons.org/licenses/by/4.0/)**.

Locked ranking calibration:
- **Genre weights:** `60% fikcja` / `20% fakt` / `20% publicystyka` (up-weighting fiction to preserve conversational everyday Polish register)
- **Dispersion metric:** normalized `ARF` (`sum_g w_g * ARF_g / word_tokens_g`)
- **Mechanical filters:** excludes punctuation, digits, symbols, Roman numerals, abbreviations (`brev`), foreign/unknown/fragment tags (`xxs`, `xxx`, `frag`, `numcomp`), Morfeusz agglutinative verb-ending clitics (`aglt`), single-letter noise outside `{w, i, z, o, a, u}`, Morfeusz adverbial splits `tym` and `samo`, and capitalized proper nouns except whitelisted `Polska` and `Polak`; merges Morfeusz `siebie` into `się`.
- **Cumulative corpus coverage:** per-rank `1..n` percentage of running Polish word tokens on the same `60/20/20` genre distribution (excluding punctuation, digits, symbols, and `aglt`).

## Overview

All **Lemma Profiles** follow the behavioural contract in [`app.allium`](../app.allium) and the Malli schema in [`components/lemma-service/src/app/lemma_service/interface/schemas.clj`](../components/lemma-service/src/app/lemma_service/interface/schemas.clj).

- **Live catalogue resource:** `components/lemma-service/resources/lemma-service/top_1000_catalogue.edn`
- **Live audio clips:** `components/lemma-service/resources/lemma-service/audio/<slug>.wav`
- **Archived retired profiles & audio pool:** `archive/lemma-catalogue/retired_profiles.edn` and `archive/lemma-catalogue/audio/<slug>.wav`
- **Fast automated test fixture:** `components/lemma-service/resources/lemma-service/representative_catalogue.edn`
- **Local resumable checkpoint workspace (gitignored):** `storage/lemma-curation/<run-name>/`

## Step 1: Compute KWJP100 Ranking, Preserve Kept Profiles & Archive Retired Assets

Download the KWJP100 genre lemma frequency lists (`kwjp100-slowa-lemma-{fikcja,fakt,publicystyka}.csv.gz` from `ipipan/kwjp100-varia/freqlists/`) into `storage/lemma-curation/kwjp100-source/`, then run:

```sh
bb scripts/lemma_catalogue_kwjp100.bb \
  --kwjp-dir storage/lemma-curation/kwjp100-source \
  --out-dir storage/lemma-curation/kwjp100-top-1000 \
  --archive-audio
```

This script:
- Computes the dispersion-weighted, `60/20/20` `fikcja`-boosted KWJP100 ranking and exact per-rank `:cumulative-coverage` percentages.
- Preserves existing curated **Lemma Profiles** for kept **Lemmas** (`kept_profiles.edn`), updating `:rank`, `:cumulative-coverage`, and cross-catalogue `:connections` while uniformly omitting surface-form `:frequency` counts.
- Archives retired **Lemma Profiles** into `archive/lemma-catalogue/retired_profiles.edn` and moves their `.wav` **Pronunciation Clips** to `archive/lemma-catalogue/audio/` for future top-5,000 expansion.
- Writes `index.edn` (all 1,000 canonical slugs and coverage figures), `ground_truth.edn`, `calibration_report.md`, `inputs/batch-01.edn`..`batch-NN.edn` (newly entering lemmas in batches of 25), and `pilot/input.edn` (~20 diverse newly entering calibration lemmas).

## Step 2: Pilot Calibration Batch

Before fanning out across all newly entering lemmas, run `pilot/input.edn` through Pass 1 → Pass 2 → Pass 3 and inspect the output for:
- Plain-English A1–B2 learner tone and concise summaries.
- Clean separation between **Core Senses** (everyday A1–B2 usages) and **Extended Senses** (optional B2–C1 less common, formal, literary, specialized, colloquial, or secondary-POS usages).
- Inherently reflexive verbs (such as `bać się`, `uśmiechnąć się`, `pojawiać się`, `spodziewać się`, `przyglądać się`, `zdarzać się`, `odezwać się`) displaying `<verb> się` in `:lemma` (and in cross-Lemma connection labels targeting them) while retaining their canonical single-word `:slug` and foregrounding `się` in `:summary`, `:grammar :reflexive-note`, and marked **Example Sentences** (`:patterns`).
- 1–6 editorially chosen everyday **Surface Forms** (`{:form "..." :label "..."}`) with plain-English role labels and **no** `:frequency` counts.
- Natural, self-contained **Example Sentences** across every **Core Sense** and **Extended Sense** with every occurrence of the inflected **Lemma** (including obligatory `się` for inherently reflexive verbs) explicitly marked with `**...**`.
- Accurate Polish grammar cues (verb aspect, noun gender, case government, fleeting vowels, plural-only nouns), verified **Inflection Class**(es), verb **Principal Parts**, concise spoiler-free **Inflection Notes**, consolidated `:structural-note` fields, and zero FreeDict/IPA leakage.

Validate the pilot output after each pass:

```sh
bb scripts/lemma_catalogue_validate.bb \
  --input storage/lemma-curation/kwjp100-top-1000/pilot/pass3.edn \
  --expected-input storage/lemma-curation/kwjp100-top-1000/pilot/input.edn
```

## Step 3: Three-Pass Parallel Batch Execution

Process batches of 25 newly entering lemmas in parallel waves, writing each batch to its own resumable checkpoint file (`pass1/batch-XX.edn` → `pass2/batch-XX.edn` → `pass3/batch-XX.edn`) and validating each batch immediately after writing.

Check checkpoint progress at any time:

```sh
bb scripts/lemma_catalogue_merge.bb --work-dir storage/lemma-curation/kwjp100-top-1000 --status
```

### Editorial Rubric: Pass 1 (Core Profile Generation)

For each lemma in `inputs/batch-XX.edn`, produce a complete **Lemma Profile** map in `pass1/batch-XX.edn`:
- `:slug`, `:rank`, `:cumulative-coverage`: copy verbatim from input. Copy `:lemma` verbatim from input except for inherently reflexive verbs (`:inherently-reflexive? true`), which display `<verb> się` as `:lemma` while retaining the single-word `:slug`. Capitalized whitelisted proper nouns (`Polska`, `Polak`) keep their capitalized `:lemma` and lowercase `:slug`.
- `:summary`: one crisp plain-English glanceable line naming the core translation(s) and key grammatical takeaway. For inherently reflexive verbs (e.g. `bać`, `starać`, `dziać`), foreground `się` immediately (e.g. `"to be afraid of (bać się) — obligatory reflexive verb governing the genitive case"`).
- `:senses`: 1–3 everyday A1–B2 **Core Senses**, ordered by everyday usefulness and grouped naturally by learner `:pos`. Each sense has:
  - `:pos` in `{:verb :noun :adjective :adverb :preposition :pronoun :conjunction :particle :numeral :interjection :expression}`
  - `:gloss`: concise plain-English translation
  - `:when-to-use`: plain-English guidance on when to pick this meaning
  - `:patterns`: 1–2 natural, self-contained Polish **Example Sentences** (`{:polish "..." :english "..."}`) ending with terminal sentence punctuation (`.`, `!`, `?`, or `…`). Every occurrence of the inflected target **Lemma** in `:polish` **must** be explicitly wrapped in `**...**` (no spaces inside the markers, no stray `*`). Keep `:english` as a full, natural, unhighlighted English translation.
    - **Multiple occurrences:** mark **every** occurrence of the target **Lemma** in the sentence (e.g. `"**Nie**, to **nie** mój pies."`), so no unblanked leak can appear on `EN → PL` **Study Card** fronts.
    - **Inherently reflexive verbs (`<verb> się`):** mark the inflected verb **and** obligatory `się` inside `**...**`. Prefer adjacent word order where natural (`"**Boję się** pająków."`, `"Na niebie **pojawiły się** ciemne chmury."`), and when Polish word order separates `się` from the verb, mark both (`"Bardzo **podoba** mi **się** to miasto."`) so publish-time validation guarantees zero unblanked `się` leaks on `EN → PL` fronts (the renderer folds obligatory `się` into a single uniform `___` blank).
    - **Clitics (e.g. conditional `by`):** wrap the clitic form cleanly (`"Chciał**bym** pojechać nad morze."` or standalone `"**By** zdać egzamin, trzeba ćwiczyć."`).
  - `:register`: omit when neutral; only use `"colloquial"`, `"formal"`, `"literary"`, `"specialized"`, `"dated"`, `"slang"`, `"vulgar"`, `"ironic"`, or `"regional"` when genuinely marked.
- `:extended-senses`: set to `[]` in Pass 1 (Pass 2 owns Extended Sense evaluation).
- `:grammar`: POS-tailored Polish grammar essentials:
  - Verbs: always include `:verb-aspect` (`:imperfective`, `:perfective`, or `:biaspectual`), plus `:aspect-partner`, `:reflexive-note`, and `:government` where helpful. Every conjugating verb also requires `:inflection-classes`, `:principal-parts`, and `:inflection-note` (see **Inflection Metadata Rubric** below).
  - Nouns: always include `:noun-gender` (`:masculine-personal`, `:masculine-animate`, `:masculine-inanimate`, `:feminine`, or `:neuter`), `:inflection-classes`, `:inflection-note`, and non-duplicating `:number-note` / `:structural-note` where helpful.
  - Adjectives, pronouns, and numerals: include `:inflection-classes` (omitted only for invariable numerals/quantifiers such as `więcej`, `mało`, `pół`), `:inflection-note`, plus `:government` and non-inflectional `:structural-note` where helpful.
  - Purely non-inflecting parts of speech (`:adverb`, `:preposition`, `:conjunction`, `:particle`, `:interjection`, `:expression` with no inflecting Core Sense POS): omit `:inflection-classes`, `:principal-parts`, and `:inflection-note`, and keep `:government` and/or `:structural-note` where helpful.

#### Inflection Metadata Rubric (Required for All Inflecting Core POS Lemmas)

Every **Lemma** with at least one inflecting Core Sense `:pos` (`:noun`, `:adjective`, `:pronoun`, `:numeral`, or `:verb`) must ship with complete inflection metadata so `PL → EN` **Study Card** fronts, revealed backs, browse/search rows, and **Lemma Profiles** display accurate links into the five-tab **Inflection Guide**:

- `:inflection-classes`: vector of `{:class <id>}` maps (adding `:pos <inflecting-pos>` on every entry whenever a multi-POS Lemma lists more than one entry). Valid canonical target IDs match `app.lemma-service.interface.schemas/inflection-class-id`:
  - **Nouns**: `:noun-masc-personal`, `:noun-masc-personal-a` (`kolega`, `mężczyzna`, `tata`, `kierowca`), `:noun-masc-animate`, `:noun-masc-inanimate`, `:noun-fem-a`, `:noun-fem-i` (`pani`), `:noun-fem-consonant`, `:noun-neut-o-e`, `:noun-neut-e-nasal` (`imię`, `zwierzę`), `:noun-neut-um` (`centrum`, `muzeum`), `:noun-plural-only` (`drzwi`), or unlinked `:invariable` (strictly for indeclinable nouns/adjectives only, e.g. `ego`, `kakao`). Adjectival nouns (`polski`, `złoty`, `radny`, `znajomy`) link to `:adj-hard`, `:adj-velar`, or `:adj-soft`.
  - **Adjectives** (and ordinal numerals / adjectival pronouns): `:adj-hard` (`-y`), `:adj-velar` (`-ki` / `-gi`), `:adj-soft` (soft `-i`).
  - **Pronouns**: `:pron-personal-ja-ty`, `:pron-personal-on-ona-ono`, `:pron-personal-pl`, `:pron-reflexive`, `:pron-possessive`, `:pron-demonstrative`, `:pron-interrogative-relative`, `:pron-indefinite-negative`.
  - **Numerals**: `:num-jeden`, `:num-dwa` (`dwa`, `oba`), `:num-trzy-cztery`, `:num-piec-plus` (`pięć+` and indefinite quantifiers `wiele`, `kilka`, `ile`, `tyle`, `parę`), `:num-sto-plus`. Invariable numerals/quantifiers (`więcej`, `mało`, `pół`) omit `:inflection-classes` and carry an `:inflection-note`.
  - **Verbs**: `:verb-conj-1` (`-ę / -esz`), `:verb-conj-2` (`-ę / -isz, -ysz`), `:verb-conj-3-am` (`-am / -asz`, 3pl `-ają`), `:verb-conj-3-em` (`-em / -esz`, 3pl `-eją`), and the five core irregular families including prefixed derivatives: `:verb-irregular-byc`, `:verb-irregular-jesc`, `:verb-irregular-wiedziec`, `:verb-irregular-dac`, `:verb-irregular-isc`. Invariable impersonal predicates (`można`, `trzeba`, `wiadomo`, `widać`, `warto`) omit `:inflection-classes` and `:principal-parts` and carry an `:inflection-note`; defective classless verbs (`powinien`) omit `:inflection-classes` and carry `:principal-parts` + `:inflection-note`.
- `:principal-parts` (conjugating verbs only): map with required `:non-past-1sg` and `:non-past-2sg`, plus optional `:past-3sg-masc` and/or `:imperative-2sg` **only when non-predictable** from the infinitive/conjugation (stem shifts, `o → ó` imperatives, irregular forms). Inherently reflexive verbs (`<verb> się`) **must** retain `się` in every listed Principal Part (e.g. `{:non-past-1sg "boję się" :non-past-2sg "boisz się" :imperative-2sg "bój się"}`).
- `:inflection-note` (required on all inflecting Lemmas, <= 240 chars, target 1 crisp sentence): **strictly spoiler-free** Polish morphological summary shown directly on `PL → EN` Study Card fronts. **Never** include English translations, `= "..."` glosses, `"means ..."`, or English gloss words from the Lemma's senses—only Polish forms and grammatical terminology.
- **Consolidating `:structural-note` and `:number-note`**: move all pure conjugation, declension, fleeting-vowel, and stem-alternation remarks out of `:structural-note` into `:inflection-note`. Clear `:structural-note` when nothing non-inflectional remains, and retain only non-duplicating syntax, agreement, derivation, or usage remarks (for example polite 3rd-person agreement on `pan`/`pani` or fixed adverbial phrases like `po polsku`). Avoid repeating `:inflection-note` inside `:number-note`.
- `:pitfall`: optional English-speaker pitfall, false friend, or irregular stress note; omit when not genuinely helpful.
- `:surface-forms`: 1–6 editorially chosen everyday Polish inflected/variant forms (`{:form "..." :label "..."}`) with plain-English role labels (e.g. `{:form "boję" :label "I am afraid (present 1st sg; used with 'się')"}`). Omit `:frequency` uniformly across all regenerated profiles.
- `:connections`: 0–3 high-value cross-**Lemma** links (`:aspect-partner`, `:confusable-contrast`, `:fixed-expression`), never targeting the profile itself, with `:in-catalogue` and `:target-slug` checked against `index.edn`.
- Strictly **zero** FreeDict text and **zero** IPA symbols.

### Editorial Rubric: Pass 2 (Extended Sense Review & Enrichment)

Review each Pass 1 batch (`pass1/batch-XX.edn`) and write `pass2/batch-XX.edn`:
- Evaluate whether each lemma has genuine B2–C1 **Extended Senses** (less common, formal, literary, specialized, colloquial/slang, idiomatic, or secondary-POS usages that would clutter Core Senses but help intermediate/advanced learners), using the exact same self-contained **Example Sentence** and `**...**` target-Lemma marking rubric as Core Senses.
- Add 1–3 structured `:extended-senses` only where genuinely warranted; keep `:extended-senses []` when a lemma's everyday Core Senses already cover its useful meanings cleanly.
- Reject pure dictionary/corpus noise: single-letter names (`w` = letter W), SI/unit abbreviations (`w` = watt), and obscure unrelated homographs (`jak` = yak).
- Ensure zero gloss overlap between `:senses` and `:extended-senses`, and move any genuinely B2–C1/rarer sense out of `:senses` into `:extended-senses` if Pass 1 over-stuffed Core Senses.

### Editorial Rubric: Pass 3 (Quality & Cross-Catalogue Consistency Audit)

First run the cross-catalogue reciprocity audit across all completed Pass 2 batches:

```sh
bb scripts/lemma_catalogue_merge.bb \
  --work-dir storage/lemma-curation/kwjp100-top-1000 \
  --pass-dir storage/lemma-curation/kwjp100-top-1000/pass2 \
  --audit-reciprocity
```

Then review every Pass 2 batch in parallel to write `pass3/batch-XX.edn`:
- Verify Polish spelling, diacritics, grammar accuracy (verb aspect, noun gender, case government, Inflection Class targets, verb Principal Parts, and spoiler-free Inflection Notes), and naturalness of every **Example Sentence**.
- Verify that every **Core Sense** and **Extended Sense** **Example Sentence** is a complete self-contained sentence with exact `**...**` target-Lemma markers on every occurrence of the inflected **Lemma** (including obligatory `się` on inherently reflexive verbs) and zero unblanked leaks on `EN → PL` fronts.
- Verify that `:inflection-classes` match every inflecting Core Sense POS, every inherently reflexive verb retains `się` in all `:principal-parts`, `:inflection-note` contains zero English meaning leaks, and `:structural-note`/`:number-note` do not duplicate `:inflection-note`.
- Verify uniform tone, concise summaries, clean Core vs. Extended separation, controlled register labels, and reflexive `się` foregrounding.
- Fix all one-sided in-catalogue `:aspect-partner` connections reported by the reciprocity audit so every in-catalogue aspect pair links reciprocally (`A ↔ B`).
- Confirm `:in-catalogue` and `:target-slug` match `index.edn` and zero self-links exist.

## Step 4: Merge, Validate, and Publish

Merge kept profiles and all Pass 3 newly curated batches into the live classpath EDN and run the full strict validator:

```sh
bb scripts/lemma_catalogue_merge.bb \
  --work-dir storage/lemma-curation/kwjp100-top-1000 \
  --out components/lemma-service/resources/lemma-service/top_1000_catalogue.edn

bb scripts/lemma_catalogue_validate.bb \
  --input components/lemma-service/resources/lemma-service/top_1000_catalogue.edn \
  --full
```

Generate and audit matching 24 kHz mono 16-bit PCM `.wav` **Pronunciation Clips** for all newly entering **Lemmas** and commit them under `components/lemma-service/resources/lemma-service/audio/<slug>.wav` so 100% of active top-1,000 **Lemmas** have audio playback.

Load or refresh the live catalogue in an application context via the operator API (which publishes new and updated profiles and cleanly retires dropped slugs while preserving prior learner study history):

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
