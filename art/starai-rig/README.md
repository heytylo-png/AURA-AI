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

It runs in GitHub Actions (`.github/workflows/rig-art.yml`) whenever a branch named `rig-art-run/...` is pushed with changes under `tools/`. To redo only some pieces, list them in `tools/run_pieces.txt`, one per line. The results are committed back to the same branch.
