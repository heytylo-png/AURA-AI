# Claude thinking-block relay hotfix

## Cause
The Android app sends saved chat history as plain text. The Notebook relay keeps the current tool turn temporarily in memory. Previously it collected the starting thinking block but ignored streamed thinking text and signatures, then echoed the incomplete block to Claude.

## Fix
Reassemble both delta types without altering their values. Preserve complete signed thinking (including intentionally omitted summaries) and non-empty redacted blocks in the current continuation, in original order. Exclude incomplete blocks. A rejected thinking continuation produces a readable retry message. HTTP 400 diagnostics contain only message/block indexes, roles and block types, not content. No Android history migration is necessary.

See https://platform.claude.com/docs/en/build-with-claude/streaming and https://platform.claude.com/docs/en/build-with-claude/thinking-troubleshooting.

## Phone checks (after relay deployment)
- Turn on Share Notebook with Starai. In a new chat, ask her to read a named entry and tell you a detail not present in the preview. No incomplete-answer error should appear.
- Repeat in a chat that previously failed. No chat deletion should be required.
- Ask to read two or three entries in a single reply.
- Ask for an edit to an entry she read; check the approval card before approving anything.
- Send a normal message without tools and verify that it finishes.
- If a continuation is rejected, expect a readable retry message, not a raw thinking-block API error.

The relay-only change requires deployment from main, not a new APK. Real API/phone validation is still required after deployment.
