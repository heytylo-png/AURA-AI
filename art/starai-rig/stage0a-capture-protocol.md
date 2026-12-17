# Stage 0a baseline capture protocol

This is a capture protocol, not measured results. Current backend is the existing RigGl renderer. No experimental renderer is implemented by this PR. Optional GPU queries are wired into the existing RigGl backend; the values are experimental, not accepted GPU cost. Real-device validation remains pending.

## Capture setup

Warm up shader compilation, texture uploads, JIT and the test animation before recording. Keep the outfit, scripted inputs, device, refresh rate, resolution, backend and thermal conditions matched. Capture at least 60 seconds of steady-state data per configuration, repeating when thermal state or other conditions change materially. Record device/OS/build SHA, backend, active parameter and deformer counts, motion level, thermal status (at start and changes), presentation timestamp support/failure and query configuration; associate those metadata with each sample. Do not combine transition, idle and active windows.

Example Perfetto text configuration for the first CPU capture (verify categories and tracepoint availability on the device; inspect trace for data loss):

```text
buffers { size_kb: 65536 fill_policy: RING_BUFFER }
duration_ms: 60000
data_sources {
  config {
    name: "linux.ftrace"
    ftrace_config {
      ftrace_events: "sched/sched_switch"
      ftrace_events: "sched/sched_waking"
      atrace_categories: "view"
      atrace_categories: "gfx"
      atrace_categories: "dalvik"
      atrace_apps: "com.aistudio.auraai.qvxmk"
    }
  }
}
```

For the paired trace-disabled CPU run, retain external scheduler tracing but omit app atrace enablement and categories which activate the app's sections. Confirm Starai slices/counters are absent; compare GL-thread scheduled runtime in matching workload windows, not unavailable per-section counters. Trace overhead is itself a measured variable. Profile allocations separately if the profiler perturbs pacing; retain GC events in headline traces when available. Add supported SurfaceFlinger FrameTimeline data for actual presentation/jank; Choreographer callback intervals are not compositor presentation intervals. With TextureView, the app compositor may latch an old buffer even while its own FrameTimeline looks regular. Correlate producer submissions with buffer latch/presentation where the device exposes them; report the limitation otherwise. Presentation timestamps do not themselves enforce pacing.

## Interpret the instrumentation

API 29+: each completed Starai slice has elapsed_ns and cpu_ns counter events (negative CPU means unavailable). Earlier Android releases have slices only; derive scheduled CPU time from scheduler events if available. Outer callback is inclusive, including nested instrumentation overhead; do not sum nested intervals. Counters retain their last value on skipped stages, so count events associated with completed slices rather than sampling the counter continuously. Callback slices also include throttled/rest exits; use submitted frames for frame statistics. Wall minus CPU includes blocking as well as scheduling/preemption; it is not pure scheduler delay. Swap is backpressure/queue latency, not motion or submission CPU budget; report separately. Legacy drawMs fields still include swap. EGL timestamp is intended producer time, not actual presentation time.

Capture current/outgoing engine advance separately. Further decomposition must distinguish body, spring, blink/speech, preset evaluation, allocations, GC and work counts; profile angle string-key lookups and weights array allocations before changing them. Compare active parameter counts against cost to decide allocation cleanup versus dirty tracking. Report P50/P95/P99/max and jank count, with the expected presentation cadence and jank definition stated.

## Before accepting GPU baseline

Use supported disjoint timer extension with a bounded preallocated query pool. Poll availability only; never block or call glFinish for a headline sample. On disjoint invalidate all outstanding samples, reset pool safely and count invalid/dropped samples. Probe clears the flag before renderer initialization. Poll stages available results and does one disjoint check per batch before publishing; no hot-path glGetError calls consume renderer errors. Use 64-bit results, associate them with originating frames, delete queries with a current GL context. Eight slots hold about 133 ms worth of submissions at 60 FPS, not a fixed result latency or a per-frame feedback mechanism. Validate with a synthetic workload sweep (e.g. 1/4/16 full-screen overdraw passes at fixed resolution and shader complexity) on at least one Adreno and one Mali device, and compare against independent GPU/timestamp evidence where available. Do not assume the interval includes tile stores or swap. Compare timers-on/off pacing in interleaved A/B/A/B runs before accepting headline results. The phone Settings load sweep below implements the basic synthetic workload; real-device execution and independent corroboration remain pending. Report unsupported/invalid results explicitly.

Check SoC idle residency counter availability on actual reference devices; if inaccessible, record limitation and idle CPU separately, never substitute CPU for residency. Backend selection must be session-sticky; release GL resources explicitly before replacement. Capture matched frames with premultiplied textures and GL_ONE / GL_ONE_MINUS_SRC_ALPHA. No goldens until first-triangle measurement and parity conventions are established.

## GPU timer opt-in

In Star's animation settings, set Experimental GPU timing and reopen the avatar view. Default is off; each view latches the choice at creation. Logcat tag StarRig reports availability and dropped/invalidated queries on teardown. On API 29+ with app tracing enabled, Starai.gpu.result encloses paired frame_time_ns (originating Choreographer timestamp) and elapsed_ns counter events. Pair by enclosing slice; the collection timestamp is not the original frame timestamp. The interval includes GL clear/draw commands but excludes motion advance, presentation timestamp and swap; GPU elapsed can include idle gaps between issued commands, so it is not GPU utilization. Compare against matching timers-off runs. Driver extension and counter-width checks are capability checks only; synthetic workload validation and production device measurement are still required. Native output initialized to an invalid sentinel fails closed if a result is not written or cannot be represented as a signed 64-bit duration.

## Repeatable profiling capture (idle animation)

Enable Repeatable profiling motion independently of Experimental GPU timing, then reopen the avatar for every run. Both are latched per view; leave them off for normal use. A new view initializes the same random seed and evaluates t = frame_index / 60 seconds, starting at zero. The clock advances only after successful buffer submission, not during startup/loading, throttled callbacks, visibility pauses or missed display callbacks. Actual callback and swap timing remains wall-clock time. Use Full or Gentle with a fixed outfit and preset, no speech, no outfit or settings changes, no surface recreation and no visibility changes for this initial workload. Interactive speech/transitions need a separate recorded input script; they are not made reproducible merely by this clock. Fix the physical display refresh (preferably 60 Hz for this workload), view dimensions, and motion level across runs. 90 Hz and 120 Hz devices can otherwise have different effective render cadence. Report actual measured cadence; the legacy on-screen late counter uses panel vsync, not the target render interval.

On API 29+ trace runs, Starai.profile.submitted contains frame_index and frame_time_ns counters after swap; join GPU samples by the original frame_time_ns. Use the same warmup frame-index range, exclude warmup, and compare the same subsequent frame-index range covering at least 60 seconds in each configuration. For trace-disabled runs, use an external scheduler capture and matched session start/warm-up; the same input sequence runs but the index trace is absent, so do not claim per-frame parity for that run. Restart a fresh view if any workload inputs or surface change. Record thermal status/headroom at start and during the run where available (manual/external capture for now); do not infer them from frame time.

## Phone-only first-pass reports

Use the Android CI PR run's aura-rig-profile-apk artifact, not the main release link. This debug APK is labeled Starai Rig Test, has applicationId com.aistudio.auraai.qvxmk.rigprofile, uses temporary PR signing and fresh separate local data; relay/Firebase secrets are not supplied. Never uninstall or overwrite the main app for these tests. If updating an earlier Rig Test APK fails due to its different temporary signing key, remove only that isolated test app and reinstall (its own test data will be lost). On a reference phone, open Settings → Star's animation → Run GPU timer load test. This isolated GLSurfaceView uses a real EGL window, targets a 512×512 surface (reports actual pixels), and draws 1, 4, 16, then 1 blended full-screen triangles using one shader. Each phase has 60 warmup and 180 measured submissions. The same asynchronous 8-slot pool brackets clear/draw before the window swap. Already-issued queries are drained by polling, never blocking. A 60-second cap, cancellation, resize/context-loss rejection, and thermal-status cutoff are included; cancelled runs have no usable result. Copy the report. Examine valid sample counts, scaling relative to 1 draw, and repeated 1-draw drift. This is a screening test, not proof of avatar GPU elapsed accuracy or tile-store coverage. Repeat on Adreno and Mali and corroborate with independent GPU evidence where available.

For the actual rig A/B/A/B run: select Full or Gentle (never Still), enable Repeatable profiling motion, choose one outfit and preset, keep screen brightness/resolution/refresh fixed and reopen the avatar to initiate a fresh session. Toggle Experimental GPU timing OFF for A, ON for B, then OFF and ON. Keep the avatar visible without touching it until the completion message appears (usually at least ~65 s); if pacing is slow, allow more time because capture stops by frame count, not wall clock. Return to Settings and use Copy last idle pacing report after each session. Reports are in memory only; copy before starting another run. The first 120 submissions are warmup; the report compares a fixed subsequent index range sized to the panel's expected cadence for ≥60 s. Producer interval P50/P95/P99/max, late count, draw elapsed including swap, sample/drop/invalid counts, active timing state, and thermal status are reported. Use the same device and refresh rate; 90 Hz motion advances faster than wall time, so use matched frame indices. Reject runs when interrupted, workload changes, GPU timing is inactive or no valid GPU samples arrive in B, thermal conditions differ, or duration <60 s. These summaries do not establish actual presentation jank or scheduled CPU cost; collect Perfetto and independent GPU evidence for final baseline acceptance. Once-per-second app trace counters record query health during traced runs. Do not change availability polling until measured overhead justifies it.
