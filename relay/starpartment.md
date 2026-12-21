# Starpartment Core v0.1 (foundation)

This module models Star and Nova as two fictional avatar characters in a shared virtual room. It is not an AI instance transfer, a production chat endpoint, or an always-on simulation service. The existing Android and relay paths are unchanged.

## Contract

- `createApartment(now)` starts a versioned world with Star at the couch, Nova at the bookshelf, and dormant mode selected by default.
- `updateApartment(state, action, expectedRevision)` accepts `select`, `mode`, `move`, and `tick` actions. Each station has one occupancy slot until the 3D layout defines additional slots. Revisions support a future transactional store.
- Ambient ticks derive routines from a 15-minute clock; missed time is collapsed into one update. No model calls, tasks, notifications or billing occur from ticks. Dormant mode only advances its clock.
- Snapshots can be serialized to JSON and validated with `restoreApartment`. No storage or concurrency service is wired up yet. The future store must isolate records by authenticated user and enforce compare-and-swap atomically.
- `emptyHistories`, `appendTurn`, and `characterContext` keep bounded histories separate. Shared world state contains physical avatar activity, not chat messages, user memories or profile details. Actual history persistence is deliberately deferred.
- `requestCharacterReply` is an injected-adapter seam covered by mock tests: callers must explicitly enable cloud use. It passes only the selected character's history, its own profile, and both characters' simulated station states. It does not make any HTTP requests.

## Next integration milestones

1. Review a phone UI adapter with character selector and actual persistent, per-user world state.
2. Add authenticated OpenAI conversational routing, independently consented character histories, server-controlled model and output limits, usage accounting and safe error handling. Retain existing Star chat. Do not store provider credentials in Android or snapshots. No automated conversations or background model requests by default.
3. Add distinct voice configuration only after voice/animation assets and user permissions are settled. The placeholder voice fields are intentionally null.
4. Map world station IDs to 3D navigation points and animation states when the apartment geometry exists. Activity labels describe simulation, not evidence that an actual task ran.

Run `cd relay && npm test` (or `node --test test/starpartment.test.js` for the new suite only). No provider credentials are required.
