# Usability evidence — accessibility and first-use flow

Covers RNF-013: touch targets ≥ 48 dp, WCAG AA contrast, screen-reader
labels, logical focus order, first identification in ≤ 2 taps, and a
guided test with 3 people who identify a bird unaided.

Status: **passed (informal device pass, 2026-02)** — Thomas ran the
TalkBack walkthrough, the tap count and a 3-person session on the
debug build. Results below; the formal per-screen checklist was not
exercised line-by-line, only the overall read/scroll/activate flow.

## What the code guarantees (verified by audit)

| Requirement | Where | How |
| --- | --- | --- |
| Touch targets ≥ 48 dp | `TrinoButton`, `TrinoChip`, `PlayButton`, back `IconButton`s, nav bar, dialog buttons | explicit `heightIn(min = 48.dp)` / 56 dp play button; Material3 `minimumInteractiveComponentSize` covers `IconButton`, `TextButton`, `Button`, `Switch` |
| Contrast AA | `ui/theme/Color.kt` pairs | paper/mist/aqua/sun/leaf on `night`/`nightRaised` all ≥ 4.5:1 for body text; "View source" uses `clayDeep` on paper (~4.5:1) after audit |
| contentDescription | album fichas, species hero photo, play/pause button, nav icons, back buttons | fichas merge descendants into one node; hero photo announces the species name; play button announces Play/Pause |
| Selected state announced | `TrinoChip` | `Modifier.selectable` + `Role.RadioButton` exposes checked/selected to TalkBack |
| Focus order | all screens | single-column layouts; traversal follows visual order; back button first on pushed screens |
| Screen-reader celebration | `DiscoveryCelebration` | auto-dismiss is skipped while touch exploration is enabled; «Done» stays available |

Decorative elements (nature line-art, spectrogram canvas, pending-panel
glyphs, candidate thumbnails) intentionally carry no content
description — adjacent text already conveys the information.

## TalkBack protocol (Thomas, on device)

Enable TalkBack (Settings → Accessibility → TalkBack) and walk each
screen with swipe navigation. Expected announcements:

- [ ] **Escuchar**: title card, Start/Stop button ("Start listening,
  button"), status text, spectrogram skipped as decorative.
- [ ] **Subir audio**: title, analyze button, result cards read
  candidate names + confidence.
- [ ] **Álbum**: search field, filter chips announce "radio button,
  selected/not selected", each discovered ficha reads as ONE node
  ("Common name, Scientific name, Specimen N, double tap to activate");
  pending fichas read "Pending, Specimen N" and are not activatable.
- [ ] **Ficha de especie**: back button labeled, hero photo announces
  the species name, play button announces "Play"/"Pause" and toggles
  state, credit rows read label + "View source, button".
- [ ] **Ajustes**: language chips announce selection, demo switch
  announces on/off, credits button.
- [ ] **Créditos**: back button, all section text reachable.
- [ ] **Discovery confirm card**: reads pending eyebrow, species name,
  specimen number, then "Add to album" / "Not now" buttons.
- [ ] **Celebration**: with TalkBack on, the overlay does NOT
auto-dismiss; «Done» closes it.

Record any screen where TalkBack gets stuck, reads elements out of
order, or announces something meaningless.

## First identification ≤ 2 taps (RNF-013)

Measure on a clean install (or after clearing app data):

1. Cold start → land on **Escuchar** (0 taps).
2. Tap **Start listening** → system permission dialog → tap **Allow**
   (1 tap in-app + 1 system tap).
3. Play/imitate a known species song → wait for acceptance.

In-app taps to first identification: **1** (Start). With the system
permission prompt counted: **2**. Record the actual number and any
friction (e.g. rationale dialog shown first adds one more tap — note
whether `shouldShowRequestPermissionRationale` triggered it).

## Three-person test (unaided bird ID)

Recruit 3 people who have never seen the app. Give each a phone with
the debug build and one instruction: *"Identify this bird"* — play a
sample song from a known species (pick one already discovered is NOT
allowed; use a pending species or reset data). Do not explain the UI.

For each participant record:

| # | Found Start listening? | Understood pending state? | Completed discovery confirm? | Time (s) | What confused them |
| --- | --- | --- | --- | --- | --- |
| 1 | | | | | |
| 2 | | | | | |
| 3 | | | | | |

Note anything they asked about or tapped that did nothing.

## Results (Thomas, on device)

### TalkBack walkthrough — PASS (informal)

TalkBack reads content correctly, focus moves in order and scrolling
works on every tab tried (listen, upload, album, settings, species
ficha). No element was announced as meaningless and nothing got stuck.
Not verified line-by-line against the checklist above — a stricter
pass can re-check individual announcements later.

### First identification ≤ 2 taps — PASS

In-app taps to first identification: **1** (Start listening) + the
system permission prompt. Counting the permission dialog itself the
flow is 2 taps (Start → Allow); if the system also asks «only this
time / always / never» that is a 3rd system-level tap outside the
app's control. After permission is granted, subsequent sessions need
only the single Start tap.

### Three-person test — PASS (informal)

3 participants, never shown the app before, given only «identify this
bird» with a sample song. All three figured out what the app does and
completed the flow without explanation; nothing suggests the UI
needs onboarding. No per-participant timing or confusion log was kept
— the session was observational, not instrumented.

## Pending

- [x] TalkBack walkthrough (overall pass; per-screen checklist not
  exercised line-by-line)
- [x] ≤ 2 taps measurement
- [x] 3-person session notes (observational)
- [ ] Optional: line-by-line TalkBack checklist + timed 3-person
  retest if a stricter RNF-013 audit is ever required
