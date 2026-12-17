# Interactive signed-out study preview with conservative sign-in migration

To let prospective **Learners** experience the Polish **Study Queue** and **Pronunciation Clip** ergonomics immediately without an account gate, signed-out visitors get an interactive local preview alongside a persistent notice prompting them to sign in to save progress or resume where they left off. When a visitor signs in via magic link, preview reviews and **Known Lemma** marks merge conservatively into their **Account**, importing only **Lemmas** that are still unstarted on the **Account** and never overwriting existing saved progress.

## Considered Options

- **Require sign-in before showing any Study Cards**: Rejected because it adds friction before a visitor can feel the spaced-repetition loop, audio playback, and **Lemma Glimpse** integration.
- **Discard preview activity on sign-in**: Rejected because **Learners** who try out their first several high-frequency **Lemmas** in preview would be forced to repeat them immediately after signing in.
- **Overwrite or replay preview activity onto existing Account schedules**: Rejected because a returning **Learner** who briefly uses a signed-out browser on a new device could accidentally clobber months of accumulated spaced-repetition history.

## Consequences

- **Personal Notes** and advanced scheduler settings remain sign-in-only to avoid complex text-merge or settings-conflict resolution during migration.
- First-time **Learners** get zero-loss onboarding from preview into their **Account**, while returning **Learners** are guaranteed that casual signed-out browsing can never degrade their saved schedules.
