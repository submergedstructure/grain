# Wayfinder GitHub Tracker (`submergedstructure/grain`)

All Wayfinder maps, ideation decision tickets, emitted `grain:feature` steps, and `wayfinder:future` ideas for this repository live as GitHub Issues in **`submergedstructure/grain`**. Prefer `gh-axi` for all GitHub operations, using `gh-axi api` for dependency-summary frontier queries.

## Hard Repo Guard

- **Always target `submergedstructure/grain`.** Pass `-R submergedstructure/grain` **after** the `gh-axi` subcommand on every mutating or listing command.
- **NEVER** create, edit, label, comment on, or close issues in `ObneyAI/grain-starter` (the upstream fork parent) or `mattpocock/skills`.
- Before the first write of a session, confirm the target repository is `submergedstructure/grain`.

## Labels

Only these six labels are used across Wayfinder ideation and its outputs (never triage or implementation-layer labels):

### Map & Ideation Sub-Issues
- `wayfinder:map` — parent app/initiative feature ideation map issue
- `wayfinder:grilling` — HITL grilling decision ticket (sub-issue of a map)
- `wayfinder:research` — AFK primary-source product/domain research ticket (sub-issue of a map)
- `wayfinder:task` — non-code prerequisite task unblocking a decision (sub-issue of a map)

### Standalone Output Issues (Not Sub-Issues of the Map)
- `grain:feature` — ready-to-spec vertical feature step queued for `grain` to specify, implement, and close
- `wayfinder:future` — deferred future feature idea to revisit in a later Wayfinder session

## Mode 1: Scan Existing Queues

Before charting a new map, scan open ready-to-spec features and deferred future ideas so you avoid duplication and can adopt relevant `wayfinder:future` issues:

```sh
gh-axi issue list -R submergedstructure/grain --state open --label "grain:feature" --limit 50
gh-axi issue list -R submergedstructure/grain --state open --label "wayfinder:future" --limit 50
```

When a new map adopts an existing `wayfinder:future` issue, comment with a link to the map and close it as completed:

```sh
gh-axi issue comment <future-number> -R submergedstructure/grain \
  --body "Adopted into Wayfinder map [<Map Title>](<map-url>)."
gh-axi issue close <future-number> -R submergedstructure/grain --reason completed
```

## Map & Ideation Ticket Operations (Modes 1 & 2)

### Create the map

Write the map body to a file, then run:

```sh
gh-axi issue create -R submergedstructure/grain \
  --title "<Initiative / Release Title>" \
  --label "wayfinder:map" \
  --body-file /path/to/map-body.md
```

### Create a child ideation ticket (Pass 1)

```sh
gh-axi issue create -R submergedstructure/grain \
  --title "<Decision Title>" \
  --label "wayfinder:grilling" \
  --body-file /path/to/ticket-body.md
```

Link newly created ideation tickets to the map as native GitHub sub-issues:

```sh
gh-axi issue subissue add <map-number> <child-1> <child-2> -R submergedstructure/grain
```

### Wire blocking edges (Pass 2)

Add native GitHub dependency edges after all issue numbers exist:

```sh
gh-axi issue edit <blocked-issue> -R submergedstructure/grain \
  --add-blocked-by <blocker-1> \
  --add-blocked-by <blocker-2>
```

Update any cross-references in issue bodies with real issue links during this pass (never use placeholder numbers).

### Read a map or ticket

- Low-res map body (without fetching every child):
  ```sh
  gh-axi issue view <map-number> -R submergedstructure/grain --full
  ```
- Zoom a ticket including its resolution comments:
  ```sh
  gh-axi issue view <ticket-number> -R submergedstructure/grain --comments --full
  ```
- List all sub-issues of a map:
  ```sh
  gh-axi issue subissue list <map-number> -R submergedstructure/grain
  ```

### Ideation frontier query (open, unassigned, unblocked sub-issues in map order)

Because emitted `grain:feature` and `wayfinder:future` issues are standalone (not sub-issues), the map's sub-issues contain ideation tickets only. Use `gh-axi api` so `issue_dependencies_summary.blocked_by` counts **open** blockers only (0 means startable):

```sh
gh-axi api /repos/submergedstructure/grain/issues/<map-number>/sub_issues \
  --paginate \
  --jq '.[] | select(.state == "open" and (.assignees | length) == 0 and .issue_dependencies_summary.blocked_by == 0) | {number, title, url: .html_url, labels: [.labels[].name]}'
```

To check whether any open sub-issues remain on a map (empty output + empty `## Not yet specified` = ready for Mode 3):

```sh
gh-axi api /repos/submergedstructure/grain/issues/<map-number>/sub_issues \
  --paginate \
  --jq '.[] | select(.state == "open") | {number, title, url: .html_url}'
```

To inspect open blockers on a single issue:

```sh
gh-axi api /repos/submergedstructure/grain/issues/<issue-number> \
  --jq '.issue_dependencies_summary.blocked_by'
```

### Claim an ideation ticket (first write before work)

```sh
gh-axi issue edit <ticket-number> -R submergedstructure/grain --add-assignee @me
```

### Resolve an ideation ticket

1. Post the resolution comment first (never rely on `close --comment` on an already-closed issue):
   ```sh
   gh-axi issue comment <ticket-number> -R submergedstructure/grain \
     --body-file /path/to/resolution.md
   ```
2. Close the ticket as completed:
   ```sh
   gh-axi issue close <ticket-number> -R submergedstructure/grain --reason completed
   ```
3. Re-read the current map body right before editing so concurrent sessions' updates are preserved:
   ```sh
   gh-axi issue view <map-number> -R submergedstructure/grain --fields body --full
   ```
4. Append `- [<Ticket Title>](<ticket-url>): <one-line gist>` under `## Decisions so far` (and apply any candidate-slice, fog, buffered future-feature, or out-of-scope updates), then save:
   ```sh
   gh-axi issue edit <map-number> -R submergedstructure/grain \
     --body-file /path/to/updated-map-body.md
   ```

### Rule a ticket out of scope

1. Post a brief comment explaining why it sits beyond the map's destination:
   ```sh
   gh-axi issue comment <ticket-number> -R submergedstructure/grain \
     --body "Ruled out of scope: <reason>."
   ```
2. Close as `not_planned`:
   ```sh
   gh-axi issue close <ticket-number> -R submergedstructure/grain --reason not_planned
   ```
3. Re-read the map body and add `- [<Ticket Title>](<ticket-url>): <gist and why it is out of scope>` under `## Out of scope` (NOT under `## Decisions so far` or `## Future features`).

## Mode 3: Emit `grain:feature` & `wayfinder:future` Issues

Create both output types as **standalone issues** — do **not** run `gh-axi issue subissue add` on them.

### Pass 1: Create standalone output issues

For each vertical implementation step (body formatted with the **Product Feature Brief** template):

```sh
gh-axi issue create -R submergedstructure/grain \
  --title "<Feature Step Title>" \
  --label "grain:feature" \
  --body-file /path/to/feature-brief.md
```

For each deferred future feature to revisit later:

```sh
gh-axi issue create -R submergedstructure/grain \
  --title "<Future Feature Title>" \
  --label "wayfinder:future" \
  --body-file /path/to/future-idea.md
```

### Pass 2: Wire step order (`--add-blocked-by`) and real links

1. Add native blocking edges between `grain:feature` issues (and any cross-map open `grain:feature` prerequisites):
   ```sh
   gh-axi issue edit <step-2-number> -R submergedstructure/grain \
     --add-blocked-by <step-1-number>
   ```
2. Update each `grain:feature` issue body so `## Step Order & Prerequisites` contains real linked issue titles and URLs:
   ```sh
   gh-axi issue edit <feature-number> -R submergedstructure/grain \
     --body-file /path/to/final-feature-brief.md
   ```
3. Re-read and update the map body with ordered `## Implementation steps` (linked `grain:feature` issues) and `## Future features` (linked `wayfinder:future` issues), then close the map:
   ```sh
   gh-axi issue edit <map-number> -R submergedstructure/grain \
     --body-file /path/to/closed-map-body.md
   gh-axi issue close <map-number> -R submergedstructure/grain --reason completed
   ```

### Query unblocked `grain:feature` issues ready for Grain

```sh
gh-axi api '/repos/submergedstructure/grain/issues?state=open&labels=grain:feature&per_page=100' \
  --paginate \
  --jq '.[] | select(.issue_dependencies_summary.blocked_by == 0) | {number, title, url: .html_url}'
```
