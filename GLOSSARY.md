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
grammar cues, **Example Sentences**, top **Surface Forms**, and related
**Lemmas**.
_Avoid_: Dictionary entry, word card, lexicon record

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

**Example Sentence**:
A natural, self-contained Polish sentence paired with its full English
translation that illustrates a **Sense** of a **Lemma** and explicitly marks
the inflected **Lemma** occurrence(s) for bolding or blanking.
_Avoid_: Usage pattern, sample phrase, cloze sentence

**Pronunciation Clip**:
A short spoken Polish audio recording demonstrating how a **Lemma** or
**Surface Form** is pronounced.
_Avoid_: Audio file, sound, voice sample, TTS track

**Study Card**:
One directional spaced-repetition recall exercise derived from an active
**Lemma Profile**, testing either Polish-to-English recognition or
English-to-Polish production.
_Avoid_: Flashcard, word card, item

**Study Queue**:
The ordered sequence of due and newly introduced **Study Cards** awaiting review
by a **Learner**.
_Avoid_: Deck queue, review list

**Study Stream**:
The chronological, scrollable sequence of **Study Cards** completed during a
**Learner**'s current local calendar day—including caught-up milestones and
continuation sections—leading down to the active **Study Card** or current
caught-up summary.
_Avoid_: Session feed, card log, review timeline

**Known Lemma**:
A **Lemma** explicitly marked by a **Learner** as already known so its
**Study Cards** stay out of the **Study Queue** while preserving any prior
review history.
_Avoid_: Suspended card, archived card, ignored word

**Personal Note**:
A private **Learner**-authored mnemonic or reminder attached to a **Lemma** for
their own study.
_Avoid_: Card note, comment, annotation

**Inflection Guide**:
A tabbed Polish grammar reference presenting shared declension tables and verb
conjugation tables, with linkable sections that highlight the matching pattern
for a **Lemma**.
_Avoid_: Declension page, grammar sheet, paradigm table

**Inflection Class**:
The Polish declension or conjugation pattern assigned to an inflecting
**Lemma** (or to one of its inflecting parts of speech), linking directly to
the matching highlighted section of the **Inflection Guide**.
_Avoid_: Declension type, ending group, grammar tag

**Inflection Note**:
A concise, plain-English remark describing a **Lemma**'s specific inflectional
quirks (such as fleeting vowels, stem shifts, irregular forms, or plural-only
behaviour) without revealing its English meaning.
_Avoid_: Declension comment, ending remark, grammar caveat

**Principal Parts**:
The small set of diagnostic conjugated forms a **Learner** needs to remember
for a Polish verb **Lemma** in order to produce the rest of its paradigm.
_Avoid_: Verb forms, key forms, conjugation stems

**Learner Glossary**:
The public, curated in-app reference explaining Polish linguistic terminology
and application study concepts in plain English for **Learners**.
_Avoid_: Dictionary, help center, FAQ, domain glossary

**Glossary Entry**:
A single explained linguistic or study concept in the **Learner Glossary**,
distinct from a Polish **Lemma**.
_Avoid_: Glossary term, help article, tooltip, definition card
