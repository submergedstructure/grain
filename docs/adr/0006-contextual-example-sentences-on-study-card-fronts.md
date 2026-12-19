# Contextual Example Sentences on Study Card fronts using shared Sense examples

We upgrade every **Core Sense** and **Extended Sense** across the **Lemma** catalogue from plain usage patterns into self-contained **Example Sentences** with the inflected **Lemma** occurrence(s) explicitly marked, and display **Core Sense** **Example Sentences** directly on the front of both `PL → EN` (Polish only, inflected **Lemma** bolded) and `EN → PL` (inflected **Lemma** blanked with a uniform `___`, paired with the full English translation) **Study Cards**. Showing blanked Polish sentences on `EN → PL` fronts deliberately relaxes the previous zero-Polish-text production-front rule so **Learners** recall Polish **Lemmas** in realistic sentence context, while keeping headwords, obligatory reflexive `się`, **Inflection Classes**, **Principal Parts**, **Inflection Notes**, **Personal Notes**, and front audio strictly hidden.

## Considered Options

- **Keep `EN → PL` fronts strictly Polish-free**: Rejected because isolated English glosses make near-synonyms hard to disambiguate and miss the contextual memory cues (prepositions, case government, sentence rhythm) that real Polish sentences provide.
- **Leave reflexive `się` visible next to the blank on `EN → PL` fronts**: Rejected because showing `się` immediately narrows the answer to reflexive verbs; folding obligatory `się` into a single uniform `___` blank preserves genuine production recall.
- **Add separate flashcard-only example sentences alongside existing usage patterns**: Rejected because maintaining two parallel sets of Polish examples per **Sense** duplicates curation work across thousands of **Lemmas** and creates inconsistency between **Study Cards** and **Lemma Profiles**.
- **Infer bolded/blanked target words automatically at runtime without explicit marking**: Rejected because Polish stem changes, irregular forms, clitics, and inherently reflexive `się` make heuristic matching brittle and risk leaking unblanked target forms on `EN → PL` fronts.

## Consequences

- Curating and expanding the **Lemma** catalogue (both updating the existing top 1,000 **Lemmas** and future ranks 1,001–5,000 in issue `#14`) requires natural, self-contained **Example Sentences** with explicitly marked inflected **Lemma** spans across both **Core Senses** and **Extended Senses**.
- The marked **Example Sentences** serve as a single source of truth: bolded on `PL → EN` fronts, revealed **Study Card** backs, and full **Lemma Profiles**, and uniformly blanked on `EN → PL` fronts.
- `EN → PL` leak prevention shifts from "zero Polish text on the front" to "zero unblanked occurrences of the target **Lemma** (including obligatory `się`), zero inflection metadata, zero **Personal Notes**, and zero front audio."
