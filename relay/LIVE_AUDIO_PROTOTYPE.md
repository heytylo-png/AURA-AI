# Live audio experiment

Group Talk includes a bounded 3, 6 or 12 reply foreground Android test, separate from existing Group Talk.

- User records up to 10 seconds (24 kHz mono PCM16); Nova receives the actual samples using a server-side OpenAI Realtime WebSocket.
- The returned Nova waveform is played without a second TTS call, wrapped in WAV and sent to the existing audio listener. Claude receives its transcript and acoustic description, not raw audio. Star's reply is rendered with the existing configured ElevenLabs voice in PCM format.
- The same Star PCM bytes are played and sent to Nova. The loop stops at the chosen count. Jump in cancels current work, waits for audio cleanup and replaces the next input with a microphone clip.
- Each Realtime connection is fresh with up to six recent completed AI captions (1800 characters) for context. The test is half-duplex, not a continuous full-duplex call. No background capture or automatic restarts.
- No recordings are written to disk by this screen. Provider data handling is governed by the providers' applicable terms and settings. Only audio selected in this screen goes to these new endpoints.
- All new routes require Firebase authentication and the existing UID allowlist. The new paid endpoints require working usage/rate limiter bindings and a positive daily spending estimate cap. They reserve estimates before upstream requests. The KV counters are not atomic hard spend guarantees; provider-side limits remain necessary.
- LIVE_AUDIO_ENABLED is enabled for allowlisted phone testing on the existing relay. Set it to false and redeploy to disable the test. Provider keys stay on the server. Physical testing remains pending.
- Each additional pair adds an audio listener, Claude, voice rendering and Nova request. The app paces media calls to five per minute. Three-reply test estimates: 2 Nova Realtime turns + 1 existing audio listener request + 1 Claude turn + 1 Star speech request. No retries.
- Android CI and relay tests must pass before merging. Test on physical device with microphone permission, cancel during capture/request/playback, pause/leave, no cloud access, offline/reconnect, daily limit, and verified voice/audio format. Inspect latency and actual billed usage before any persistent streaming implementation.

Protocol references:
https://developers.openai.com/api/docs/guides/realtime-conversations
https://developers.cloudflare.com/workers/runtime-apis/websockets/
https://elevenlabs.io/docs/eleven-api/guides/how-to/text-to-speech/migrate-from-openai
