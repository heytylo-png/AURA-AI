// Reading one Notebook entry in full, on the relay.
//
// The phone still sends a shortened notebook preview inside the system prompt. When it also sends
// the full entries as a "notebook" list, Claude can call read_notebook_entry. This module runs that
// read here (it changes nothing) and calls Claude again with the result, inside the same response
// the phone already has open. The read tool itself is not forwarded: the phone treats the first
// tool call it sees as an approval card.

import { isViewBlock } from "./library-view.js";

export const READ_NOTEBOOK_ENTRY_NAME = "read_notebook_entry";

/** Full entries returned to Claude per reply. A search that only lists matches does not count. */
export const MAX_FULL_NOTEBOOK_READS = 3;
/**
 * How many times the read tool may actually run in one reply, including searches and misses.
 * High enough for a couple of searches plus 3 full reads, and low enough that a loop stops.
 */
export const MAX_NOTEBOOK_READ_ROUNDS = 6;

export const READ_NOTEBOOK_TOOL = {
  name: READ_NOTEBOOK_ENTRY_NAME,
  description:
    "Read one Notebook entry in full. The notebook section you were shown shortens most entries (\"[…shortened]\") " +
    "and lists older ones as titles only, and some older entries are not listed at all. Use this when you need the " +
    "full text, or when you know a title or keyword but not the id. Pass entry_id (the number from [entry id N]) to " +
    "read that entry, or search (words from the title or the text). If you pass entry_id, search is ignored. " +
    "One match returns the full entry: id, title, date, body, open question, and whether that question is resolved. " +
    "Several matches return only ids and titles — call again with the entry_id you want. " +
    "If nothing matches, the result says not found; say so and do not invent the entry. " +
    "You can read at most 3 entries in full per reply. This only reads: it changes nothing and needs no approval.",
  input_schema: {
    type: "object",
    properties: {
      entry_id: { type: "integer", minimum: 1, description: "The id shown as [entry id N]. Use this when you know it." },
      search: {
        type: "string",
        minLength: 1,
        maxLength: 200,
        description: "Words from the title or the text, when you don't know the id.",
      },
    },
    additionalProperties: false,
  },
};

export const MAX_NOTEBOOK_ENTRIES = 500;
export const MAX_NOTEBOOK_TITLE = 120;
export const MAX_NOTEBOOK_BODY = 4000;
export const MAX_NOTEBOOK_QUESTION = 300;
export const MAX_NOTEBOOK_DATE = 40;
export const MAX_NOTEBOOK_CHARS = 2_000_000;
export const MAX_SEARCH_MATCHES = 20;

export class NotebookInputError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

/**
 * The notebook list on a chat request. Absent means the phone hasn't been updated yet: no read tool.
 * Throws NotebookInputError when the list is present but not usable.
 * @returns {{ id: number, title: string, date: string, body: string, openQuestion: string, resolved: boolean }[]}
 */
export function cleanNotebook(raw) {
  if (raw === undefined) return [];
  if (!Array.isArray(raw)) throw new NotebookInputError(400, "notebook must be a list of entries.");
  if (raw.length > MAX_NOTEBOOK_ENTRIES) {
    throw new NotebookInputError(413, `notebook can list at most ${MAX_NOTEBOOK_ENTRIES} entries.`);
  }
  const seen = new Set();
  const entries = [];
  let chars = 0;
  for (let i = 0; i < raw.length; i++) {
    const entry = cleanEntry(raw[i], i);
    if (seen.has(entry.id)) throw new NotebookInputError(400, `notebook has two entries with id ${entry.id}.`);
    seen.add(entry.id);
    chars += entry.title.length + entry.body.length + entry.openQuestion.length + entry.date.length;
    if (chars > MAX_NOTEBOOK_CHARS) {
      throw new NotebookInputError(413, "notebook is too large to send with one chat.");
    }
    entries.push(entry);
  }
  return entries;
}

function cleanEntry(item, i) {
  const where = `notebook[${i}]`;
  if (!item || typeof item !== "object" || Array.isArray(item)) {
    throw new NotebookInputError(400, `${where} must be an object.`);
  }
  const id = item.id;
  if (typeof id !== "number" || !Number.isInteger(id) || id < 1 || id > Number.MAX_SAFE_INTEGER) {
    throw new NotebookInputError(400, `${where}.id must be a positive integer.`);
  }
  if (typeof item.title !== "string" || item.title.trim() === "" || item.title.trim().length > MAX_NOTEBOOK_TITLE) {
    throw new NotebookInputError(400, `${where}.title must be 1 to ${MAX_NOTEBOOK_TITLE} characters.`);
  }
  if (typeof item.body !== "string" || item.body.length > MAX_NOTEBOOK_BODY) {
    throw new NotebookInputError(400, `${where}.body must be text of at most ${MAX_NOTEBOOK_BODY} characters.`);
  }
  if (item.date !== undefined && item.date !== null && (typeof item.date !== "string" || item.date.length > MAX_NOTEBOOK_DATE)) {
    throw new NotebookInputError(400, `${where}.date must be text of at most ${MAX_NOTEBOOK_DATE} characters.`);
  }
  const rawQuestion = item.open_question !== undefined ? item.open_question : item.openQuestion;
  if (rawQuestion !== undefined && rawQuestion !== null && (typeof rawQuestion !== "string" || rawQuestion.length > MAX_NOTEBOOK_QUESTION)) {
    throw new NotebookInputError(400, `${where}.open_question must be text of at most ${MAX_NOTEBOOK_QUESTION} characters.`);
  }
  if (item.resolved !== undefined && typeof item.resolved !== "boolean") {
    throw new NotebookInputError(400, `${where}.resolved must be true or false.`);
  }
  return {
    id,
    title: item.title.trim(),
    date: typeof item.date === "string" ? item.date.trim() : "",
    body: item.body,
    openQuestion: typeof rawQuestion === "string" ? rawQuestion.trim() : "",
    resolved: item.resolved === true,
  };
}

function norm(text) {
  return String(text).toLowerCase().replace(/\s+/g, " ").trim();
}

/** Phrase match, or every word of two or more letters appears somewhere in the entry. */
function entryMatches(entry, search) {
  const hay = norm(`${entry.title}\n${entry.body}\n${entry.openQuestion}`);
  const query = norm(search);
  if (!query) return false;
  if (hay.includes(query)) return true;
  const words = query.split(" ").filter((word) => word.length >= 2);
  return words.length >= 2 && words.every((word) => hay.includes(word));
}

function notFound(message) {
  return { full: false, body: { found: false, error: "not_found", message } };
}

function present(entry) {
  return {
    found: true,
    id: entry.id,
    title: entry.title,
    date: entry.date,
    body: entry.body,
    open_question: entry.openQuestion,
    resolved: entry.resolved,
  };
}

const READ_LIMIT = {
  found: false,
  error: "read_limit",
  message: "You can only read 3 notebook entries in full per reply. Answer from what you already read, and do not invent an entry you did not read.",
};

function asEntryId(value) {
  if (typeof value === "number" && Number.isInteger(value) && value >= 1 && value <= Number.MAX_SAFE_INTEGER) return value;
  if (typeof value === "string" && /^[1-9]\d*$/.test(value)) {
    const n = Number(value);
    if (Number.isSafeInteger(n)) return n;
  }
  return null;
}

/**
 * Run one read_notebook_entry call against the entries the phone sent.
 * `full` is true only when the result includes an entry's body (those count toward the limit).
 */
export function readNotebookEntry(entries, input, { fullReads = 0 } = {}) {
  if (!input || typeof input !== "object" || Array.isArray(input)) {
    return notFound("The request to read an entry was incomplete. Pass entry_id or search.");
  }
  const hasId = input.entry_id !== undefined && input.entry_id !== null;
  if (hasId) {
    const id = asEntryId(input.entry_id);
    if (id === null) return notFound("No notebook entry has that id.");
    const hit = entries.find((entry) => entry.id === id);
    if (!hit) return notFound(`No notebook entry has id ${id}.`);
    if (fullReads >= MAX_FULL_NOTEBOOK_READS) return { full: false, body: READ_LIMIT };
    return { full: true, body: present(hit) };
  }
  const search = typeof input.search === "string" ? input.search.trim().slice(0, 200) : "";
  if (!search) return notFound("No entry was named. Pass entry_id or search.");
  const matches = entries.filter((entry) => entryMatches(entry, search));
  if (matches.length === 0) return notFound(`No notebook entry matches "${search}".`);
  if (matches.length === 1) {
    if (fullReads >= MAX_FULL_NOTEBOOK_READS) return { full: false, body: READ_LIMIT };
    return { full: true, body: present(matches[0]) };
  }
  const shown = matches.slice(0, MAX_SEARCH_MATCHES).map((entry) => ({ id: entry.id, title: entry.title }));
  const extra = matches.length > shown.length ? ` Showing the first ${shown.length} of ${matches.length}.` : "";
  return {
    full: false,
    body: {
      found: false,
      error: "multiple_matches",
      message: `Several notebook entries match "${search}". Call read_notebook_entry again with one entry_id. Full text is not included.${extra}`,
      matches: shown,
    },
  };
}

function parseData(line) {
  if (!line.startsWith("data:")) return null;
  const json = line.slice(line.indexOf(":") + 1).trim();
  if (!json || json === "[DONE]") return null;
  try {
    return JSON.parse(json);
  } catch {
    return null;
  }
}

function noteBlock(slots, obj) {
  if (!obj) return;
  if (obj.type === "content_block_start" && obj.content_block && typeof obj.content_block === "object") {
    slots.push({ index: obj.index, block: structuredClone(obj.content_block), partialJson: "", stopped: false });
    return;
  }
  if (obj.type !== "content_block_delta" && obj.type !== "content_block_stop") return;
  let slot;
  for (let i = slots.length - 1; i >= 0; i--) {
    if (slots[i].index === obj.index) {
      slot = slots[i];
      break;
    }
  }
  if (!slot || slot.stopped) return;
  if (obj.type === "content_block_stop") {
    slot.stopped = true;
    return;
  }
  const delta = obj.delta || {};
  if (delta.type === "text_delta" && typeof delta.text === "string") {
    slot.block.text = (slot.block.text || "") + delta.text;
  } else if (slot.block.type === "thinking" && delta.type === "thinking_delta" && typeof delta.thinking === "string") {
    // Keep the exact streamed text, including whitespace; it is covered by the signature.
    if (typeof slot.block.thinking === "string") slot.block.thinking += delta.thinking;
  } else if (slot.block.type === "thinking" && delta.type === "signature_delta" && typeof delta.signature === "string") {
    if (typeof slot.block.signature === "string") slot.block.signature += delta.signature;
    else if (slot.block.signature === undefined) slot.block.signature = delta.signature;
  } else if (delta.type === "input_json_delta" && typeof delta.partial_json === "string") {
    slot.partialJson += delta.partial_json;
  } else if (delta.type === "citations_delta" && delta.citation) {
    if (!Array.isArray(slot.block.citations)) slot.block.citations = [];
    slot.block.citations.push(delta.citation);
  }
}

function finishBlock(slot) {
  const block = slot.block;
  // Thinking belongs only to this in-memory tool turn. Never replay an unsigned,
  // unclosed or malformed block. An intentionally omitted summary may be empty:
  // Claude still requires its original non-empty signature to be passed back.
  if (block.type === "thinking") {
    return slot.stopped && typeof block.thinking === "string" &&
      typeof block.signature === "string" && block.signature.trim().length > 0
      ? block : null;
  }
  if (block.type === "redacted_thinking") {
    return slot.stopped && typeof block.data === "string" && block.data.trim().length > 0
      ? block : null;
  }
  if (block.type === "tool_use" || block.type === "server_tool_use") {
    let input = block.input && typeof block.input === "object" && !Array.isArray(block.input) ? block.input : {};
    let invalid = false;
    if (slot.partialJson) {
      try {
        const parsed = JSON.parse(slot.partialJson);
        if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) input = parsed;
        else invalid = true;
      } catch {
        invalid = true;
      }
    }
    return { type: block.type, id: block.id, name: block.name, input, invalid };
  }
  if (block.type === "text") {
    const text = { type: "text", text: typeof block.text === "string" ? block.text : "" };
    if (Array.isArray(block.citations) && block.citations.length) text.citations = block.citations;
    return text;
  }
  return block;
}

function apiBlock(block) {
  if (block.type === "tool_use" || block.type === "server_tool_use") {
    const out = { type: block.type, id: block.id, name: block.name, input: block.invalid ? {} : (block.input || {}) };
    return out;
  }
  if (block.type === "text") {
    const out = { type: "text", text: block.text };
    if (block.citations) out.citations = block.citations;
    return out;
  }
  return block;
}

function isReadBlock(block) {
  return block.type === "tool_use" && block.name === READ_NOTEBOOK_ENTRY_NAME && typeof block.id === "string" && block.id.length > 0;
}

function paragraphBreak() {
  const events = [
    { type: "content_block_start", index: 0, content_block: { type: "text", text: "" } },
    { type: "content_block_delta", index: 0, delta: { type: "text_delta", text: "\n\n" } },
    { type: "content_block_stop", index: 0 },
  ];
  return events.map((obj) => `event: ${obj.type}\ndata: ${JSON.stringify(obj)}\n\n`).join("");
}

function sseError(message) {
  return `event: error\ndata: ${JSON.stringify({ type: "error", error: { type: "api_error", message } })}\n\n`;
}

/**
 * Read one Claude SSE response.
 * Text and server-side tools (web search) are forwarded as they arrive.
 * Client tool calls are held until the message ends. If one of them is read_notebook_entry,
 * none of the client tools are forwarded — the caller runs the read and continues.
 * Otherwise the held tools are forwarded in front of message_stop, which is what the phone
 * already expects for an approval card.
 */
async function pipeResponse(response, send, isCancelled, setReader, handles = isReadBlock, observeUsage = () => {}, beforeEnding = () => {}) {
  const reader = response.body.getReader();
  setReader(reader);
  const decoder = new TextDecoder();
  let buf = "";
  let phase = "live";
  let pendingEvent = null;
  let toolLines = [];
  let currentTool = null;
  const finishedTools = [];
  const ending = [];
  let seenStop = false;
  const slots = [];
  let forwardedText = "";

  const take = (rawLine) => {
    const raw = rawLine.endsWith("\r") ? rawLine.slice(0, -1) : rawLine;
    if (phase === "tool") {
      toolLines.push(raw);
      const obj = parseData(raw);
      noteBlock(slots, obj);
      if (obj?.type === "content_block_stop") {
        finishedTools.push({ name: currentTool, lines: toolLines });
        toolLines = [];
        currentTool = null;
        phase = "live";
      }
      return;
    }
    if (raw.startsWith("event:")) {
      pendingEvent = raw;
      return;
    }
    if (raw.startsWith("data:")) {
      const obj = parseData(raw);
      try { observeUsage(obj); } catch { /* accounting must not affect streaming */ }
      if (obj?.type === "content_block_start" && obj.content_block?.type === "tool_use") {
        phase = "tool";
        currentTool = obj.content_block.name;
        toolLines = [];
        if (pendingEvent !== null) toolLines.push(pendingEvent);
        pendingEvent = null;
        toolLines.push(raw);
        noteBlock(slots, obj);
        return;
      }
      if (obj?.type === "message_delta" || obj?.type === "message_stop") {
        if (pendingEvent !== null) ending.push(pendingEvent);
        pendingEvent = null;
        ending.push(raw);
        if (obj.type === "message_stop") seenStop = true;
        return;
      }
      if (pendingEvent !== null) {
        send(pendingEvent + "\n");
        pendingEvent = null;
      }
      send(raw + "\n");
      noteBlock(slots, obj);
      if (obj?.type === "content_block_delta" && obj.delta?.type === "text_delta" && typeof obj.delta.text === "string") {
        forwardedText += obj.delta.text;
      }
      return;
    }
    if (pendingEvent !== null) {
      send(pendingEvent + "\n");
      pendingEvent = null;
    }
    send(raw + "\n");
  };

  try {
    while (!isCancelled()) {
      const { done, value } = await reader.read();
      buf += decoder.decode(value || new Uint8Array(), { stream: !done });
      let nl;
      while ((nl = buf.indexOf("\n")) >= 0) {
        take(buf.slice(0, nl));
        buf = buf.slice(nl + 1);
      }
      if (done) break;
    }
    if (buf && !isCancelled()) take(buf);
  } finally {
    setReader(null);
    try { reader.releaseLock(); } catch { /* already released */ }
  }

  if (phase === "tool") {
    finishedTools.push({ name: currentTool, lines: toolLines });
  }
  const blocks = slots.map(finishBlock).filter((block) => block !== null);
  const wantsRead = blocks.some((block) => handles(block) && finishedTools.some((tool) => tool.name === block.name));
  if (!seenStop) {
    if (wantsRead) {
      send(sseError("The reply was cut off before the read-only tool finished."));
      return { holding: false, failed: true, blocks, forwardedText };
    }
    for (const tool of finishedTools) for (const line of tool.lines) send(line + "\n");
    for (const line of ending) send(line + "\n");
    return { holding: false, failed: false, blocks, forwardedText };
  }
  if (wantsRead) {
    return { holding: true, failed: false, blocks, forwardedText };
  }
  try { beforeEnding(); } catch { /* usage is optional */ }
  for (const tool of finishedTools) for (const line of tool.lines) send(line + "\n");
  for (const line of ending) send(line + "\n");
  return { holding: false, failed: false, blocks, forwardedText };
}

function toolResultBlock(id, body) {
  const result = {
    type: "tool_result",
    tool_use_id: id,
    content: JSON.stringify(body),
  };
  if (body.error === "not_found" || body.error === "read_limit") result.is_error = true;
  return result;
}

/**
 * Stream `firstResponse` to the phone, and when Claude asks to read a notebook entry, run the
 * read and call the model again. `callModel(messages, { offerRead })` performs the next request.
 * At most MAX_FULL_NOTEBOOK_READS bodies are returned; after that (or after MAX_NOTEBOOK_READ_ROUNDS
 * tool runs) the read tool is left off so Claude answers from what she has.
 */
export function notebookReadStream({ firstResponse, entries, messages, callModel, viewEnabled = false, pauseForViews, initialFullReads = 0, initialRounds = 0, usage = null }) {
  const encoder = new TextEncoder();
  let cancelled = false;
  let reader = null;
  return new ReadableStream({
    async start(controller) {
      const send = (text) => {
        if (!cancelled) controller.enqueue(encoder.encode(text));
      };
      try {
        let response = firstResponse;
        let history = messages;
        let fullReads = initialFullReads;
        let rounds = initialRounds;
        const handles = (block) => isReadBlock(block) || (viewEnabled && isViewBlock(block));
        let forwardedText = "";
        const sendUsage = () => {
          if (usage) send("event: aura_usage\ndata: " + JSON.stringify({ type: "aura_usage", ...usage.summary() }) + "\n\n");
        };
        for (;;) {
          let model = null;
          let input = null;
          let output = null;
          const observe = (obj) => {
            if (obj?.type === "message_start") {
              model = obj.message?.model;
              input = obj.message?.usage?.input_tokens ?? null;
              output = obj.message?.usage?.output_tokens ?? null;
            }
            if (obj?.type === "message_delta") output = obj.usage?.output_tokens ?? output;
            if (obj?.type === "message_stop") usage?.record(model, input, output);
          };
          const outcome = await pipeResponse(response, send, () => cancelled, (next) => { reader = next; }, handles, observe, sendUsage);
          forwardedText += outcome.forwardedText;
          if (outcome.failed || !outcome.holding || cancelled) break;

          const readCalls = outcome.blocks.filter(isReadBlock);
          const viewCalls = viewEnabled ? outcome.blocks.filter(isViewBlock) : [];
          if ((!readCalls.length && !viewCalls.length) || (readCalls.length && rounds >= MAX_NOTEBOOK_READ_ROUNDS && !viewCalls.length)) {
            send(sseError("The notebook read didn't finish."));
            break;
          }

          const assistantBlocks = outcome.blocks.filter((block) => {
            if (block.type === "text") return Boolean(block.text);
            if (block.type === "tool_use") return viewEnabled ? true : isReadBlock(block);
            return true;
          });
          const pending = [];
          for (const call of assistantBlocks.filter((block) => block.type === "tool_use")) {
            if (viewEnabled && isViewBlock(call)) {
              pending.push({ id: call.id, view: true, input: call.invalid ? null : call.input });
            } else if (isReadBlock(call)) {
              const ran = rounds >= MAX_NOTEBOOK_READ_ROUNDS
                ? { full: false, body: { error: "read_limit", message: "The Notebook read limit has been reached." } }
                : call.invalid
                  ? notFound("The request to read an entry was incomplete. Pass entry_id or search.")
                  : readNotebookEntry(entries, call.input, { fullReads });
              if (ran.full) fullReads += 1;
              pending.push({ id: call.id, result: toolResultBlock(call.id, ran.body) });
            } else {
              // Finish read-only tools first. Never perform a side effect in a continuation.
              pending.push({ id: call.id, result: { type: "tool_result", tool_use_id: call.id,
                is_error: true, content: "This action has not been performed. Finish reading first, then propose the action separately if still requested." } });
            }
          }
          if (readCalls.length) rounds += 1;
          history = history.concat([{ role: "assistant", content: assistantBlocks.map(apiBlock) }]);

          if (forwardedText.length > 0 && !/\s$/.test(forwardedText)) {
            send(paragraphBreak());
            forwardedText += "\n\n";
          }

          if (viewCalls.length) {
            // Send only requested selectors and an opaque authenticated continuation to
            // the phone. The next authenticated POST returns the selected pixels.
            const token = await pauseForViews({ history, pending, fullReads, rounds });
            if (cancelled) break;
            const event = { type: "aura_view_library", continuation: token,
              requests: pending.filter((item) => item.view).map(({ id, input }) => ({ id, input })) };
            try { sendUsage(); } catch { /* usage is optional */ }
            send("event: aura_view_library\ndata: " + JSON.stringify(event) + "\n\n");
            break;
          }
          history = history.concat([{ role: "user", content: pending.map((item) => item.result) }]);
          const offerRead = fullReads < MAX_FULL_NOTEBOOK_READS && rounds < MAX_NOTEBOOK_READ_ROUNDS;
          response = await callModel(history, { offerRead });
        }
        if (!cancelled) controller.close();
      } catch (e) {
        const message = e instanceof Error && e.message ? e.message : "The notebook read failed.";
        try { send(sseError(message)); } catch { /* controller already closed */ }
        try { controller.close(); } catch { /* already closed */ }
      }
    },
    cancel() {
      cancelled = true;
      try { reader?.cancel(); } catch { /* ignore */ }
    },
  });
}
