# Starai Native Motion Lab 4.5
Independent Android app, applicationId com.starai.motionlab.v45. No internet permission, relay, Firebase, Room, data sharing or changes to the production avatar. Uses default throwaway CI debug signing key. Do not install as an update to Aura; Android treats this as a separate app.

## First phone test
Install the **starai-motion-lab-apk** artifact from this draft PR's Starai Motion Lab APK workflow. Open **Starai Motion Lab**. Wait until assets load. Turn on Hold at grip, select Scripted speech (silent), play, blink while held, release. Toggle loop, change speed, scrub. Check shoulder seam, bag/hand contact, return to idle, and mouth/eye registration. Take a screenshot of diagnostics after a few seconds while playing; note whether movement jumps or feels laggy. In this initial test, idle/held face continues but the body holds. Test with screen on and phone cool.

## Runtime architecture
- The 1024 × 1536 body uses a hardware Canvas 64 × 96 mesh. Local accessory displacement and global body coordination are computed in Java each time gesture time changes. Arm uses a separately warped 24 × 36 mesh, and face patches share the precomputed head affine.
- 85 native-pixel-resolution lossless WebP arm-only samples: authored key poses plus V4.4 finger/silhouette morph samples. Nearest-sample selection, no full-body video or full-frame sprite sequence. This is not yet a live arm landmark-morph solver. Fine differences from offline reference (especially accessories/shoulder seams) are expected: continuous forward-map approximation and coarse mesh versus offline inverse meshes.
- Body control values and secondary spring response are the deterministic approved V4.5 time curves, interpolated between samples; physical spring state is not yet solved live for arbitrary interruption or wind. Held body freezes; face clock continues. Scripted mouth is silent sample, not real speech.
- Original source hashes verified; stage 0a renderer untouched. All bitmaps loaded once on a worker thread, no bitmap decode per draw. Cache cap 110 MiB; expected body+arms around 85.4 MiB (plus tiny face layers). Optimize cache after device profiling.
- CPU scheduled and wall draw duration include mesh evaluation and Canvas submission, not compositor/GPU; draws/sec is not presented FPS. Report valid only for this native lab; no performance approval.
- Transport/geometry pure Java host tests pass; Android build and phone behavior require CI and device.
- No production changes aside from adding an independent Gradle module; no production APK publishing.

## Local APK build
From repository root, run `bash motion-lab/prepare-assets.sh` then `gradle --no-daemon :motion-lab:assembleDebug`. CI verifies the assembled APK contains the exact motion archive.
