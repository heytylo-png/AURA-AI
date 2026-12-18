# Starai Native Motion Lab 4.6
Independent Android app, applicationId com.starai.motionlab.v46. Side-by-side installation with V4.5 and Aura. No internet permission, relay, Firebase, Room, user data access or production renderer changes. Default throwaway CI debug signing key.

## Phone A/B
Install **starai-motion-lab-apk** from this draft PR's Starai Motion Lab APK workflow. Open **Starai Motion Lab 4.6**. Leave V4.6 checked for the new mode. Enable Loop, scripted speech (silent) and auto blink. Compare checked vs unchecked at 0.5× and 1×, using the same speed and pose; unchecked uses the previous nearest-pose behavior with the shared optimized body mapper (not an exact V4.5 performance baseline). Then disable Loop, enable Hold at grip and play. While held, look for subtle continuing motion, stable hand contact, and independent blink/mouth motion; tap Release. Seek manually to inspect a transition or reset. Keep the phone cool, and report perceived smoothness, any ghosting, seam movement, or contact drift, and diagnostics in both modes. Use the standalone V4.5 APK for an exact baseline.

## Runtime architecture
- Preserves the 1024 × 1536 body and the existing 85 native-resolution lossless arm-only pose patches, blink and mouth layers. No full frame replacements or resizing the source textures.
- V4.6 warps the two adjacent arm poses toward their interpolated position using 84 bidirectional landmark-derived fields on a 32 × 48 mesh (int16, 1/64 px). Their complementary opacity weights are added in a bounded transparent layer then composited source-over the body. Exact endpoints render just one patch. No raw crossfade between unaligned poses.
- Preserves the authored gesture track and introduces time-based damped accessory response, subtle breathing and head follow around it, including during grip hold. Body and face share the same rigid head transform. This is an incremental hybrid, not cloth simulation, unrestricted procedural IK, or a full new rig. Face is independent; silent speech is scripted, not audio-driven.
- Mesh evaluation skips regions with zero deformation; 85.6 MiB measured decoded art on the prior device, unchanged. Additional correspondence arrays total about 1.04 MiB; Android intermediate layer/GPU memory is not included. Two meshes and a bounded blend layer can increase GPU cost. 
- Diagnostics report scheduled CPU and elapsed wall draw time, max wall draw time in the current one-second window, and draw callbacks per second. Not GPU/presentation timing or total process memory; only indicative.
- Offline test of eight adjacent-pose midpoints: the mean normalized premultiplied absolute pixel error versus the authored offline pose was 0.005306 nearest vs 0.000849 warped blend (84.0% lower). All eight improved. This is an offline diagnostic, not a measurement of real phone smoothness or exact Android raster output. Mesh cell orientation guards all passed at quarter-step fractions, max correspondence displacement 21.97px. 
- Pure Java transport, geometry, correspondence and live-hold tests run in CI. Hardware Canvas blend mode, smoothness and contacts need device verification.

## Reproducibility
The field was exported from the original V4.4 landmark/finger guide morph code (not image generation or optical flow). With the extracted original source tree containing starai_motion_v44, Python NumPy/SciPy/Pillow, and the prepared motion archive:
```sh
python motion-lab/tools/export_interpolation.py --source-root /path/to/source --asset-zip motion-lab/src/main/assets/motion.zip --output /tmp/arm_flow.bin
gzip -n -c /tmp/arm_flow.bin > motion-lab/src/main/assets/arm_flow.bin.gz
```
The packaged gzip hash is pinned; compare uncompressed contents before intentionally changing the compressed hash. The original offline art source is not bundled as part of the APK.

## Local APK build
From repository root, run `bash motion-lab/prepare-assets.sh` then `gradle --no-daemon :motion-lab:assembleDebug`. CI verifies both packed asset hashes.
