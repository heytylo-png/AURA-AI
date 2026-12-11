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

## Status

Each piece in `manifest.json` has `"status"`:
- `draft`: made but not checked;
- `approved`: the owner said yes on the phone;
- `replaced`: superseded and kept only for history.

## Making pieces in the cloud

`tools/face_pieces.py` makes the face pieces listed in `tools/face_jobs.json`. Each piece is a patch: only its masked regions (eyes and brows, mouth, cheeks) are repainted by an OpenAI image edit. Everything else comes from the master unchanged, so every piece lines up exactly.

It runs in GitHub Actions (`.github/workflows/rig-art.yml`) whenever a branch named `rig-art-run/...` is pushed with changes under `tools/`. To make pieces, put what to run in `tools/run_pieces.txt` (piece names, or `--jobs hair_jobs.json`); without that file nothing paid runs, and the file is removed after the run. The results are committed back to the same branch.

## The rig and the preview video

`rig.json` lists the layers in draw order (back to front), what each is attached to, where it swings from (`pivot`), how it bends (`bend`: no movement at the root, growing to full over `length` pixels), and how it moves (`physics`: a damped spring with a natural frequency, damping and wind strength, plus a short delay so pieces don't move in lockstep). The app will read the same file.

`tools/render_rig.py OUT.mp4 --preset indoor_idle|outdoor_breeze --bg both` turns it into a preview video, side by side on a light and a dark background; `--rest-check` also confirms that with nothing moving she matches the master picture.

Presets (in `rig.json`) only change what pushes the hair: indoors, small drifts and two nudges when she shifts; outdoors, a breeze with gusts. Each piece's own spring (stiffness and damping) is the same in both, so the ahoge's bounce is identical, only its push differs. The center bangs also have a `tip`: a second, quicker bend for the outer part of the strands only, so the tips flex while the roots stay anchored.

The hair: `tools/cut_hair.py` cuts the pieces (cuts follow the dark outlines between strands; neighbours overlap softly; earrings become their own layer and the hair behind them is filled in; outer edges are un-mixed from the grey background), the cloud job `tools/hair_jobs.json` paints what's under the moving strands (kept as `under_hair_raw.png`), and `tools/clean_under.py` builds the final under layer: original art everywhere except under the strands, blended softly, the original hair kept under every seam and root, ghost edges removed, background transparent. Run them in that order. `tools/rigutil.py` holds the shared background-removal code.
