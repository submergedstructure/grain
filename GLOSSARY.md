# Domain Glossary

Plain-English ubiquitous language for this application. Behavioural rules,
attributes, and invariants live exclusively in `app.allium`.

## Language

**Learner**:
A person using the application to study Polish; every visitor to the
application is treated as a learner.
_Avoid_: User, student

**Lemma**:
A canonical Polish dictionary headword representing a family of inflected word
forms (for example, `być`).
_Avoid_: Root, base word, term

**Surface Form**:
A concrete inflected or variant spelling of a **Lemma** as it appears in Polish
text (for example, `jest`, `byłem`).
_Avoid_: Token, inflection, variant

**Lemma Profile**:
The learner-facing structured explanation of a **Lemma**'s meanings, Polish
grammar cues, everyday usage patterns, top **Surface Forms**, and related
**Lemmas**.
_Avoid_: Dictionary entry, word card, lexicon record

**Lemma Glimpse**:
A compact, context-preserving overlay showing a **Lemma**'s everyday **Core Senses**
without leaving the current view, with one-click expansion into the full **Lemma Profile**.
_Avoid_: Popup, preview card, tooltip, glanceable summary

**Sense**:
One distinct meaning and grammatical role of a **Lemma** under a specific part
of speech, classified as either a **Core Sense** or an **Extended Sense**.
_Avoid_: Translation, gloss, definition

**Core Sense**:
An everyday, high-frequency **Sense** of a **Lemma** displayed by default on
its **Lemma Profile**.
_Avoid_: Primary definition, basic translation

**Extended Sense**:
A less common, formal, literary, specialized, or secondary-part-of-speech
**Sense** of a **Lemma** hidden behind an optional learner reveal on its
**Lemma Profile**.
_Avoid_: Rare definition, extra note, obscure sense

**Pronunciation Clip**:
A short spoken Polish audio recording demonstrating how a **Lemma** or
**Surface Form** is pronounced.
_Avoid_: Audio file, sound, voice sample, TTS track
