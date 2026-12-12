# Starai rig: art and labelled pieces

This folder holds the art for Star's animated adult form: our own 2D puppet rig, built in code instead of Live2D. See `claude/plan-star-first.md` in the project, "Decisions 2026-12-11".

Nothing here goes into the app yet. Pieces are copied into the app only once they're approved and the rig code uses them.

## Folders

| Folder | What goes in it |
|---|---|
| `reference/` | Approved art used as reference only, never animated directly. |
| `base/` | One master picture per outfit, all in the same framing (top of head to mid-thigh, camera at chest height, straight on). Pieces are cut from these. The painter coat's face is her one shared face. |
| `parts/` | Pieces shared by every outfit: face, eyes, brows, mouths, hair, skin. |
| `outfits/<outfit>/` | Pieces that belong to one outfit: clothes, and arms or legs where clothes cover them. The folder name matches the outfit's key in `ai/Wardrobe.kt` (`painter_coat`, `cardigan`). |

## How pieces are named

`<area>_<piece>[_<side>][_<state>].png`, all lowercase, words joined with `_`.

- **area:** `head`, `face`, `eye`, `brow`, `mouth`, `hair`, `neck`, `torso`, `arm`, `hand`, `leg`, `foot`, `cloth`, `acc` (accessories such as earrings and bags).
- **side:** `l` or `r`, meaning **Star's own** left or right, not the viewer's.
- **state:** a variant of the same piece, for example `open`, `half`, `closed` for eyelids, or `a`, `i`, `u`, `e`, `o`, `closed` for mouth shapes.

Examples: `eye_white_l.png`, `eye_iris_l.png`, `eye_lid_l_closed.png`, `mouth_shape_a.png`, `hair_front_strand_3.png`, `arm_upper_r.png`, `acc_earring_star_l.png`.

## Rules for every piece

- PNG with a real transparent background (not white, not black).
- Same canvas size and position as the base picture, so every piece lines up when stacked. No cropping.
- Areas hidden behind other pieces are painted in (for example, the neck under the hair), so nothing shows a hole when a piece moves.
- Each piece is listed in `manifest.json` with what it is, what it sits on top of, where it turns from, and whether it's approved.

## Asset validation (permanent requirements, owner 2026-12-11)

These apply to every outfit, pose and animated accessory, now and in the future. `tools/validate_assets.py` checks them for every pose in `rig/index.json` (or the pose files named) and fails if any is broken; CI runs it, with `tools/check_rig.py`, on every pull request that touches `art/starai-rig` (`.github/workflows/rig-validate.yml`). A new pose names its approved original and the height below which the figure must be solid in its `validation` block.

1. **Interior artwork stays fully opaque.** Inside the figure, below the neck, no pixel of her may be see-through. (Above the neck, gaps between hair strands are real background.)
2. **Background removal never erases light details:** white trim, stripes, metallic and button highlights, pale stains. They are checked on their own, over black, against the approved original, so a hole can't hide behind a grey background.
3. **No duplicate artwork under animated accessories.** Whatever is drawn under a piece that moves on its own (earrings, bow, future accessories) must not contain a copy of it, or the copy shows as a ghost when it moves.
4. **Test at maximum displacement.** Every movable accessory and cloth region is moved to the largest swing its limits allow, both ways: nothing it uncovers may look like it, and no see-through pixel may open inside the figure.
5. **The assembled resting rig matches the approved original** (mean difference at most 1.0 on a 0–255 scale; at most 0.05% of pixels off by more than 24).
6. **Full-body previews on light and dark backgrounds**, not just face close-ups: the validator writes `previews/validate_<pose>_full.png` (rest and maximum displacement, light and dark), and every motion preview set includes a full-body light | dark render.
7. **Regenerating the assets must not bring a problem back.** The fixes live in the tools (`clean_under.py` keeps the interior solid with its own colour; `eyes.py build` writes only the face area it repairs; `secondary.py earrings` paints accessory copies out). Rebuild order: `cut_hair.py` → `clean_under.py` → `eyes.py build` → `secondary.py` (painter coat), `cardigan.py` (winter accessories) → `cardigan_face.py cut` → cloud job → `cardigan_face.py build` → `blink_lids.py cardigan` → `mouth_shapes.py cardigan` → `cardigan_face.py pose` → `validate_assets.py`. Checked 2026-12-11: a full rebuild in a scratch copy passes every requirement with the same numbers as the committed art.

## Status

Each piece in `manifest.json` has `"status"`:
- `draft`: made but not checked;
- `approved`: the owner said yes on the phone;
- `replaced`: superseded and kept only for history.

## Making pieces in the cloud

`tools/face_pieces.py` makes the face pieces listed in `tools/face_jobs.json`. Each piece is a patch: only its masked regions (eyes and brows, mouth, cheeks) are repainted by an OpenAI image edit. Everything else comes from the master unchanged, so every piece lines up exactly.

It runs in GitHub Actions (`.github/workflows/rig-art.yml`) whenever a branch named `rig-art-run/...` is pushed with changes under `tools/`. To make pieces, put what to run in `tools/run_pieces.txt` (piece names, or `--jobs hair_jobs.json`); without that file nothing paid runs, and the file is removed after the run. The results are committed back to the same branch.

## The rig: pose, physics, presets, body, blinking, talking and secondary physics

The rig is kept in separate parts under `rig/`, apart from the art and from the renderer:

| File | What it holds | Changes when |
|---|---|---|
| `rig/index.json` | which pose, physics, presets and body file to load; the default preset (`indoor_idle`, locked by the owner); how long a preset switch blends (`transition_seconds`); motion levels; test backgrounds | rarely |
| `rig/poses/<outfit>_<pose>.json` | the art files, draw order (back to front), what each piece is attached to, its `pivot` (canvas pixels) and the shape of its bend; `body`: which parts of the body art are head, torso and shoulders; `views`: preview framings | a new pose or outfit gets its own file |
| `rig/physics/hair.json` | each piece's own spring (`freq`, `damping`; the bangs also have a `tip_spring`); how strongly the hair feels the head moving (`body_coupling.gain`, a piece's `inertia`) | only to tune how the hair itself behaves; one entry per piece |
| `rig/physics/secondary.json` | each accessory's and clothing region's own spring (earrings, bow loops and tails, coat panels and sleeves), each with a `class` | to tune how an accessory or fabric behaves |
| `rig/presets/<name>.json` | what pushes the hair, and each piece's gain and delay; `response_by_class`: the same for secondary pieces, by class | to tune or add a preset |
| `rig/body/body.json` | breathing (rhythm, depth, how far the torso, shoulders and head rise) and the slow lean from the hips; the soft spring the head rides on | to tune breathing; the same under every hair preset |
| `rig/face/talk.json` | talking: the syllable flap, step lengths, how often `oo` and `wide` come, voice-level thresholds, pauses | to tune talking |
| `rig/face/blink.json` | blinking: the eye states in a blink and how long each shows, the irregular gaps between blinks, how often a double blink happens | to tune blinking |

A new pose or outfit brings its own art, pivots and bend shapes, uses the same piece ids, and inherits the shared physics and presets with no engine change.

**How a piece moves.** It swings about its pivot by an angle from its damped spring. It bends rather than turning stiffly: there is no movement for `start` pixels from the pivot, growing to full over `length` pixels (`curve` above 1 keeps more of the movement near the tips). The center bangs also have a quicker tip spring that flexes only their outer part (`tip_bend.from` onwards), so their tips move while the roots stay anchored.

**Presets (approved 2026-12-11):**
- `indoor_idle` (default): no wind. Each piece drifts slightly on its own, out of step with the others, and now and then she shifts her weight: a short push either way that every piece feels with its own delay, then settles. Averages to zero. The ahoge has the most independent spring; the bangs move mostly at the tips; the front locks and side tufts move slightly with their own timing; the crown stays still.
- `outdoor_breeze`: a gentle breeze with occasional stronger gusts. The ahoge reacts first and most, the side tufts more than the bangs, each piece with its own delay, settling after each gust. These values reproduce the approved preview exactly.

Each preset's gusts or weight shifts have a `preview_schedule` (fixed times, used for the preview videos) and `live` settings (random spacing and strength, how the app makes them while running).

**Switching presets** blends what pushes the hair from the old preset to the new one over `transition_seconds` (2.5 s). The springs keep running (angle and speed are never reset), and a switch that interrupts an unfinished blend starts from where things are, so nothing snaps. Checked by `tools/check_rig.py`: during switches (including one mid-gust, and switching back and forth every 1.3 s) no piece moves more between two frames than it does with either preset alone.

**Breathing and torso (body system, 2026-12-11):** breathing lifts the torso about 1.8 px at its top (shoulders 0.3 px more), fading to nothing at the waist; hips, hands and legs stay still. Inhale, slower exhale, a short rest, about 4.6 s per breath, each breath a little different. A very slow lean from the hips (about 0.1°) sways the torso. The head (face, crown, hair pieces and earrings) moves as one rigid piece riding on the torso through a soft spring, so the face cannot distort; the neck and collar blend between the two. The coat stretches at most 0.8%. The hair pieces turn and move with the head, and their springs feel its movement (each strand's weight lags a little when its root moves), so the hair responds to breathing and sway on its own: about 0.1–0.3° on top of the preset, less on the bangs' roots (`inertia` 0.3), most on the ahoge (`inertia` 2).

**Blinking (2026-12-11, modelled on the other Star app):** the open eyes are in the body art; three lid states are patches drawn over them, under the hair, only while a blink is under way (a pose layer with `"state": ["eyes", "half"]` is drawn only in that state): `closing` (02, the upper lid just covers the iris highlight, about a quarter of the iris), `half` (03, the lid edge across the middle of the iris) and `closed` (04, one crescent lash low in the opening). A blink goes 02 → 03 → 04 → 03 → 02 at 60 ms a step (300 ms), then open: the same cycle and timing as the other Star app's approved blink (heytylo-png/star-app-2-live, "pass 4b"), which the owner gave as the reference. Gaps between blinks stay irregular (median about 4.2 s, 2–9 s, about 15 a minute), about one in six doubled, on their own random clock (blink starts spread evenly over the breath, checked by `tools/check_rig.py`).

**Blink lids (`tools/blink_lids.py`):** adapted from that app's lid painter (`scripts/paint-blink-lids.py`): the lids are painted onto her own open eyes (traced outlines in the script), nothing copied from another picture. Skin under a lid is a screened-Poisson fill from her own skin around the opening, toned from the lid band above to the cheek below, with a soft lid shadow; in 02 and 03 her dark upper lash is moved down onto the new lid edge as one tapered stroke (her own thickness, thick outside, fine inside; her outer flick kept), with a soft contact shadow under it, and the iris and white below are her own pixels; in 04 the whole opening becomes skin and one tapered crescent lash with a small outer flick is painted low in it. The lid edges go from her open lid line toward the closed line, so the lash flattens as it falls. Brows, creases and everything outside the openings are untouched. Run after `tools/eyes.py build`.

**Talking (2026-12-11, modelled on the other Star app):** while she speaks, the mouth flaps one syllable at a time, small → peak → small → closed, 90–120 ms a step; the peak is `open`, about one in eight `oo`, and on excited lines (two or more "!", or one "!" with a SHOUTED word) sometimes `wide`; this is the other app's talking mouth (`star-app-2-live`, ANIMATION.md "Idle talking mouth", `rai-motion.ts`). Once the real voice level is known (ElevenLabs), silence holds the mouth closed and quiet speech opens it only to `small`; without it (previews) punctuation pauses with the mouth closed. Blinks wait while she speaks, then one comes soon after. Settings: `rig/face/talk.json`. Shapes (`tools/mouth_shapes.py`): `closed` is her resting mouth; `open`, `oo` and `wide` are her approved talk pieces (`face_mouth_talk_e`, `_talk_u`, `_talk_a`) with only the mouth lifted out (edges un-mixed) and scaled to the reference's proportions on her face; `small` is the open mouth flattened to a lens; each sits on her face with the closed lip line painted out under it, opening down from her lip line. `render_rig.py --say "line" --say-at 1.0` speaks a line; `--mouth-track` drives the mouth from a list of times and shapes.

**Eye strands (`tools/eyes.py`):** bang strands that cross her brows and eyelids had been left in the body layer by the hair cut. `eyes.py prep` finds them (thin dark lines that aren't part of a long, nearly flat line like a brow or crease; hair masses left alone) in the body and in the half/closed eyes, and writes tight masks around them; the cloud job `tools/eye_jobs.json` paints only inside those masks; `eyes.py build` takes the painting over skin, continues brows and creases straight through the gaps, moves the strands into the hair piece they belong to (edges un-mixed, V2 standard) and makes the blink patches. Run after `clean_under.py`. (A first try that let the cloud repaint the whole eye band redrew her eyes and brows, so the masks are kept tight.)

**Secondary physics (rig stage 6, 2026-12-11, to the owner's stage 6 diagram):** accessories and clothing have their own springs (`rig/physics/secondary.json`) and presets push them by class (`earring`, `bow_loop`, `bow_tail`, `coat_hem`, `coat_sleeve`), so a future pose or outfit reuses them by naming its pieces' classes.
- *Earrings:* each swings rigidly (`"rigid": true`: every pixel turns by the same angle, so the star never bends) about the point where it hangs from the ear (`pivot`), riding on the head and feeling its movement like the hair. Settles in about half a second. Depth follows the master: in front of the locks and crown hair behind them, under the bangs and ahoge. Their own copy under them (body, crown, front locks) is painted out so a swing leaves no ghost (`tools/secondary.py earrings`).
- *Bow:* the knot is anchored to the collar (`"parent": "torso"`: carried by the torso at its `anchor`, within 0.04 px of the collar under it, no swing). Loops and tails are cut exactly from the master (so at rest they are the original), each extended a few pixels under the knot (tails also under their loop), and swing about the knot, bending like ribbon; loops are stiffer and quicker than tails. The knit hidden under them is rebuilt as its own layer (`outfits/painter_coat/bow_under.png`): the ribs run vertically, so each column continues the knit below the bow, with shading between the knit above and below.
- *Coat (heavy wool):* the lower front panels and the sleeves sway sideways as a slow, well damped shear inside the body art (pose `cloth`; masks from `tools/secondary.py cloth`). Horizontal lines keep their length (no stretch along any row), straight seams stay straight (tilt under 2°), pockets, stains and stitching move with the cloth; collar, chest and buttons above the panels never move; each cuff moves as one block with its buttons (the verdigris one stays on its cuff). Her hands stay in front. What a moving edge uncovers continues what lies beside it in the same row (the skirt beside the front edges, background outside), at most a few pixels.
- *Ranges* (largest swing, checked over five live minutes by `tools/check_rig.py secondary`): indoor idle: earrings ~3°, loops ~1.5°, tails ~5°, coat hem ~2 px, sleeve ends ~1 px; outdoor breeze: earrings ~5°, loops ~2.7°, tails ~10°, hem ~4 px, sleeve ends ~1.5 px; reduced: at most about 1° (tails 1.5°), every spring damped to at least 0.71 (`secondary_amplitude` 0.85 on top of the reduced amplitude); off: all at rest.
- The body layer's pale enclosed parts below the neck (skirt stripes, button highlights, the verdigris button's shine) had been made partly transparent by the background removal, which showed on dark backgrounds once the whole figure was in view; fixed in `clean_under.py` (`rigutil.interior_keep`) and applied with `tools/secondary.py solid`.

**Winter cardigan (rig stage 7, draft, static; 2026-12-11):** `rig/poses/cardigan_front.json`, built by `tools/cardigan.py` from the approved master `base/base_cardigan.png` (nothing regenerated). The owner's draft pack (starai_winter_rig_v1_draft) guided the pieces, their order, attachment points and occluders; its own base is a different, regenerated full-body picture, so the owner chose the approved master instead.
- Moving pieces, cut exactly from the master: earrings (rigid, from the earlobe), bow knot / loops / tails (as on the coat), star pendant (rigid, from its bail), satchel (rigid, from the ring where the strap hooks on) and red and cream tassels (rigid caps, soft strands). Static: strap, chain, belt and buckles stay in the body.
- In front of them (copied from the master): her right forearm and hand (over the satchel and tassels), the strap's end (over the satchel where it hooks on), and the hair over the earring hooks.
- Hidden areas rebuilt: ribbed knit under the bow and pendant (ribs continued from the knit below, skipping strap, chain and bow; the chain's line continued behind the bow tails); under the earrings painted in; under the satchel and tassels each pixel copies its nearest solid or empty neighbour (background shows where the bag hung out past her). The satchel continues under her arm and behind the tassels, and the tassels under her arm.
- The body's background removal keeps the cardigan's thin dark outline where light knit meets the grey (`figure_alpha(..., keep_outline=True)`); the painter coat's approved edges are unchanged.
- Proposed largest swings (validated, not yet animated): pendant 4°, satchel 1°, tassels 10°; earrings and bow as on the coat.
- Hair, eyes and mouth are still part of the body: the cardigan's face is drawn differently from the painter coat's (hair strand by strand, slightly smaller and shifted), so the shared pieces don't fit; the owner decides how before animation.
- Approval sheet: `previews/cardigan_static_assembly.png` (master vs assembled rest on light and dark; body with hidden areas; pieces and attachment points; every piece at its largest swing). All asset requirements pass (rest: mean 0.607, 229 pixels off by more than 24).

**Winter cardigan animation (rig stage 7b, draft; 2026-12-12):** `tools/cardigan_face.py` (cut → cloud job → build → pose) gives the cardigan its own face rig, preserving its approved face, hairstyle and expression (nothing transplanted from the coat):
- Hair cut by the coat's standards (the owner's segmentation diagram, watershed cuts on the dark lines between strands, soft overlaps, same seven pieces and bend shapes, pivots at each piece's root). Her eyes (whites, iris, lashes up to the lash line) and brows (traced) stay out, so the bang strands that cross her brows and run between her eyes move with the bangs.
- What lies under the moving hair: one tight-mask cloud job (`tools/cardigan_hair_jobs.json`, run on a `rig-art-run/` branch) painted forehead, temples, the brows and lids under the strands, inner hair and background; merged only where the pieces cover (brows continued along their direction, grey ghosts cleared, original hair kept under seams where hair lies beneath). Under the pieces' soft edges the body is solved so the rest pose is the master; wherever no hair covers it, the body is exactly the approved static body.
- The hair over each earring's hook is split out of its piece into its own layer above the earring that moves with its piece (`follows`); tassels ride on the satchel's swing (`hangs_from`).
- Blink lids: `tools/blink_lids.py cardigan` (the coat's method and timing; geometry traced on this face). Mouth: `tools/mouth_shapes.py cardigan` (the coat's approved shapes on her lips at her face's scale).
- Presets push pendant, satchel and tassels by class (largest swings over five live minutes: indoor 1.7° / 0.24° / 3.8°, breeze 3.6° / 0.9° / 9.3°, under the owner's limits 4° / 1° / 10°). Validation rule 7 checks the pendant stays on its chain, the satchel on its strap and each tassel on the satchel at every combination of maximum swings.
- Known limit (as on the coat): at the strongest gusts, a small mark can show where a strand crossed a brow.
- Previews: `previews/cardigan_indoor_idle_all.mp4`, `cardigan_outdoor_breeze.mp4`, `cardigan_talking_blinking.mp4`, `cardigan_reduced_and_transitions.mp4` (light | dark). Render any pose with `render_rig.py --pose poses/<pose>.json`; check it with `RIG_POSE=poses/<pose>.json check_rig.py`.

**Motion levels** (`index.json`): `full`; `reduced` for a reduced-motion setting: about a third of the hair movement, no gusts or weight shifts, every spring damped to at least 0.71 so none swings on its own (a sudden push overshoots by at most 4% with no swings back; at full the ahoge overshoots 65% and swings 7 times), gentler breathing (0.6), no lean, blinking kept (no double blinks); `off` (still, eyes open) for the system's "remove animations".

**Previews:** `tools/render_rig.py OUT.mp4 [--timeline indoor_idle@0,outdoor_breeze@7] [--motion full|reduced|off] [--live --seed N] [--no-body] [--view head|upper|full|face|lowerface] [--bg both]` renders light and dark side by side (`--no-body` = hair only, with exactly the approved hair motion); `--rest-check` confirms that with nothing moving she matches the master picture. `tools/check_rig.py` runs the checks above (reduced motion, preset switching, face rigidity and coat stretch, blinking, secondary physics against the stage 6 diagram) without rendering.

The hair: `tools/cut_hair.py` cuts the pieces (cuts follow the dark outlines between strands; neighbours overlap softly; earrings become their own layer and the hair behind them is filled in; outer edges are un-mixed from the grey background), the cloud job `tools/hair_jobs.json` paints what's under the moving strands (kept as `under_hair_raw.png`), and `tools/clean_under.py` builds the final under layer: original art everywhere except under the strands, blended softly, the original hair kept under every seam and root, ghost edges removed, background transparent. Run them in that order, then `tools/secondary.py` (body fixes, earrings painted out, bow pieces, coat masks). `tools/rigutil.py` holds the shared background-removal code.

## In the app (one engine, every outfit)

The app draws Starai from `app/src/main/assets/rig/`, exported from this folder by `tools/export_app_rig.py`:
`shared.json` (springs, presets, body, blinking, talking, the common frame) and one folder per outfit
(`outfits/<outfit>/pose.json` plus its layers as lossless WebP, cloth data textures, and `rest.webp`). The
engine (`com.example.rig.RigEngine`) is a line-for-line port of `render_rig.py`'s motion, and its unit tests
replay this renderer's preview traces (`app/src/test/resources/rig/golden_*.json`). The GPU shader
(`com.example.rig.RigShaders`) is the same inverse mapping; `tools/app_render_check.py` re-implements it in numpy
and requires it to match `render_rig.py`, and the emulator test compares the real GPU with those frames.

After any change to the art, a pose, physics, presets, body, blink or talk settings, run
`python3 art/starai-rig/tools/export_app_rig.py` and commit the result. CI (`rig-validate`) fails if the app's
copy no longer matches. A new outfit is a new pose here plus an entry in `OUTFITS` in the export tool; the app
needs no code for it.
