# Stage 0a baseline capture protocol

This is a capture protocol, not measured results. Current backend is the existing RigGl renderer. No experimental renderer is implemented by this PR. Optional GPU queries are wired into the existing RigGl backend; native build and device validation remain pending.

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

For the paired trace-disabled CPU run, retain external scheduler tracing but omit app atrace enablement and categories which activate the app's sections. Confirm Starai slices/counters are absent; compare GL-thread scheduled runtime in matching workload windows, not unavailable per-section counters. Trace overhead is itself a measured variable. Profile allocations separately if the profiler perturbs pacing; retain GC events in headline traces when available. Add supported SurfaceFlinger FrameTimeline data for actual presentation/jank; Choreographer callback intervals are not compositor presentation intervals.

## Interpret the instrumentation

API 29+: each completed Starai slice has elapsed_ns and cpu_ns counter events (negative CPU means unavailable). Earlier Android releases have slices only; derive scheduled CPU time from scheduler events if available. Outer callback is inclusive; do not sum nested intervals. Wall minus CPU includes blocking as well as scheduling/preemption; it is not pure scheduler delay. Swap is backpressure/queue latency, not motion or submission CPU budget; report separately. Legacy drawMs fields still include swap. EGL timestamp is intended producer time, not actual presentation time.

Capture current/outgoing engine advance separately. Further decomposition must distinguish body, spring, blink/speech, preset evaluation, allocations, GC and work counts; profile angle string-key lookups and weights array allocations before changing them. Compare active parameter counts against cost to decide allocation cleanup versus dirty tracking. Report P50/P95/P99/max and jank count, with the expected presentation cadence and jank definition stated.

## Before accepting GPU baseline

Use supported disjoint timer extension with a bounded preallocated query pool. Poll availability only; never block or call glFinish for a headline sample. On disjoint invalidate all outstanding samples, reset pool safely and count invalid/dropped samples. Use 64-bit results, associate them with originating frames, delete queries with a current GL context. Eight slots hold about 133 ms worth of submissions at 60 FPS, not a fixed result latency or a per-frame feedback mechanism. Validate with a heavy synthetic workload per device; compare with timers off for headline pacing. Report unsupported/invalid results explicitly.

Check SoC idle residency counter availability on actual reference devices; if inaccessible, record limitation and idle CPU separately, never substitute CPU for residency. Backend selection must be session-sticky; release GL resources explicitly before replacement. Capture matched frames with premultiplied textures and GL_ONE / GL_ONE_MINUS_SRC_ALPHA. No goldens until first-triangle measurement and parity conventions are established.

## GPU timer opt-in

In Star's animation settings, set Experimental GPU timing and reopen the avatar view. Default is off; each view latches the choice at creation. Logcat tag StarRig reports availability and dropped/invalidated queries on teardown. On API 29+ with app tracing enabled, Starai.gpu.result encloses paired frame_time_ns (originating Choreographer timestamp) and elapsed_ns counter events. Pair by enclosing slice; the collection timestamp is not the original frame timestamp. The interval includes GL clear/draw commands but excludes motion advance, presentation timestamp and swap; GPU elapsed can include idle gaps between issued commands, so it is not GPU utilization. Compare against matching timers-off runs. Driver extension and counter-width checks are capability checks only; synthetic workload validation and production device measurement are still required.
