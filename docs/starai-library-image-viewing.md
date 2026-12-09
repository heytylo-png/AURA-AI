# Starai upgrade roadmap: Step 3 — View library images

## Existing behavior and change
Attached pictures already provide pixels. Named reference pictures may be attached automatically, but the proposal list is metadata only (40 newest named items). The new view_library_image tool reads the phone's actual saved library by ID, exact name, optional folder, or a batch of selectors. A partial/ambiguous search returns matching IDs, not guessed pixels. A folder-only query lists entries, including unnamed entries; there is no new count cap on results or image views.

The relay requests only the selected image pixels; the phone returns them as image content inside tool results. Earlier viewed images stay in the current tool turn so comparisons work. Later chats can request the originals again. The continuation is authenticated, encrypted, UID-bound, short-lived and kept only in memory; normal history stays plain text. Existing cloud/API/transport and usage protections remain. The tool does not edit, move or save files, and never needs a proposal approval. The new Settings > Cloud AI switch is off by default and independent of proposal permission; turn on Cloud chat and Let Starai view library images. Share personal details separately if you want canon memories available. The app doesn't upload the whole library.

Inspection copies preserve aspect ratio, orientation and transparent PNGs. They keep up to 2576 px on the long edge and about 3.75 MP, never upscale or crop. Large photos are sampled from disk, and video frame times can be requested in milliseconds. Video extraction is approximate (nearest decodable frame). Provider resizing, network/request size and context limits still apply, so visual judgments are not guaranteed pixel-exact. Rejected new images are reported to the model as unseen, rather than silently dropped. Existing automatic reference limits, attachment flow and generation are unchanged.

## Phone acceptance (after both app and relay are deployed)
1. Settings > Cloud AI: turn Cloud chat and Let Starai view library images on. Enable personal details and relevant canon memories for canon comparison.
2. New chat: "Look at 'awkward' and tell me what you see." Describe actual pixels, not just metadata.
3. "Compare 'awkward' and 'awkward blink'. What changed?" Check eye state and alignment.
4. "Check 'starai - lounging' against canon." Check hair, ahoge, earrings and collar bow.
5. Request at least 5 pictures together, including old items outside the proposal preview. Verify each is discussed. Test an Unsorted picture, a sticker and a saved video still.
6. Ask for a nonexistent or ambiguous name; expect an explicit miss or IDs, no fabricated visual details.
7. Turn the switch off: tool should not be available. Check normal chat, existing attachments, Notebook reads, and image generation.
No changes to existing pictures or their folders should occur. A new APK and matching relay deployment are both required. Real vision, detail retention and large-library performance require phone tests.
