# Catalogue-backed Study Cards with per-Lemma Personal Notes and Known Lemma skips

Rather than carrying over manual flashcard creation and per-card suspension from the earlier prototype (`a20bf7f`), every **Study Card** is derived directly from an active curated **Lemma Profile** in the reference catalogue. **Personal Notes** and **Known Lemma** skips attach to the **Lemma** itself rather than to individual recall directions so **Learners** manage a single shared mental model across study sessions and the **Lemma** reference.

## Considered Options

- **Keep manual user-authored flashcards alongside catalogue Lemmas**: Rejected because it duplicates curated linguistic content, complicates catalogue updates and retirements, and adds authoring workflows unrelated to mastering the top-frequency Polish vocabulary.
- **Scope Personal Notes and Known Lemma skips separately per recall direction**: Rejected because it forces **Learners** to duplicate mnemonics between recognition and production cards and breaks a clean single-toggle experience on **Lemma** reference rows and **Lemma Profiles**.

## Consequences

- Updates to curated **Lemma Profiles** flow immediately into **Study Cards**, and retiring a **Lemma Profile** removes its cards from the **Study Queue** without requiring manual deck cleanup.
- Custom non-catalogue flashcards remain an explicit non-goal; any future custom deck feature must be modeled as a separate product capability rather than mixing free-form cards into the curated **Lemma** queue.
