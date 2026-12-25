# Live audio experiment

This draft adds a bounded three-reply foreground Android test, separate from existing Group Talk.

- User records up to 10 seconds (24 kHz mono PCM16); Nova receives the actual samples using a server-side OpenAI Realtime WebSocket.
- The returned Nova waveform is played without a second TTS call, wrapped in WAV and sent to the existing audio listener. Claude receives its transcript and acoustic description, not raw audio. Star's reply is rendered with the existing configured ElevenLabs voice in PCM format.
- The same Star PCM bytes are played and sent to Nova. A final audio reply ends the round.
- Each Realtime connection is fresh with no turn history. The test is half-duplex, not a continuous full-duplex call. No background capture or automatic restarts.
- No recordings are written to disk by this screen. Provider data handling is governed by the providers' applicable terms and settings. Only audio selected in this screen goes to these new endpoints.
- All new routes require Firebase authentication and the existing UID allowlist. The new paid endpoints require working usage/rate limiter bindings and a positive daily spending estimate cap. They reserve estimates before upstream requests. The KV counters are not atomic hard spend guarantees; provider-side limits remain necessary.
- LIVE_AUDIO_ENABLED defaults to false. Keep it off in production until a staging relay with the configured providers and a signed test APK passes device testing. Enable deliberately in the staging environment; do not put provider keys in Android.
- Three-reply test estimates: 2 Nova Realtime turns + 1 existing audio listener request + 1 Claude turn + 1 Star speech request. No retries.
- Android CI and relay tests must pass before enabling. Test on physical device with microphone permission, cancel during capture/request/playback, pause/leave, no cloud access, offline/reconnect, daily limit, and verified voice/audio format. Inspect latency and actual billed usage before any persistent streaming implementation.

Protocol references:
https://developers.openai.com/api/docs/guides/realtime-conversations
https://developers.cloudflare.com/workers/runtime-apis/websockets/
https://elevenlabs.io/docs/eleven-api/guides/how-to/text-to-speech/migrate-from-openai
