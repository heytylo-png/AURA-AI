# Starai Native Motion Lab 4.9
Independent Android app, applicationId com.starai.motionlab.v49. Side-by-side installation with V4.5–V4.8 and Aura. No internet permission, relay, Firebase, Room, user data access or production renderer changes. Default throwaway CI debug signing key.

## Phone A/B
Install **starai-motion-lab-apk** from the draft PR workflow and open **Starai Motion Lab 4.9**. The V4.9 checkbox switches the new whole-body layer on/off; off is V4.8 (including repaired artwork and wrist polish). Reset before changing modes. Compare at normal speed, then 0.5×. Look for the small preparation before the arm moves, opposite forearm and hand motion while reaching/holding, head counterrotation and waist relaxation near the return. Inspect the cardigan/skirt seam beside the passive wrist, the resting hand, and the strap grip. Choose Scripted speech (silent) + Auto blink, enable Hold, and release while speaking. Face timing remains independent. Report visual issues and the CPU/wall draw diagnostics; these are not GPU or presentation measurements.

## V4.9 whole-body coordination — experimental
- Preserve every packaged texture, repaired pose, arm correspondence and authored timing. Same V4.8 wrist/finger and bag polish in both checkbox modes.
- Small preparatory counterweight through torso/shoulders and waist before the active arm lifts; additional shared deformation tapers out by pose progress .69 and is exactly zero during contact. Hips/waist shift via a common body-and-active-arm field anchored outside y=760–1440. This is a cropped upper-body approximation of weight transfer, not a leg/foot solver.
- The passive arm has a bounded delayed response up to 1.25° around its shoulder, with a soft seam-local blending mask traced against the source cardigan/forearm. The source includes the passive arm, skirt and torso in one painting: small deformation of nearby fabric is possible. No detached sprites, additional textures, or new draws; no independent passive finger rig.
- Offset head/shoulder response and different velocity filters for hair, earrings and bow reduce exact synchronization. Head and face retain the same affine. Extra geometry is identity in idle/finished/seek and at loop endpoints. During hold, opposite arm and head continue their bounded response without modifying the active hand/strap or bag controls.
- Regression test uses all 349 actual authored samples, interpolated across playback at 0.5×/1×/1.5×, 90/60/30 Hz and a 100 ms dt cap, including a held gesture. 655 sampled actual-trajectory meshes: all body and both interpolating arm mesh triangles positive; measured maximum *additional* displacement at the sampled passive-hand point 14.72 native px, head point 11.14 px, hip point 3.91 px. Tests also verify contact geometry, exact idle/ending state, and independent face timing. Approximate offline seam review found no obvious tear; real device visual quality and timing remain unverified.
- V4.8 baseline commit: d38f74df13d49245d187935f45d446481c6ba223. Use its standalone APK for an exact build baseline.

## V4.8 local polish — experimental
- All original/repaired arm pixels, pose schedule, flow fields and face sprites are unchanged. New runtime-only deformation uses interpolated elbow/cuff/wrist/palm landmarks from the existing approved art, including the V4.7.1 correction. The same destination-space map is applied to both neighboring correspondence-warped patches.
- Wrist rotation is limited to four degrees; the distal hand receives up to four source pixels of gradual local flex, with a cross-hand gradient. This is not individual finger skeletal animation or new finger art. The elbow fabric receives up to three pixels of delayed displacement, with a compact region that ends before the cuff/shoulder.
- A small velocity-driven shoulder response (up to 0.95 source pixels) is shared by torso and arm. Lower bag sway is bounded at 2.8 source pixels, with additional delayed tassel movement. The bag root, upper strap, authored grip, and gesture timing are unchanged. All additions are zero at rest, at progress >= .69 (before contact), and when held. Pause freezes geometry; explicit seeking resets velocity.
- The V4.8 checkbox now switches V4.8 to V4.7.1 (not V4.6). No new decode memory or extra draws/passes. Extra vertex math and real visual quality/phone performance remain to be measured.
- Local Java regression checks positive triangle orientation on both repaired adjacent-pose meshes at quarter steps, in both directions, with multiple dt values; bounds displacement and checks rest/contact, upper strap, bag root/roll and independent held-face time. This does not measure on-device rasterization quality or scheduled presentation. Scripted speech remains silent, not live audio-driven lip-sync.

## V4.7.1 targeted art correction
- The reported pose 24 (p=.2875) lost fingertips before rendering: the offline arm inverse-warp output rectangle was bounded by contour landmarks, not by the wrist-local layer's full silhouette. Expand the working rectangle before the render, restore full tips, and include transparent guard pixels.
- The resting sleeve/hand was registered inward relative to the user-supplied base. Keep the shoulder apex pinned, use the same art at native resolution, and smoothly relocate the lower sleeve and hand outward (measured median x 304 to 233 in y=1200–1290; 71 source pixels left). Taper the correction out by p=.27 to preserve the grip. Pose 24 gained 25 vertical source pixels and 1,207 opaque pixels outside the previous silhouette; all 36 repaired images have transparent boundaries. These are offline checks, not phone validation.
- Overlay zip replaces exactly 36 of 85 arm images; other art, facial layers, V4.7 timing and grip/hold artwork (p>=.69) remain byte-identical. The matching arm correspondence is regenerated; original flow pair bytes p>=.69 retained. All tested mesh cell orientations pass; max displacement 23.55 source px.
- The repaired app uses the corrected art in both V4.7 and V4.6 comparison modes. Use the standalone 4.7 APK to compare before/after artwork. Check poses 1, 23–25 (0.17 s and 4.16 s in the report) and then play in both directions. No independent finger redraw or new full-body art. Only old pose variants are skipped during bitmap decoding; a larger package may increase startup time and changed patch dimensions may change decoded memory.
- Regeneration from the extracted original landmark source and the original uncompressed V4.6 correspondence:
```sh
export STARAI_SOURCE_ROOT=/path/to/source
export STARAI_MOTION_ZIP="$PWD/motion-lab/src/main/assets/motion.zip"
export STARAI_ORIGINAL_FLOW=/path/to/original/arm_flow.bin
export STARAI_REPAIR_OUTPUT=/tmp/starai-repair
python motion-lab/tools/arm-repair/repair_poses.py
python motion-lab/tools/arm-repair/repair_flow.py
```
Python requires NumPy, SciPy, Pillow and contourpy. Output overlays and matching flow must be versioned together.

## Runtime architecture
- V4.7 adds monotone retiming of the existing reach/return sections with fixed endpoints and matching endpoint slopes. Grip remains exactly at 2.32 s. Release after a hold ramps speed smoothly over 240 ms of foreground time. The face clock stays independent. Explicit pause freezes the visible body geometry; seeking resets the dynamics.
- A bounded coordination layer adds a preparatory shoulder/torso shift, counter-rotation in the head, weight transfer through the gesture, separate delayed acceleration response in hair, jewelry, bow and tassels, and relaxation during grip. Same body transformation for arm and strap; the layer never alters contact progress, bag translation or bag roll. It is a subtle animation refinement, not new pose artwork, cloth simulation or arbitrary IK.
- V4.7 adds only small scalar spring state, no new bitmaps, mesh topology or GPU passes beyond V4.6. Actual performance and visual contacts still need phone testing.
- Preserves the 1024 × 1536 body and the existing 85 native-resolution lossless arm-only pose patches, blink and mouth layers. No full frame replacements or resizing the source textures.
- V4.6 warps the two adjacent arm poses toward their interpolated position using 84 bidirectional landmark-derived fields on a 32 × 48 mesh (int16, 1/64 px). Their complementary opacity weights are added in a bounded transparent layer then composited source-over the body. Exact endpoints render just one patch. No raw crossfade between unaligned poses.
- Preserves the authored gesture track and introduces time-based damped accessory response, subtle breathing and head follow around it, including during grip hold. Body and face share the same rigid head transform. This is an incremental hybrid, not cloth simulation, unrestricted procedural IK, or a full new rig. Face is independent; silent speech is scripted, not audio-driven.
- Mesh evaluation skips regions with zero deformation; 85.6 MiB measured decoded art on the prior device, unchanged. Additional correspondence arrays total about 1.04 MiB; Android intermediate layer/GPU memory is not included. Two meshes and a bounded blend layer can increase GPU cost. 
- Diagnostics report scheduled CPU and elapsed wall draw time, max wall draw time in the current one-second window, and draw callbacks per second. Not GPU/presentation timing or total process memory; only indicative.
- Offline test of eight adjacent-pose midpoints: the mean normalized premultiplied absolute pixel error versus the authored offline pose was 0.005306 nearest vs 0.000849 warped blend (84.0% lower). All eight improved. This is an offline diagnostic, not a measurement of real phone smoothness or exact Android raster output. Mesh cell orientation guards all passed at quarter-step fractions, max correspondence displacement 21.97px. 
- Pure Java transport, geometry, correspondence, live-hold, monotone retiming, release integral and coordination tests run in CI. Hardware Canvas blend mode, smoothness and contacts need device verification.

## Reproducibility
The field was exported from the original V4.4 landmark/finger guide morph code (not image generation or optical flow). With the extracted original source tree containing starai_motion_v44, Python NumPy/SciPy/Pillow, and the prepared motion archive:
```sh
python motion-lab/tools/export_interpolation.py --source-root /path/to/source --asset-zip motion-lab/src/main/assets/motion.zip --output /tmp/arm_flow.bin
gzip -n -c /tmp/arm_flow.bin > motion-lab/src/main/assets/arm_flow.pack
```
The packaged gzip hash is pinned; compare uncompressed contents before intentionally changing the compressed hash. The original offline art source is not bundled as part of the APK.

## Local APK build
From repository root, run `bash motion-lab/prepare-assets.sh` then `gradle --no-daemon :motion-lab:assembleDebug`. CI verifies all three packed asset hashes and the replacement metadata.
