# Starai upgrade: saved-video understanding

Aura already accepts attached videos as still frames with an optional OpenAI listener report for the first minute. It also has an audio-clip picker. This change extends that established pipeline, without changing the Claude conversation model or adding a provider/key.

## Enable and use

1. Settings → Cloud AI: enable Cloud chat and library image viewing (or Full Access).
2. Enable **Let Starai analyze library videos** separately. The switch defaults off; Full Access doesn't enable audio analysis.
3. Save a video in Aura's Library and give it a unique name.
4. Ask Starai to watch the named video and describe its audio or events. For longer videos ask for specific intervals, e.g. 1:05–1:15. For speech only ask for audio mode; for movement only ask for frames.

The original video stays on the phone. The phone samples up to 24 timestamped frames per video tool call and decodes at most 60 seconds of the requested audio interval into metadata-free mono WAV. The existing authenticated, rate/spend-limited OpenAI listener receives only those audio samples. Claude gets timestamped image blocks and the listener's textual report (not raw audio). Tool data is read-only and uses the existing authenticated continuation. The listener gives approximate clip-relative timestamps. Nothing is edited, uploaded in bulk or automatically recorded. Previous replies may remain in local history; disabling consent also advances the existing cloud-history cutoff.

`view_library_video` takes picture_id or exact name (optional folder), start_ms, end_ms, mode (both/frames/audio), frame_count. Defaults to the first 60 seconds for audio/both and the entire video for frames-only. Longer audio windows are refused, not silently shortened; ask for successive windows. For video metadata, use the existing get_library_image_info. The existing attach-audio UI remains the route for standalone audio files. Unreadable media, ambiguous labels, missing audio and API errors are reported honestly. Timing is approximate, not a frame-perfect sync measurement; listener timestamps may be offset if the audio track has gaps.

## Phone acceptance checklist

- With video analysis off, request a saved video's sound: no listener call; existing image viewing works.
- Turn on the new switch, save a short MP4 with speech and a sound effect, and ask Starai to describe it.
- Save a video over a minute with distinct spoken words before and after one minute; request only the later interval; verify the earlier words are absent.
- Request frames-only; no listener call. Request audio-only; no sampled frames.
- Try a silent video, missing/ambiguous label, image instead of video, and an out-of-range timestamp.
- Stop a reply in progress; disable video analysis and verify subsequent replies do not inspect saved video.
- Check the existing attached-video/audio picker, library still inspection, metadata and ordinary chat for regressions.
