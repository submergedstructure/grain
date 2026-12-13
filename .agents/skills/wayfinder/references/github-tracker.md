# Wayfinder GitHub Tracker (`submergedstructure/grain`)

All Wayfinder maps and decision tickets for this repository live as GitHub Issues in **`submergedstructure/grain`**. Prefer `gh-axi` for all GitHub operations, using `gh-axi api` for dependency-summary frontier queries.

## Hard Repo Guard

- **Always target `submergedstructure/grain`.** Pass `-R submergedstructure/grain` **after** the `gh-axi` subcommand on every mutating or listing command.
- **NEVER** create, edit, label, comment on, or close issues in `ObneyAI/grain-starter` (the upstream fork parent) or `mattpocock/skills`.
- Before the first write of a session, confirm the target repository is `submergedstructure/grain`.

## Labels

Only these four labels are used on Wayfinder maps and tickets (never triage or implementation labels):

- `wayfinder:map` — parent feature ideation map issue
- `wayfinder:grilling` — HITL grilling decision ticket
- `wayfinder:research` — AFK primary-source research ticket
- `wayfinder:task` — non-code prerequisite task unblocking a decision

## Wayfinding Operations

### Create the map

Write the map body to a temporary file or pipe via heredoc, then run:

```sh
gh-axi issue create -R submergedstructure/grain \
  --title "<Effort Title>" \
  --label "wayfinder:map" \
  --body-file /path/to/map-body.md
```

### Create a child ticket (Pass 1)

```sh
gh-axi issue create -R submergedstructure/grain \
  --title "<Decision Title>" \
  --label "wayfinder:grilling" \
  --body-file /path/to/ticket-body.md
```

Link newly created child tickets to the map as native GitHub sub-issues:

```sh
gh-axi issue subissue add <map-number> <child-1> <child-2> -R submergedstructure/grain
```

### Wire blocking edges (Pass 2)

Add native GitHub dependency edges after all child issue numbers exist:

```sh
gh-axi issue edit <blocked-child> -R submergedstructure/grain \
  --add-blocked-by <blocker-1> \
  --add-blocked-by <blocker-2>
```

Update any cross-references in ticket bodies with real issue numbers during this pass (never use placeholder numbers).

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

### Frontier query (open, unassigned, unblocked sub-issues in map order)

Use `gh-axi api` so GitHub's `issue_dependencies_summary.blocked_by` counts **open** blockers only (0 means startable):

```sh
gh-axi api /repos/submergedstructure/grain/issues/<map-number>/sub_issues \
  --paginate \
  --jq '.[] | select(.state == "open" and (.assignees | length) == 0 and .issue_dependencies_summary.blocked_by == 0) | {number, title, url: .html_url, labels: [.labels[].name]}'
```

To inspect open blockers on a single ticket:

```sh
gh-axi api /repos/submergedstructure/grain/issues/<ticket-number> \
  --jq '.issue_dependencies_summary.blocked_by'
```

### Claim a ticket (first write before work)

```sh
gh-axi issue edit <ticket-number> -R submergedstructure/grain --add-assignee @me
```

### Resolve a ticket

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
4. Append `- [<Ticket Title>](<ticket-url>): <one-line gist>` under `## Decisions so far` (and apply any fog / out-of-scope updates), then save:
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
3. Re-read the map body and add `- [<Ticket Title>](<ticket-url>): <gist and why it is out of scope>` under `## Out of scope` (NOT under `## Decisions so far`).
