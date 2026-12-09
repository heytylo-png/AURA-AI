// Phone-backed, read-only picture tool. No library-wide upload or per-reply picture count.
export const VIEW_LIBRARY_NAME = "view_library_image";
const selector = {
  type: "object",
  properties: {
    picture_id: { type: "integer", minimum: 1, description: "The number from [picture id N]." },
    name: { type: "string", description: "Picture label, case insensitive. Omit to list matches in a folder." },
    folder: { type: "string", description: "Optional folder, including Unsorted." },
    frame_ms: { type: "integer", minimum: 0, description: "For a saved video, the still frame time in milliseconds. Defaults to zero." },
  },
  additionalProperties: false,
};
export const VIEW_LIBRARY_TOOL = {
  name: VIEW_LIBRARY_NAME,
  description: "Actually see pixels of saved pictures, stickers or video stills in the user's Aura library. " +
    "Use for visual descriptions, canon checks, frame comparisons and alignment; saved descriptions are not visual evidence. " +
    "Pass picture_id or name, optionally folder. Duplicate or partial matches return IDs and names instead of guessing. " +
    "Use pictures to view multiple selections together; you may call again for more. A folder without a name lists IDs. " +
    "No approval and no changes to files. If a result reports missing pixels or an API limit, say so; don't invent details or repeat a rejected batch.",
  input_schema: {
    type: "object",
    properties: { ...selector.properties, pictures: { type: "array", items: selector, minItems: 1 } },
    additionalProperties: false,
  },
};
export const isViewBlock = (block) => block.type === "tool_use" && block.name === VIEW_LIBRARY_NAME &&
  typeof block.id === "string" && block.id.length > 0;

const utf8 = new TextEncoder();
const decode = new TextDecoder();
function toBase64(bytes) {
  let binary = "";
  for (let i = 0; i < bytes.length; i += 8192) binary += String.fromCharCode(...bytes.subarray(i, i + 8192));
  return btoa(binary);
}
function fromBase64(value) {
  const binary = atob(value);
  return Uint8Array.from(binary, (c) => c.charCodeAt(0));
}
// Authenticated encryption: no plaintext thinking, notebook data or previous pixels in a
// client-readable continuation. Bound to the signed-in UID; no new storage or service.
// Existing request/usage controls still apply to each authenticated continuation request.
async function keyFor(secret) {
  const key = await crypto.subtle.digest("SHA-256", utf8.encode("aura/library-continuation/v1\0" + secret));
  return crypto.subtle.importKey("raw", key, "AES-GCM", false, ["encrypt", "decrypt"]);
}
const aad = (uid) => utf8.encode("aura/library-continuation/v1\0" + uid);
export async function sealViewState(state, secret, uid, now) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const bytes = utf8.encode(JSON.stringify({ ...state, expires: now + 60 * 60 * 1000 }));
  const encrypted = new Uint8Array(await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: aad(uid) }, await keyFor(secret), bytes));
  return toBase64(iv) + "." + toBase64(encrypted);
}
export async function openViewState(token, secret, uid, now) {
  if (typeof token !== "string") throw new Error("Invalid continuation");
  const parts = token.split(".");
  if (parts.length !== 2) throw new Error("Invalid continuation");
  const bytes = await crypto.subtle.decrypt({ name: "AES-GCM", iv: fromBase64(parts[0]), additionalData: aad(uid) }, await keyFor(secret), fromBase64(parts[1]));
  const state = JSON.parse(decode.decode(bytes));
  if (!state.chat?.viewLibrary || !Array.isArray(state.history) || !Array.isArray(state.pending) ||
      !Number.isFinite(state.expires) || state.expires < now) throw new Error("Expired or invalid continuation");
  return state;
}
const BASE64 = /^[A-Za-z0-9+/]+={0,2}$/;
// Rebuild image/text blocks from checked fields. IDs must exactly match the outstanding calls.
// No client-supplied assistant messages, tool names, credentials, or executable actions are accepted.
export function mergeViewResults(state, supplied) {
  if (!Array.isArray(supplied)) throw new Error("Missing picture results");
  const expected = state.pending.filter((item) => item.view).map((item) => item.id);
  if (supplied.length !== expected.length || new Set(expected).size !== expected.length) throw new Error("Picture result count mismatch");
  const byId = new Map();
  for (const item of supplied) {
    if (!item || !expected.includes(item.id) || byId.has(item.id) || !Array.isArray(item.content) || item.content.length === 0) throw new Error("Invalid picture result");
    const content = item.content.map((block) => {
      if (block?.type === "text" && typeof block.text === "string" && block.text.trim()) return { type: "text", text: block.text };
      const source = block?.source;
      if (block?.type !== "image" || source?.type !== "base64" ||
          !["image/jpeg", "image/png"].includes(source.media_type) || typeof source.data !== "string" ||
          !source.data.length || source.data.length % 4 || !BASE64.test(source.data)) throw new Error("Invalid picture data");
      return { type: "image", source: { type: "base64", media_type: source.media_type, data: source.data } };
    });
    byId.set(item.id, { type: "tool_result", tool_use_id: item.id, content, ...(item.is_error === true ? { is_error: true } : {}) });
  }
  return state.pending.map((item) => item.view ? byId.get(item.id) : item.result);
}
