# Calendar-day Study Stream with persistent caught-up milestones and Learner settings pacing

The **Study Stream** spans the **Learner**'s current local calendar day rather than resetting on each browser visit, so returning to Study later the same day (or on another device when signed in) preserves a natural scroll-up history of everything studied today while landing directly on the active end of the stream. Once a **Learner** reaches **"All caught up for today"** after completing work in the current calendar day, that milestone stays visible in place as a chronological checkpoint—even when they choose **Study extra new cards** or **Review ahead**, or return later in the day when newly due cards arrive—accompanied by explicit continuation or return section titles and calm guidance encouraging realistic daily limits and consistent daily practice via **Learner settings** (where FSRS-6 tuning parameters are tucked behind a default-closed **Advanced** section).

## Considered Options

- **Keep Study Stream visit-scoped (ephemeral per page load)**: Rejected because reloading, checking a full **Lemma Profile**, or returning later in the afternoon erased the **Learner**'s sense of what they had already accomplished today and hid why extra or newly due cards were appearing.
- **Show an unbounded multi-day or all-time review feed in the Study Stream**: Rejected because daily spaced-repetition pacing resets on the **Learner**'s local calendar day; an unbounded feed blurs daily closure and turns the active study surface into an archive browser.
- **Replace or hide the "All caught up" box once the Learner continues or new cards come due**: Rejected because hiding the caught-up milestone removes the visible boundary between meeting today's goal and optional extra study (or later newly due reviews), weakening the reminder that steady daily limits are more time-efficient than cramming.
- **Keep FSRS-6 parameters (desired retention, maximum interval, custom weights) expanded beside everyday pacing settings**: Rejected because linking directly from daily-pacing advice into settings should steer **Learners** toward their daily new-card limit rather than inviting accidental changes to specialist FSRS-6 scheduling parameters.

## Consequences

- **Study Stream** history resets cleanly at the start of the **Learner**'s next local calendar day (configured timezone when signed in, browser local time in signed-out Study Preview), keeping daily study bounded and coherent.
- Earlier **"All caught up"** boxes remain read-only chronological milestones when superseded by continuation batches or later newly due reviews, while active continuation buttons appear only at the live caught-up end of the stream.
- **Learner settings** keeps everyday pacing controls immediately visible and guards specialist FSRS-6 tuning behind a default-closed **Advanced** section with an explicit FSRS-6 warning, remaining signed-in-only consistent with ADR `0004`.
