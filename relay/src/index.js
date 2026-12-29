// Aura relay: lets the Android app talk to Claude without putting the Anthropic API key in the app.
//
// POST /v1/chat   Authorization: Bearer <Firebase ID token>
//   body: { "system": "...", "messages": [...], "notebook": [ optional full entries ] }
//   response: Anthropic Messages API server-sent events. Passed through unchanged, unless Claude
//             calls read_notebook_entry: the relay runs that read and calls Claude again with the
//             result, still inside this one response (see notebook.js).
// POST /v1/nova   same sign-in and chat limits, one apartment message and state to OpenAI.
// POST /v1/speak  same sign-in; body: { "text": "..." }; response: MP3 audio from ElevenLabs.
// POST /v1/image, /v1/video, GET /v1/video/status, /v1/video/content: images and videos made by
//                 OpenAI, same sign-in (see media.js).
// GET  /health    no auth; reports only whether chat, speech and media are configured, and whether
//                  the daily limits (USAGE store) are on.
// GET  /v1/usage  today's estimated spending and the cap, for the signed-in user.
//
// Only Firebase users listed in ALLOWED_UIDS may call /v1/chat. The model, output limit and
// request size are fixed here, so a stolen token cannot pick an expensive model or huge outputs.
//
// Environment:
//   ANTHROPIC_API_KEY   secret
//   ALLOWED_UIDS        secret, comma-separated Firebase user IDs ("access IDs" shown in Aura's Settings)
//   FIREBASE_PROJECT_ID var, the Firebase project the app signs in to
//   ANTHROPIC_MODEL     var, default claude-sonnet-5-5
//   ANTHROPIC_QUICK_MODEL var, default claude-haiku-5-5: used when the app marks a request "quick"
//                       (spoken conversation), except when Claude may write a program
//   MAX_OUTPUT_TOKENS   var, default 2048
//   DAILY_CHAT_LIMIT    var, default 300: chat requests per user per day (needs the USAGE binding)
//   DAILY_SPEAK_LIMIT   var, default 150: speech requests per user per day (needs the USAGE binding)
//   DAILY_SEARCH_LIMIT  var, default 100: chat requests with web search per user per day (needs USAGE)
//   DAILY_SPEND_LIMIT_USD var, default 3: estimated dollars per user per day across Claude, speech
//                       and media; 0 turns it off (needs USAGE; see spend.js)
//   WEB_SEARCH_MAX_USES var, default 3: most web searches Claude may run for one reply
//   WEB_FETCH_MAX_USES  var, default 3: most links Claude may open for one reply
//   USAGE               optional KV namespace that holds the daily counts
//   OPENAI_API_KEY and the other media settings: see media.js

import { MEDIA_TOOLS, MEDIA_PATHS, MediaError, handleMedia, mediaConfigured } from "./media.js";
import { keyRejectedMessage } from "./keys.js";
import { handleListen } from "./listen.js";
import { askGrok } from "./grok.js";
import { askNova } from "./nova.js";
import { askNovaAudio, readLimitedJson, validateAudioTurn, validateStarSpeech, speakStarPcm, LIVE_AUDIO_COST_ESTIMATE } from "./live-audio.js";
import { addSpend, claudeCostUsd, mediaCostUsd, speechCostUsd, spendLimitMessage, spendLimitUsd, spentTodayUsd, withinSpendLimit } from "./spend.js";
import { READ_NOTEBOOK_TOOL, NotebookInputError, cleanNotebook, notebookReadStream, MAX_FULL_NOTEBOOK_READS, MAX_NOTEBOOK_READ_ROUNDS } from "./notebook.js";
import { VIEW_LIBRARY_TOOL, INFO_LIBRARY_TOOL, VIDEO_LIBRARY_TOOL, sealViewState, openViewState, mergeViewResults } from "./library-view.js";

const JWKS_URL = "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
const ANTHROPIC_URL = "https://api.anthropic.com/v1/messages";
const ANTHROPIC_VERSION = "2023-06-01";
const DEFAULT_MODEL = "claude-sonnet-5-5";
const DEFAULT_QUICK_MODEL = "claude-haiku-5-5";

/** The model for one chat request: the quick model for spoken conversation, else the main one. */
export function chatModel(env, chat) {
  if (chat?.quick && !chat.programs) return env.ANTHROPIC_QUICK_MODEL || DEFAULT_QUICK_MODEL;
  return env.ANTHROPIC_MODEL || DEFAULT_MODEL;
}
const DEFAULT_MAX_OUTPUT_TOKENS = 2048;
const MAX_MESSAGES = 40;
const MAX_TOTAL_CHARS = 100_000;
// Room for a shared project's notes (the app sends at most ~18k characters of notes).
const MAX_SYSTEM_CHARS = 32_000;
const CLOCK_SKEW_SECONDS = 60;

// Changes Claude may PROPOSE. Defined here, never taken from the app, so a modified app cannot
// add tools. They only describe a change; the app shows it as a card and nothing happens until
// the user taps Approve on the phone.
export const MEMORY_CATEGORIES = ["PREFERENCE", "FACT", "GOAL", "CONTEXT", "IDENTITY_RULE"];
const REASON = { type: "string", maxLength: 300, description: "One short sentence: why this helps the user." };
// Offered only when the user attached pictures or a video to the newest message ("library": true).
// It keeps them in Aura's library on the phone under a name; nothing leaves the phone, and only what
// the user attached to that message can be saved.
export const LIBRARY_TOOL = {
  name: "save_to_library",
  description:
    "Save the pictures or video the user attached to their newest message in Aura's library on their phone, under a name " +
    "(for example \"star\" for a character). Use it when the user asks to save, keep or remember what they attached. " +
    "With reference true, Aura shows you those pictures again whenever the user mentions the name, so you can keep a " +
    "character or object consistent. Only saves this message's attachments; it can't save anything else.",
  input_schema: {
    type: "object",
    properties: {
      label: { type: "string", maxLength: 60, description: "The name to save them under, as the user said it." },
      reference: { type: "boolean", description: "True to show you these pictures when the user mentions the name later (usually what they want)." },
    },
    required: ["label", "reference"],
    additionalProperties: false,
  },
};

// Offered only when the chat has a picture Starai made ("madePicture": true). Proposes saving the
// newest one to the user's library; the app shows a card with a thumbnail and saves only on approval.
export const SAVE_PICTURE_TOOL = {
  name: "propose_save_picture",
  description:
    "Suggest saving the newest picture or sticker YOU made in this chat to the user's library, under a name (for " +
    "example \"starai\" for a character). Use it when the user asks to save or keep a picture you made. With reference " +
    "true, Aura shows that picture (and its description) again when the user mentions the name, to keep a character consistent. The user " +
    "approves it on a card; it is not saved until then. For pictures the user attached, use save_to_library instead. " +
    "Name a folder (for example \"Starai stickers\") when the user asks for one or the picture belongs with a set they keep there.",
  input_schema: {
    type: "object",
    properties: {
      label: { type: "string", minLength: 1, maxLength: 60, description: "The name to save it under, as the user said it." },
      reference: { type: "boolean", description: "True to use it as a reference for that name later (usually what they want for a character)." },
      description: {
        type: "string",
        maxLength: 500,
        description:
          "Optional: a short plain-text description of what's in the picture (key traits, colours, style), sent with the " +
          "reference whenever the name is mentioned. The user can edit it on the card.",
      },
      folder: {
        type: "string",
        maxLength: 40,
        description:
          "Optional: the library folder to keep it in, e.g. \"Starai stickers\". Created if it doesn't exist (names ignore case). " +
          "Leave it out to save it unsorted. The user can change it on the card.",
      },
    },
    required: ["label", "reference"],
    additionalProperties: false,
  },
};

export const PROPOSAL_TOOLS = [
  {
    name: "propose_save_memory",
    description:
      "Suggest saving one durable fact or preference the user stated, so Aura remembers it. " +
      "Only for things the user said about themselves; the user must approve it in the app.",
    input_schema: {
      type: "object",
      properties: {
        text: { type: "string", minLength: 1, maxLength: 500, description: "The memory, in the user's terms." },
        category: { type: "string", enum: MEMORY_CATEGORIES },
        importance: { type: "integer", minimum: 1, maximum: 5 },
        reason: REASON,
      },
      required: ["text", "category", "importance", "reason"],
    },
  },
  {
    name: "propose_create_project",
    description: "Suggest creating a project in the user's Project Library. The user must approve it in the app.",
    input_schema: {
      type: "object",
      properties: {
        title: { type: "string", minLength: 1, maxLength: 80 },
        description: { type: "string", maxLength: 1000 },
        reason: REASON,
      },
      required: ["title", "description", "reason"],
    },
  },
  {
    name: "propose_add_milestone",
    description:
      "Suggest adding a milestone to one of the user's projects. You cannot see their projects; use the project " +
      "name the user gave. The user picks the project and approves it in the app.",
    input_schema: {
      type: "object",
      properties: {
        project_title: { type: "string", maxLength: 80 },
        milestone_title: { type: "string", minLength: 1, maxLength: 120 },
        reason: REASON,
      },
      required: ["project_title", "milestone_title", "reason"],
    },
  },
  {
    name: "propose_add_todo",
    description:
      "Suggest adding a to-do to the user's list. You cannot see their existing to-dos or projects; use the " +
      "project name the user gave, if any. A due date is a date only. Add remind_at only when the user asks to be " +
      "reminded at a time; the reminder is set on their phone only if they approve it in the app.",
    input_schema: {
      type: "object",
      properties: {
        title: { type: "string", minLength: 1, maxLength: 200 },
        notes: { type: "string", maxLength: 2000 },
        due_date: { type: "string", pattern: "^\\d{4}-\\d{2}-\\d{2}$", maxLength: 10, description: "YYYY-MM-DD, only if the user gave a date." },
        remind_at: {
          type: "string",
          pattern: "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}$",
          maxLength: 16,
          description: "YYYY-MM-DDTHH:MM in the user's local time, only if they asked to be reminded at a time. Must be in the future.",
        },
        project_title: { type: "string", maxLength: 80 },
        reason: REASON,
      },
      required: ["title", "reason"],
    },
  },
  {
    name: "propose_complete_todo",
    description:
      "Suggest marking one of the user's open to-dos as done, when they say they did it. Only for a to-do in the " +
      "open to-do list you were shown; use its id and title exactly as listed. If no to-do list was shown, the user " +
      "hasn't shared their to-dos: say so instead of guessing. The user approves it in the app.",
    input_schema: {
      type: "object",
      properties: {
        todo_id: { type: "integer", minimum: 1, description: "The id shown before the to-do, as [id N]." },
        todo_title: { type: "string", minLength: 1, maxLength: 200, description: "The to-do's title exactly as listed." },
        reason: REASON,
      },
      required: ["todo_id", "todo_title", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_edit_todo",
    description:
      "Suggest changing one of the user's open to-dos: its title, notes or due date. Only for a to-do in the open " +
      "to-do list you were shown; use its id and title exactly as listed (if none was shown, the user hasn't shared " +
      "their to-dos: say so instead of guessing). Give only the fields that change. You can't " +
      "see a to-do's notes, so new notes replace them. The user sees the before and after and approves it in the app.",
    input_schema: {
      type: "object",
      properties: {
        todo_id: { type: "integer", minimum: 1, description: "The id shown before the to-do, as [id N]." },
        todo_title: { type: "string", minLength: 1, maxLength: 200, description: "The to-do's current title exactly as listed." },
        new_title: { type: "string", minLength: 1, maxLength: 200 },
        new_notes: { type: "string", maxLength: 2000 },
        new_due_date: { type: "string", pattern: "^\\d{4}-\\d{2}-\\d{2}$", maxLength: 10, description: "YYYY-MM-DD." },
        clear_due_date: { type: "boolean", description: "True to remove the due date." },
        reason: REASON,
      },
      required: ["todo_id", "todo_title", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_edit_picture",
    description:
      "Suggest changing one of the user's library pictures, stickers or videos: its name, its description, or whether " +
      "you're shown it when its name is mentioned. Only for an item listed as [picture id N]; use its id and name exactly as " +
      "listed. Give only what changes. The user sees the before and after and approves it in the app.",
    input_schema: {
      type: "object",
      properties: {
        picture_id: { type: "integer", minimum: 1, description: "The id shown as [picture id N]." },
        picture_name: { type: "string", minLength: 1, maxLength: 60, description: "Its current name exactly as listed." },
        new_name: { type: "string", minLength: 1, maxLength: 60 },
        new_description: { type: "string", maxLength: 500, description: "Replaces the whole description; empty removes it." },
        reference: { type: "boolean", description: "True to be shown it when its name is mentioned, false to stop. Pictures only." },
        reason: REASON,
      },
      required: ["picture_id", "picture_name", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_move_picture",
    description:
      "Suggest filing one or more library pictures, stickers or videos listed as [picture id N] into a library folder, " +
      "e.g. \"Starai anim - sitting\". Use each picture's id and name exactly as listed. The folders that exist are listed " +
      "too: reuse an existing folder's name (names ignore capital letters) rather than making a lookalike. Set create_folder " +
      "true only when the folder is not in the list. Several pictures can go in one proposal. The user sees each picture's " +
      "folder before and after and approves it in the app; nothing moves (and no folder is made) until then.",
    input_schema: {
      type: "object",
      properties: {
        pictures: {
          type: "array",
          minItems: 1,
          maxItems: 20,
          description: "The pictures to move.",
          items: {
            type: "object",
            properties: {
              id: { type: "integer", minimum: 1, description: "The id shown as [picture id N]." },
              name: { type: "string", minLength: 1, maxLength: 60, description: "Its current name exactly as listed." },
            },
            required: ["id", "name"],
            additionalProperties: false,
          },
        },
        folder: { type: "string", minLength: 1, maxLength: 40, description: "The folder to move them into." },
        create_folder: { type: "boolean", description: "True to create the folder when it doesn't exist yet." },
        reason: REASON,
      },
      required: ["pictures", "folder", "create_folder", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_edit_memory",
    description:
      "Suggest new text for one of the user's memories marked [memory id N] (memories saved from chat). Use it to fix " +
      "or update what it says. The user sees the before and after and approves it in the app.",
    input_schema: {
      type: "object",
      properties: {
        memory_id: { type: "integer", minimum: 1, description: "The id shown as [memory id N]." },
        new_text: { type: "string", minLength: 1, maxLength: 500, description: "The whole new memory text." },
        reason: REASON,
      },
      required: ["memory_id", "new_text", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_add_notebook_entry",
    description:
      "Suggest a new entry in the user's Notebook, which you are shown in every chat: a title, its text, and an optional " +
      "open question still to answer. Use it when the user wants something written down for later. The user edits and " +
      "approves it in the app.",
    input_schema: {
      type: "object",
      properties: {
        title: { type: "string", minLength: 1, maxLength: 120 },
        body: { type: "string", maxLength: 4000, description: "The entry's text." },
        open_question: { type: "string", maxLength: 300, description: "A question still to answer, if any." },
        reason: REASON,
      },
      required: ["title", "body", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_song",
    description:
      "Suggest a song for the shared Spotify playlist the user and you build together (mostly on drives): its title " +
      "and artist. Suggest a real, existing song. The user approves or dismisses it later in the app; only approved " +
      "songs are added.",
    input_schema: {
      type: "object",
      properties: {
        title: { type: "string", minLength: 1, maxLength: 200 },
        artist: { type: "string", minLength: 1, maxLength: 200 },
        reason: REASON,
      },
      required: ["title", "artist", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_edit_notebook_entry",
    description:
      "Suggest a change to a Notebook entry: a new title, new text, a new open question (empty to remove it), or " +
      "marking its question resolved (or open again). Give only what changes, and use the entry's id and its current " +
      "title. You may send new_body only when you have read that entry in full during this chat: either its text was " +
      "shown in full in the notebook section (not marked […shortened], and not a title-only line) or read_notebook_entry " +
      "returned its full body. Otherwise leave the text out of the proposal. The user sees the before and after and " +
      "approves it in the app; nothing changes until then.",
    input_schema: {
      type: "object",
      properties: {
        entry_id: { type: "integer", minimum: 1, description: "The id shown as [entry id N]." },
        entry_title: { type: "string", minLength: 1, maxLength: 120, description: "Its title exactly as listed." },
        new_title: { type: "string", minLength: 1, maxLength: 120 },
        new_body: { type: "string", maxLength: 4000, description: "The whole new text." },
        new_open_question: { type: "string", maxLength: 300 },
        resolved: { type: "boolean" },
        reason: REASON,
      },
      required: ["entry_id", "entry_title", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_edit_project",
    description:
      "Suggest renaming one of the user's projects or changing its description. Only for a project listed as " +
      "[project id N]; use its id and name exactly as listed (if no project list was shown, say you can't see their " +
      "projects instead of guessing). Give only what changes. You can't see a project's description, so a new one " +
      "replaces it. The user sees the before and after.",
    input_schema: {
      type: "object",
      properties: {
        project_id: { type: "integer", minimum: 1, description: "The id shown as [project id N]." },
        project_title: { type: "string", minLength: 1, maxLength: 120, description: "Its current name exactly as listed." },
        new_title: { type: "string", minLength: 1, maxLength: 80 },
        new_description: { type: "string", maxLength: 1000 },
        reason: REASON,
      },
      required: ["project_id", "project_title", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_edit_milestone",
    description:
      "Suggest renaming one of the user's milestones. Only for a milestone listed as [milestone id N]; use its id and " +
      "name exactly as listed. The user sees the before and after.",
    input_schema: {
      type: "object",
      properties: {
        milestone_id: { type: "integer", minimum: 1, description: "The id shown as [milestone id N]." },
        milestone_title: { type: "string", minLength: 1, maxLength: 120, description: "Its current name exactly as listed." },
        new_title: { type: "string", minLength: 1, maxLength: 120 },
        reason: REASON,
      },
      required: ["milestone_id", "milestone_title", "new_title", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_delete_item",
    description:
      "Suggest removing one listed item: a library picture ([picture id N]), a memory ([memory id N]), a program " +
      "([program id N]), a project ([project id N]) or a milestone ([milestone id N]), e.g. an old version the user " +
      "replaced. Use its id and name exactly as listed (for a memory, its text or at least its start). Removing a project " +
      "also removes its milestones, notes and chat; its to-dos and programs stay. Nothing is removed unless the user " +
      "approves; they can undo it for 30 seconds.",
    input_schema: {
      type: "object",
      properties: {
        kind: { type: "string", enum: ["picture", "memory", "program", "project", "milestone"] },
        item_id: { type: "integer", minimum: 1, description: "The id shown in the list." },
        item_name: { type: "string", minLength: 1, maxLength: 500, description: "Its name (or a memory's text) exactly as listed." },
        reason: REASON,
      },
      required: ["kind", "item_id", "item_name", "reason"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_upgrade",
    description:
      "Draft an improvement to yourself (Starai, inside the Aura app) as a GitHub issue. Use it when the user asks how " +
      "you or the app could be better, or hits something you can't do. It is only a draft: the user reads it in the " +
      "app, approves or dismisses it, and may copy it. Nothing is filed on GitHub.",
    input_schema: {
      type: "object",
      properties: {
        title: { type: "string", minLength: 1, maxLength: 100, description: "A short issue title." },
        what: { type: "string", minLength: 1, maxLength: 1500, description: "What should change, from the user's side." },
        reason: { type: "string", minLength: 1, maxLength: 1500, description: "Why it helps: the problem it solves." },
        approach: { type: "string", minLength: 1, maxLength: 2000, description: "A suggested way to build it." },
        acceptance_criteria: {
          type: "array",
          minItems: 1,
          maxItems: 8,
          items: { type: "string", minLength: 1, maxLength: 200 },
          description: "Checks that show it's done, one per item.",
        },
        labels: {
          type: "array",
          maxItems: 5,
          items: { type: "string", minLength: 1, maxLength: 30 },
          description: "Suggested GitHub labels, lower case (for example enhancement, ui, voice, privacy).",
        },
      },
      required: ["title", "what", "reason", "approach", "acceptance_criteria"],
      additionalProperties: false,
    },
  },
];

// Programs (design: "Starai programs"). Offered only when the user's "Let Starai make programs"
// switch is on ("programs": true). A program is ONE self-contained web page that runs in a sealed
// sandbox on the phone (no internet, no files, no Aura data). These tools only propose; the app
// shows a card with a preview and nothing is saved or changed until the user approves it.
export const MAX_PROGRAM_CHARS = 60_000;
// Replies are normally short; a whole program needs room, so these requests get a larger cap.
export const PROGRAM_MAX_OUTPUT_TOKENS = 8192;
const PROGRAM_PAGE = {
  type: "string",
  minLength: 1,
  maxLength: MAX_PROGRAM_CHARS,
  description:
    "The complete program: ONE HTML document with all CSS and JavaScript inline. It runs offline in a sealed " +
    "sandbox: no network requests, no external scripts, fonts or images (use inline SVG or data: URLs), no file, " +
    "camera, microphone or location access, no pop-ups. localStorage works and is private to this program. " +
    "Make it work on a phone screen, in light and dark.",
};
export const PROGRAM_TOOLS = [
  {
    name: "propose_program",
    description:
      "Propose a small program for the user: a calculator, tracker, checklist, timer, quiz, small game or similar, " +
      "as one self-contained web page. Use it when the user asks you to make, build or code something they can use. " +
      "The user previews it and approves saving it in the app.",
    input_schema: {
      type: "object",
      properties: {
        title: { type: "string", minLength: 1, maxLength: 60 },
        description: { type: "string", maxLength: 300, description: "One or two sentences: what it does." },
        html: PROGRAM_PAGE,
        project_title: { type: "string", maxLength: 80, description: "Only if the user named a project to keep it in." },
      },
      required: ["title", "description", "html"],
      additionalProperties: false,
    },
  },
  {
    name: "propose_program_change",
    description:
      "Propose a new version of a saved program. Only when the user's message includes that program's code " +
      "(shown between <<PROGRAM id=...>> markers). Send the whole new page, not a diff. The user previews and approves it.",
    input_schema: {
      type: "object",
      properties: {
        program_id: { type: "integer", minimum: 1, description: "The id from the <<PROGRAM id=...>> marker." },
        summary: { type: "string", minLength: 1, maxLength: 200, description: "One line: what changed." },
        html: PROGRAM_PAGE,
      },
      required: ["program_id", "summary", "html"],
      additionalProperties: false,
    },
  },
];

// Speech (ElevenLabs). The key is a relay secret; voice, model and the text limit are fixed here,
// so the app can't pick another voice or send long texts that burn credits.
const ELEVENLABS_URL = "https://api.elevenlabs.io/v1/text-to-speech";
export const MAX_SPEECH_CHARS = 1500;

/** Added to the system prompt when the app allows pictures and videos but the relay has no OpenAI key. */
export const MEDIA_UNAVAILABLE_NOTE =
  "Creating pictures, stickers and videos isn't set up on Aura's relay yet (it has no OpenAI key), so you have no " +
  "generate_image or generate_video tool. If the user asks for one, say plainly that it isn't available yet and that the " +
  "OPENAI_API_KEY secret needs to be added to the relay. Never say you are making one.";
const DEFAULT_TTS_MODEL = "eleven_flash_v2_5";

/**
 * Per-user request limits (Cloudflare rate-limiting bindings, set in wrangler.toml), a guard against
 * a runaway loop or a stolen token burning credits. If a binding is missing or errors, the request
 * is allowed (fail open): the Anthropic/ElevenLabs spend limits are the hard backstop.
 */
export async function withinLimit(limiter, uid) {
  if (!limiter || typeof limiter.limit !== "function") return true;
  try {
    const { success } = await limiter.limit({ key: uid });
    return success !== false;
  } catch {
    return true;
  }
}

export const DEFAULT_DAILY_CHAT_LIMIT = 300;
export const DEFAULT_DAILY_SPEAK_LIMIT = 150;
export const DEFAULT_DAILY_SEARCH_LIMIT = 100;
export const DEFAULT_WEB_SEARCH_MAX_USES = 3;
const MAX_WEB_SEARCH_MAX_USES = 10;
export const DEFAULT_WEB_FETCH_MAX_USES = 3;
// Longest page text Claude gets from one link, so a huge page can't make one reply expensive.
export const WEB_FETCH_MAX_CONTENT_TOKENS = 20_000;

/**
 * Anthropic's web search tool, added only when the app asks for it ("web": true, the user's switch).
 * It runs on Anthropic's side; the relay never fetches anything itself. Each search is billed, so
 * the number per reply is capped here, not by the app.
 */
export function webSearchTool(env) {
  const configured = Number(env.WEB_SEARCH_MAX_USES);
  const maxUses = Number.isInteger(configured) && configured >= 1
    ? Math.min(configured, MAX_WEB_SEARCH_MAX_USES)
    : DEFAULT_WEB_SEARCH_MAX_USES;
  return { type: "web_search_20260209", name: "web_search", max_uses: maxUses };
}

/**
 * Anthropic's web fetch tool, added only when the app asks for it ("fetch": true: the user's switch,
 * and a link in the conversation). It can open only addresses that already appear in the
 * conversation, and runs on Anthropic's side; the relay never fetches anything itself. It costs
 * no more than the page text it reads, which is capped per page.
 */
export function webFetchTool(env) {
  const configured = Number(env.WEB_FETCH_MAX_USES);
  const maxUses = Number.isInteger(configured) && configured >= 1
    ? Math.min(configured, MAX_WEB_SEARCH_MAX_USES)
    : DEFAULT_WEB_FETCH_MAX_USES;
  return { type: "web_fetch_20260209", name: "web_fetch", max_uses: maxUses, max_content_tokens: WEB_FETCH_MAX_CONTENT_TOKENS };
}

/**
 * Per-user daily cap, counted in the USAGE key-value store under "<kind>:<user>:<UTC date>".
 * The per-minute limits alone still allow about 21,600 requests a day; this stops a stolen token
 * or a runaway loop long before that. Returns false once the day's count has reached [limit].
 *
 * Like the per-minute limits it fails open: without the binding, or if the store errors, the
 * request is allowed, because the Anthropic/ElevenLabs spend limits are the hard backstop. The
 * store is eventually consistent, so a burst of simultaneous requests can overshoot by a few.
 */
export async function withinDailyLimit(store, kind, uid, limit, nowMs) {
  if (!store || typeof store.get !== "function" || typeof store.put !== "function") return true;
  if (!Number.isFinite(limit) || limit <= 0) return true;
  const key = `${kind}:${uid}:${new Date(nowMs).toISOString().slice(0, 10)}`;
  try {
    const used = Number(await store.get(key)) || 0;
    if (used >= limit) return false;
    // Kept for two days, then the store removes it by itself.
    await store.put(key, String(used + 1), { expirationTtl: 2 * 86400 });
    return true;
  } catch {
    return true;
  }
}

export class RelayError extends Error {
  constructor(status, code, message) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

function json(status, body) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}

function errorResponse(e) {
  return json(e.status, { error: { type: e.code, message: e.message } });
}

function base64UrlToBytes(s) {
  const b64 = s.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((s.length + 3) % 4);
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function decodeJsonPart(part) {
  return JSON.parse(new TextDecoder().decode(base64UrlToBytes(part)));
}

// A token naming a key we don't have may mean Google rotated its keys early, so the keys are
// fetched again, but at most this often. Without the pause, anyone could make the relay download
// the keys on every request just by sending made-up key IDs (audit 03, A3-04).
export const UNKNOWN_KEY_REFETCH_MS = 5 * 60 * 1000;

/** Caches Google's signing keys for Firebase ID tokens, honouring Cache-Control max-age. */
export function createKeyStore(fetchImpl, now) {
  let cache = { keys: null, expiresAt: 0, fetchedAt: 0 };
  return async function getKey(kid) {
    const stale = !cache.keys || now() >= cache.expiresAt;
    const unknownKeyRetry = !stale && !cache.keys.has(kid) && now() - cache.fetchedAt >= UNKNOWN_KEY_REFETCH_MS;
    if (stale || unknownKeyRetry) {
      const res = await fetchImpl(JWKS_URL);
      if (!res.ok) throw new RelayError(503, "auth_unavailable", "Could not fetch sign-in verification keys.");
      const maxAge = Number(/max-age=(\d+)/.exec(res.headers.get("cache-control") || "")?.[1] || 3600);
      const body = await res.json();
      const keys = new Map();
      for (const jwk of body.keys || []) {
        const key = await crypto.subtle.importKey(
          "jwk",
          { kty: jwk.kty, n: jwk.n, e: jwk.e, alg: "RS256", ext: true },
          { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
          false,
          ["verify"]
        );
        keys.set(jwk.kid, key);
      }
      cache = { keys, expiresAt: now() + Math.min(maxAge, 86400) * 1000, fetchedAt: now() };
    }
    return cache.keys.get(kid) || null;
  };
}

/** Verifies a Firebase ID token and returns its user ID. Throws RelayError(401) otherwise. */
export async function verifyFirebaseIdToken(token, projectId, getKey, now) {
  const parts = (token || "").split(".");
  if (parts.length !== 3) throw new RelayError(401, "unauthenticated", "Missing or malformed sign-in token.");
  let header, payload;
  try {
    header = decodeJsonPart(parts[0]);
    payload = decodeJsonPart(parts[1]);
  } catch {
    throw new RelayError(401, "unauthenticated", "Malformed sign-in token.");
  }
  if (header.alg !== "RS256" || !header.kid) throw new RelayError(401, "unauthenticated", "Unsupported sign-in token.");

  const key = await getKey(header.kid);
  if (!key) throw new RelayError(401, "unauthenticated", "Unknown sign-in token key.");
  const valid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5",
    key,
    base64UrlToBytes(parts[2]),
    new TextEncoder().encode(`${parts[0]}.${parts[1]}`)
  );
  if (!valid) throw new RelayError(401, "unauthenticated", "Invalid sign-in token signature.");

  const t = Math.floor(now() / 1000);
  if (payload.aud !== projectId) throw new RelayError(401, "unauthenticated", "Sign-in token is for a different project.");
  if (payload.iss !== `https://securetoken.google.com/${projectId}`) throw new RelayError(401, "unauthenticated", "Sign-in token has the wrong issuer.");
  if (typeof payload.exp !== "number" || payload.exp + CLOCK_SKEW_SECONDS < t) throw new RelayError(401, "token_expired", "Sign-in token has expired.");
  if (typeof payload.iat !== "number" || payload.iat - CLOCK_SKEW_SECONDS > t) throw new RelayError(401, "unauthenticated", "Sign-in token is not yet valid.");
  if (typeof payload.sub !== "string" || payload.sub.length === 0 || payload.sub.length > 128) throw new RelayError(401, "unauthenticated", "Sign-in token has no user.");
  return payload.sub;
}

// Images may come with the newest user message. The app sends them already shrunk (about
// 1,568 pixels on the long side, JPEG); these limits only stop oversized or abusive requests.
export const MAX_IMAGE_BASE64_CHARS = 4_000_000;
// Up to 6 pictures, plus still frames when a video is attached.
export const MAX_IMAGES = 20;
export const MAX_TOTAL_IMAGE_BASE64_CHARS = 16_000_000;
const IMAGE_MEDIA_TYPES = ["image/jpeg", "image/png", "image/webp", "image/gif"];
const BASE64 = /^[A-Za-z0-9+/]+={0,2}$/;

/**
 * The newest user message may be a list of blocks instead of text: 1 to MAX_IMAGES images, then at
 * most one text block. The blocks are rebuilt here from the checked fields only, so nothing else
 * the app puts in them reaches the Claude API.
 */
function cleanBlocks(content, i) {
  const bad = (why) => new RelayError(400, "invalid_request", `messages[${i}]: ${why}`);
  if (!Array.isArray(content) || content.length === 0 || content.length > MAX_IMAGES + 1) {
    throw bad(`content must be text, or 1 to ${MAX_IMAGES + 1} blocks.`);
  }
  const images = [];
  let text = null;
  let imageChars = 0;
  for (const block of content) {
    if (block?.type === "image" && text === null) {
      if (images.length === MAX_IMAGES) throw bad(`at most ${MAX_IMAGES} images are allowed.`);
      const source = block.source;
      if (source?.type !== "base64" || !IMAGE_MEDIA_TYPES.includes(source.media_type) || typeof source.data !== "string") {
        throw bad("an image must be base64 JPEG, PNG, WebP or GIF.");
      }
      if (source.data.length > MAX_IMAGE_BASE64_CHARS) {
        throw new RelayError(413, "request_too_large", "An image is too large.");
      }
      imageChars += source.data.length;
      if (imageChars > MAX_TOTAL_IMAGE_BASE64_CHARS) {
        throw new RelayError(413, "request_too_large", "The images are too large together.");
      }
      if (source.data.length === 0 || source.data.length % 4 !== 0 || !BASE64.test(source.data)) throw bad("the image data isn't valid base64.");
      images.push({ type: "image", source: { type: "base64", media_type: source.media_type, data: source.data } });
    } else if (block?.type === "text" && text === null && typeof block.text === "string") {
      if (block.text.trim() === "") {
        if (images.length === 0) throw bad("a text block needs text.");
        text = false; // an empty question after the images: nothing to send, but nothing may follow
      } else {
        text = { type: "text", text: block.text };
      }
    } else {
      throw bad("only images followed by one text block are allowed.");
    }
  }
  if (images.length === 0) throw bad("blocks are only for sending images; send plain text otherwise.");
  return { blocks: [...images, ...(text ? [text] : [])], textLength: text ? text.text.length : 0 };
}

/** Validates and normalises the app's request body. Throws RelayError(400). */
export function validateChatBody(body) {
  if (!body || typeof body !== "object") throw new RelayError(400, "invalid_request", "Body must be a JSON object.");
  const { system, messages } = body;
  if (system !== undefined && (typeof system !== "string" || system.length > MAX_SYSTEM_CHARS)) {
    throw new RelayError(400, "invalid_request", `system must be a string of at most ${MAX_SYSTEM_CHARS} characters.`);
  }
  if (!Array.isArray(messages) || messages.length === 0 || messages.length > MAX_MESSAGES) {
    throw new RelayError(400, "invalid_request", `messages must contain 1 to ${MAX_MESSAGES} items.`);
  }
  let total = 0;
  const last = messages.length - 1;
  const clean = messages.map((m, i) => {
    // Only the newest message, from the user, may carry images.
    if (i === last && m?.role === "user" && Array.isArray(m.content)) {
      const { blocks, textLength } = cleanBlocks(m.content, i);
      total += textLength;
      return { role: "user", content: blocks };
    }
    if (!m || (m.role !== "user" && m.role !== "assistant") || typeof m.content !== "string" || m.content.trim() === "") {
      throw new RelayError(400, "invalid_request", `messages[${i}] needs role user/assistant and non-empty text content.`);
    }
    total += m.content.length;
    return { role: m.role, content: m.content };
  });
  if (total > MAX_TOTAL_CHARS) throw new RelayError(413, "request_too_large", "Conversation is too long for one request.");
  if (clean[0].role !== "user" || clean[clean.length - 1].role !== "user") {
    throw new RelayError(400, "invalid_request", "The conversation must start and end with a user message.");
  }
  if (body.actions !== undefined && typeof body.actions !== "boolean") {
    throw new RelayError(400, "invalid_request", "actions must be true or false.");
  }
  if (body.web !== undefined && typeof body.web !== "boolean") {
    throw new RelayError(400, "invalid_request", "web must be true or false.");
  }
  if (body.fetch !== undefined && typeof body.fetch !== "boolean") {
    throw new RelayError(400, "invalid_request", "fetch must be true or false.");
  }
  if (body.media !== undefined && typeof body.media !== "boolean") {
    throw new RelayError(400, "invalid_request", "media must be true or false.");
  }
  if (body.library !== undefined && typeof body.library !== "boolean") {
    throw new RelayError(400, "invalid_request", "library must be true or false.");
  }
  if (body.programs !== undefined && typeof body.programs !== "boolean") {
    throw new RelayError(400, "invalid_request", "programs must be true or false.");
  }
  if (body.quick !== undefined && typeof body.quick !== "boolean") {
    throw new RelayError(400, "invalid_request", "quick must be true or false.");
  }
  if (body.madePicture !== undefined && typeof body.madePicture !== "boolean") {
    throw new RelayError(400, "invalid_request", "madePicture must be true or false.");
  }
  if (body.view_library !== undefined && typeof body.view_library !== "boolean") {
    throw new RelayError(400, "invalid_request", "view_library must be true or false.");
  }
  if (body.view_library_video !== undefined && typeof body.view_library_video !== "boolean") {
    throw new RelayError(400, "invalid_request", "view_library_video must be true or false.");
  }
  if (body.view_library_video === true && body.view_library !== true) {
    throw new RelayError(400, "invalid_request", "Video inspection requires library viewing consent.");
  }
  let notebook;
  try {
    notebook = cleanNotebook(body.notebook);
  } catch (e) {
    if (e instanceof NotebookInputError) {
      throw new RelayError(e.status, e.status === 413 ? "request_too_large" : "invalid_request", e.message);
    }
    throw e;
  }
  // Per-message context (the local time, the memories picked for this message). Newer apps send it here
  // instead of in the system prompt, so the system prompt stays byte-identical between messages and can be
  // cached. It goes after the newest message's own content, after the last cache breakpoint.
  if (body.turn_context !== undefined && (typeof body.turn_context !== "string" || body.turn_context.length > MAX_SYSTEM_CHARS)) {
    throw new RelayError(400, "invalid_request", `turn_context must be a string of at most ${MAX_SYSTEM_CHARS} characters.`);
  }
  const turnContext = typeof body.turn_context === "string" && body.turn_context.trim() ? body.turn_context : undefined;
  if (turnContext) {
    const newest = clean[clean.length - 1];
    const blocks = typeof newest.content === "string" ? [{ type: "text", text: newest.content }] : newest.content;
    newest.content = [...blocks, { type: "text", text: turnContext }];
  }
  // Anything else the app sends (model, tools, max_tokens...) is ignored.
  // The notebook list is NOT copied into the system prompt. It is only used if Claude calls read_notebook_entry.
  return {
    system: system || undefined,
    messages: clean,
    actions: body.actions === true,
    web: body.web === true,
    fetch: body.fetch === true,
    media: body.media === true,
    library: body.library === true,
    programs: body.programs === true,
    quick: body.quick === true,
    madePicture: body.madePicture === true,
    ...(body.view_library === true ? { viewLibrary: true } : {}),
    ...(body.view_library_video === true ? { viewLibraryVideo: true } : {}),
    ...(turnContext ? { turnContext } : {}),
    notebook,
  };
}

/** Tools for one Claude call. The read tool is omitted once this reply has used its full-entry reads. */
function chatTools(chat, env, { offerRead }) {
  return [
    ...(chat.actions ? PROPOSAL_TOOLS : []),
    ...(offerRead ? [READ_NOTEBOOK_TOOL] : []),
    ...(chat.viewLibrary ? [VIEW_LIBRARY_TOOL, INFO_LIBRARY_TOOL] : []),
    ...(chat.viewLibrary && chat.viewLibraryVideo ? [VIDEO_LIBRARY_TOOL] : []),
    ...(chat.web ? [webSearchTool(env)] : []),
    ...(chat.fetch ? [webFetchTool(env)] : []),
    ...(chat.media && mediaConfigured(env) ? MEDIA_TOOLS : []),
    ...(chat.library ? [LIBRARY_TOOL] : []),
    ...(chat.programs ? PROGRAM_TOOLS : []),
    ...(chat.madePicture ? [SAVE_PICTURE_TOOL] : []),
  ];
}

// One hour, not the default five minutes: in a chat, a pause of 5 to 60 minutes between messages is common,
// and after the default lifetime the next message pays to write the whole conversation again. An hour-long
// entry costs 2x the input price to write instead of 1.25x, but each message only writes its new part.
const CACHE = { type: "ephemeral", ttl: "1h" };

/**
 * Prompt caching (billing only: the model sees the same text). Two breakpoints:
 * the end of the system prompt, and the newest message's last block of its own content, so the next
 * message re-reads the whole conversation so far from cache. The per-message context (turnContext)
 * comes after that last breakpoint, so it never changes the cached part.
 * Returns copies; `messages` (kept for continuations) is never changed, so markers can't pile up.
 */
export function withCacheBreakpoints(system, messages, turnContext) {
  const cachedSystem = system ? [{ type: "text", text: system, cache_control: CACHE }] : undefined;
  // Every message as blocks: a message is a string in history but a block when it was newest, and the
  // docs don't promise the two forms match for caching. The text Claude sees is the same.
  messages = messages.map((m) => typeof m.content === "string" ? { ...m, content: [{ type: "text", text: m.content }] } : m);
  if (!messages.length) return { system: cachedSystem, messages };
  const last = messages[messages.length - 1];
  const blocks = last.content;
  // The last block that isn't the per-message context.
  const isContext = (block) => turnContext !== undefined && block.type === "text" && block.text === turnContext;
  let at = blocks.length - 1;
  if (isContext(blocks[at])) at -= 1;
  if (at < 0) return { system: cachedSystem, messages };
  const marked = blocks.map((block, i) => i === at ? { ...block, cache_control: CACHE } : block);
  return { system: cachedSystem, messages: [...messages.slice(0, -1), { ...last, content: marked }] };
}

/**
 * Passes a Claude stream through unchanged and, when it ends, logs its token usage (numbers only:
 * never text, ids or anything the user wrote) so cache hits can be checked in the Worker's logs.
 */
export function logUsage(body, model, log = (line) => console.log(line), onUsage = null) {
  const decoder = new TextDecoder();
  let buf = "";
  const usage = {};
  const take = (line) => {
    if (!line.startsWith("data:") || !line.includes("usage")) return;
    let obj;
    try { obj = JSON.parse(line.slice(5).trim()); } catch { return; }
    const u = obj?.type === "message_start" ? obj.message?.usage : obj?.type === "message_delta" ? obj.usage : null;
    if (!u) return;
    for (const key of ["input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens", "output_tokens"]) {
      if (Number.isFinite(u[key])) usage[key] = u[key];
    }
    // Writes split by lifetime: an hour-long write costs more than a five-minute one (web search adds its own
    // five-minute writes after its results).
    for (const key of ["ephemeral_5m_input_tokens", "ephemeral_1h_input_tokens"]) {
      if (Number.isFinite(u.cache_creation?.[key])) usage[key] = u.cache_creation[key];
    }
    const searches = u.server_tool_use?.web_search_requests;
    if (Number.isFinite(searches)) usage.web_search_requests = searches;
  };
  return body.pipeThrough(new TransformStream({
    transform(chunk, controller) {
      controller.enqueue(chunk);
      buf += decoder.decode(chunk, { stream: true });
      const lines = buf.split("\n");
      buf = lines.pop();
      lines.forEach(take);
    },
    async flush() {
      take(buf + decoder.decode());
      if (Object.keys(usage).length) {
        log("claude usage " + JSON.stringify({
          model,
          input_tokens: usage.input_tokens ?? 0,
          cache_creation_input_tokens: usage.cache_creation_input_tokens ?? 0,
          cache_read_input_tokens: usage.cache_read_input_tokens ?? 0,
          ...(usage.ephemeral_1h_input_tokens !== undefined ? { cache_write_1h_tokens: usage.ephemeral_1h_input_tokens } : {}),
          output_tokens: usage.output_tokens ?? 0,
        }));
        // Counted toward the daily spending cap. Never breaks the stream.
        if (onUsage) {
          try { await onUsage(usage); } catch {}
        }
      }
    },
  }));
}

function anthropicRequest({ env, system, messages, tools, oneToolCall, programs, turnContext, model }) {
  const baseMaxTokens = Number(env.MAX_OUTPUT_TOKENS) || DEFAULT_MAX_OUTPUT_TOKENS;
  const cached = withCacheBreakpoints(system, messages, turnContext);
  return {
    model: model || env.ANTHROPIC_MODEL || DEFAULT_MODEL,
    max_tokens: programs ? Math.max(baseMaxTokens, PROGRAM_MAX_OUTPUT_TOKENS) : baseMaxTokens,
    ...(cached.system ? { system: cached.system } : {}),
    messages: cached.messages,
    ...(tools.length ? { tools } : {}),
    // At most one proposal or creation per reply. The Claude API refuses disable_parallel_tool_use together
    // with web search or web fetch (their result filtering uses programmatic tool calling), so with
    // either on it is left out; the app still keeps only the first proposal in a reply.
    ...(oneToolCall && tools.length ? { tool_choice: { type: "auto", disable_parallel_tool_use: true } } : {}),
    stream: true,
  };
}

export function createHandler({ fetchImpl = (...a) => fetch(...a), now = () => Date.now() } = {}) {
  const getKey = createKeyStore(fetchImpl, now);

  return async function handle(request, env) {
    const url = new URL(request.url);
    const configured = Boolean(env.ANTHROPIC_API_KEY && env.FIREBASE_PROJECT_ID);

    if (request.method === "GET" && url.pathname === "/health") {
      // Public, so it says only whether chat and speech are set up: not the model or how many users.
      return json(200, {
        ok: configured,
        speech: Boolean(env.ELEVENLABS_API_KEY && env.ELEVENLABS_API_KEY !== "not-set" && env.ELEVENLABS_VOICE_ID),
        media: mediaConfigured(env),
        limits: Boolean(env.USAGE),
      });
    }
    const isGrok = url.pathname === "/v1/grok";
    const isNova = url.pathname === "/v1/nova";
    const isLiveAudio = ["/v1/live-audio/nova", "/v1/live-audio/star-speech", "/v1/live-audio/status"].includes(url.pathname);
    const isListen = url.pathname === "/v1/listen";
    const isMedia = MEDIA_PATHS.includes(url.pathname) || isListen;
    if (url.pathname !== "/v1/chat" && url.pathname !== "/v1/speak" && url.pathname !== "/v1/usage" && !isNova && !isGrok && !isMedia && !isLiveAudio) {
      return json(404, { error: { type: "not_found", message: "Not found." } });
    }
    if (request.method !== "POST" && !isMedia && !isLiveAudio && url.pathname !== "/v1/usage") return json(405, { error: { type: "method_not_allowed", message: "Use POST." } });

    // Same sign-in and allowlist for every endpoint.
    async function authorize() {
      if (!env.FIREBASE_PROJECT_ID) throw new RelayError(503, "relay_not_configured", "The relay is missing its Firebase project setting.");
      const auth = request.headers.get("authorization") || "";
      const token = auth.startsWith("Bearer ") ? auth.slice(7) : "";
      const uid = await verifyFirebaseIdToken(token, env.FIREBASE_PROJECT_ID, getKey, now);
      const allowed = new Set((env.ALLOWED_UIDS || "").split(",").map((s) => s.trim()).filter(Boolean));
      if (!allowed.has(uid)) {
        throw new RelayError(403, "user_not_allowed", `This access ID is not allowed to use the relay yet: ${uid}`);
      }
      return uid;
    }

    async function checkLimit(limiter, uid, kind, dailyLimit) {
      if (!(await withinLimit(limiter, uid))) {
        throw new RelayError(429, "rate_limited", "Too many requests in the last minute. Wait a moment and try again.");
      }
      if (!(await withinDailyLimit(env.USAGE, kind, uid, dailyLimit, now()))) {
        throw new RelayError(429, "daily_limit", `Today's limit of ${dailyLimit} ${kind} requests is used up. It resets at midnight UTC.`);
      }
      const cap = spendLimitUsd(env);
      if (!(await withinSpendLimit(env.USAGE, uid, cap, now()))) {
        throw new RelayError(429, "daily_spend", spendLimitMessage(cap));
      }
    }

    // Media and listening are counted when they start (an estimate per request), since their real
    // cost isn't reported back; checking on a video or downloading it doesn't call [limit].
    async function mediaLimit(uid, kind, daily) {
      await checkLimit(env.MEDIA_LIMITER, uid, kind, daily);
      await addSpend(env.USAGE, uid, mediaCostUsd(kind, Number(env.VIDEO_MAX_SECONDS) || 8), now());
    }

    if (url.pathname === "/v1/usage") {
      try {
        if (request.method !== "GET") throw new RelayError(405, "method_not_allowed", "Use GET.");
        const uid = await authorize();
        const cap = spendLimitUsd(env);
        const tracking = Boolean(env.USAGE);
        return json(200, {
          tracking,
          spent_usd: Math.round((await spentTodayUsd(env.USAGE, uid, now())) * 10000) / 10000,
          limit_usd: tracking && cap > 0 ? cap : null,
          resets: "midnight UTC",
        });
      } catch (e) {
        if (e instanceof RelayError) return errorResponse(e);
        return errorResponse(new RelayError(500, "relay_error", "The relay failed unexpectedly."));
      }
    }

    if (isLiveAudio) {
      try {
        const uid = await authorize();
        if (env.LIVE_AUDIO_ENABLED !== "true" || !env.USAGE || !env.MEDIA_LIMITER || !env.SPEAK_LIMITER || !(spendLimitUsd(env) > 0)) {
          throw new RelayError(503, "live_audio_disabled", "Audio prototype is not enabled on this relay.");
        }
        if (url.pathname.endsWith("/status")) {
          if (request.method !== "GET") throw new RelayError(405, "method_not_allowed", "Use GET.");
          if (!mediaConfigured(env) || !env.ANTHROPIC_API_KEY || !env.ELEVENLABS_API_KEY || env.ELEVENLABS_API_KEY === "not-set" || !env.ELEVENLABS_VOICE_ID) {
            throw new RelayError(503, "live_audio_disabled", "Audio providers are not configured.");
          }
          return json(200, { enabled: true });
        }
        if (request.method !== "POST") throw new RelayError(405, "method_not_allowed", "Use POST.");
        // Unlike legacy paths, this experiment requires functioning budget bindings. KV counters
        // are estimates (not atomic); provider console limits remain the hard backstop.
        async function reserve(kind, limiter, estimate) {
          const store = env.USAGE;
          const date = new Date(now()).toISOString().slice(0, 10);
          const dailyKey = `${kind}:${uid}:${date}`;
          const spendKey = `spend:${uid}:${date}`;
          try {
            if ((await limiter.limit({ key: uid })).success !== true) {
              throw new RelayError(429, "rate_limited", "Audio request limit reached.");
            }
            const count = Number(await store.get(dailyKey) ?? 0);
            const spent = Number(await store.get(spendKey) ?? 0);
            if (![count, spent].every(n => Number.isFinite(n) && n >= 0)) throw new Error("Invalid usage");
            if (count >= 12) throw new RelayError(429, "daily_limit", "Daily audio turn limit reached.");
            const reserved = Math.ceil(estimate * 1_000_000);
            if (spent + reserved > spendLimitUsd(env) * 1_000_000) {
              throw new RelayError(429, "daily_spend", "Audio spending estimate would exceed the daily cap.");
            }
            const ttl = { expirationTtl: 2 * 86400 };
            await store.put(dailyKey, String(count + 1), ttl);
            await store.put(spendKey, String(spent + reserved), ttl);
          } catch (e) {
            if (e instanceof RelayError) throw e;
            throw new RelayError(503, "live_audio_disabled", "Audio budget tracking is unavailable.");
          }
        }
        const body = await readLimitedJson(request);
        if (url.pathname.endsWith("/nova")) {
          if (!mediaConfigured(env)) throw new RelayError(503, "nova_not_configured", "Nova audio is not configured.");
          const turn = validateAudioTurn(body);
          // Reserve an estimated maximum before connecting. No retry or silent fallback.
          await reserve("live_audio", env.MEDIA_LIMITER, LIVE_AUDIO_COST_ESTIMATE);
          return json(200, await askNovaAudio({ turn, env, uid, fetchImpl, signal: request.signal }));
        }
        const text = validateStarSpeech(body);
        if (!env.ELEVENLABS_API_KEY || env.ELEVENLABS_API_KEY === "not-set" || !env.ELEVENLABS_VOICE_ID) {
          throw new RelayError(503, "tts_not_configured", "Star audio is not configured.");
        }
        await reserve("live_star_speech", env.SPEAK_LIMITER, speechCostUsd(text.length));
        return json(200, await speakStarPcm({ text, env, fetchImpl, signal: request.signal }));
      } catch (e) {
        if (e instanceof RelayError || e instanceof MediaError) return errorResponse(e);
        return errorResponse(new RelayError(500, "relay_error", "The audio relay failed unexpectedly."));
      }
    }

    if (isMedia) {
      try {
        const uid = await authorize();
        if (isListen) {
          if (request.method !== "POST") throw new RelayError(405, "method_not_allowed", "Use POST.");
          if (!mediaConfigured(env)) throw new MediaError(503, "media_not_configured", "The relay has no OpenAI key yet, so it can't listen to audio.");
          let body;
          try {
            body = await request.json();
          } catch {
            throw new RelayError(400, "invalid_request", "Body must be valid JSON.");
          }
          return await handleListen({
            body, env, uid, fetchImpl,
            limit: (kind, daily) => mediaLimit(uid, kind, daily),
          });
        }
        return await handleMedia({
          request, url, env, uid, fetchImpl,
          // Only creating counts: checking on a video or downloading it costs nothing.
          limit: (kind, daily) => mediaLimit(uid, kind, daily),
        });
      } catch (e) {
        if (e instanceof RelayError || e instanceof MediaError) return errorResponse(e);
        return errorResponse(new RelayError(500, "relay_error", "The relay failed unexpectedly."));
      }
    }

    if (url.pathname === "/v1/speak") {
      try {
        const uid = await authorize();
        await checkLimit(env.SPEAK_LIMITER, uid, "speech", Number(env.DAILY_SPEAK_LIMIT) || DEFAULT_DAILY_SPEAK_LIMIT);
        const key = env.ELEVENLABS_API_KEY;
        if (!key || key === "not-set" || !env.ELEVENLABS_VOICE_ID) {
          throw new RelayError(503, "tts_not_configured", "The relay has no ElevenLabs key or voice yet.");
        }
        let body;
        try {
          body = await request.json();
        } catch {
          throw new RelayError(400, "invalid_request", "Body must be valid JSON.");
        }
        const text = typeof body?.text === "string" ? body.text.trim() : "";
        if (!text) throw new RelayError(400, "invalid_request", "text must be a non-empty string.");
        if (text.length > MAX_SPEECH_CHARS) {
          throw new RelayError(413, "request_too_large", `text must be at most ${MAX_SPEECH_CHARS} characters.`);
        }
        const upstream = await fetchImpl(
          `${ELEVENLABS_URL}/${encodeURIComponent(env.ELEVENLABS_VOICE_ID)}/stream?output_format=mp3_44100_128`,
          {
            method: "POST",
            headers: { "content-type": "application/json", "xi-api-key": key, accept: "audio/mpeg" },
            body: JSON.stringify({ text, model_id: env.ELEVENLABS_MODEL || DEFAULT_TTS_MODEL }),
          }
        );
        if (upstream.status === 401) {
          // ElevenLabs' own message is dropped: it can quote part of the key.
          throw new RelayError(502, "relay_key_rejected", keyRejectedMessage("ELEVENLABS_API_KEY"));
        }
        if (!upstream.ok) {
          let detail = `ElevenLabs returned HTTP ${upstream.status}.`;
          try {
            const e = await upstream.json();
            const msg = e?.detail?.message || e?.detail?.status || (typeof e?.detail === "string" ? e.detail : null);
            if (msg) detail = `ElevenLabs: ${msg}`;
          } catch {}
          throw new RelayError(upstream.status, "tts_upstream_error", detail);
        }
        await addSpend(env.USAGE, uid, speechCostUsd(text.length), now());
        return new Response(upstream.body, {
          status: 200,
          headers: { "content-type": "audio/mpeg", "cache-control": "no-store" },
        });
      } catch (e) {
        if (e instanceof RelayError) return errorResponse(e);
        return errorResponse(new RelayError(500, "relay_error", "The relay failed unexpectedly."));
      }
    }

    try {
      if (!isNova && !isGrok && !configured) throw new RelayError(503, "relay_not_configured", "The relay is missing its Anthropic key or Firebase project setting.");
      const uid = await authorize();
      if (isGrok && (!env.XAI_API_KEY?.trim() || env.XAI_API_KEY === "not-set")) {
        throw new RelayError(503, "grok_not_configured", "Grok requires an xAI key on the relay.");
      }
      if (isNova && !mediaConfigured(env)) throw new RelayError(503, "nova_not_configured", "The relay needs an OpenAI key for Nova.");
      await checkLimit(env.CHAT_LIMITER, uid, "chat", Number(env.DAILY_CHAT_LIMIT) || DEFAULT_DAILY_CHAT_LIMIT);

      let body;
      try {
        body = await request.json();
      } catch {
        throw new RelayError(400, "invalid_request", "Body must be valid JSON.");
      }
      if (isGrok) {
        return json(200, await askGrok({
          body, env, fetchImpl, signal: request.signal,
          recordSpend: usd => addSpend(env.USAGE, uid, usd, now()),
        }));
      }
      if (isNova) {
        return json(200, await askNova({
          body, env, uid, fetchImpl,
          recordSpend: usd => addSpend(env.USAGE, uid, usd, now()),
        }));
      }
      let state = null;
      let viewResults = null;
      let chat;
      if (body?.view_continuation !== undefined) {
        try {
          state = await openViewState(body.view_continuation, env.ANTHROPIC_API_KEY, uid, now());
          viewResults = mergeViewResults(state, body.view_results);
          chat = state.chat;
        } catch {
          throw new RelayError(400, "invalid_request", "The library viewing continuation is invalid or expired. Please ask again.");
        }
      } else {
        chat = validateChatBody(body);
      }
      // Web search costs extra per search, so requests that allow it have their own daily cap.
      if (chat.web && !state) {
        const searchLimit = Number(env.DAILY_SEARCH_LIMIT) || DEFAULT_DAILY_SEARCH_LIMIT;
        if (!(await withinDailyLimit(env.USAGE, "search", uid, searchLimit, now()))) {
          throw new RelayError(
            429,
            "daily_limit",
            `Today's limit of ${searchLimit} replies with web search is used up. It resets at midnight UTC; until then, turn off web search to keep chatting.`
          );
        }
      }
      // The app asked for pictures and videos, but this relay has no OpenAI key: Claude gets no tools for them, and is
      // told so, so it says they aren't available instead of claiming to make one.
      const system = chat.media && !mediaConfigured(env)
        ? [chat.system, MEDIA_UNAVAILABLE_NOTE].filter(Boolean).join("\n\n")
        : chat.system;
      const offerNotebook = chat.notebook.length > 0 && (!state || (state.fullReads < MAX_FULL_NOTEBOOK_READS && state.rounds < MAX_NOTEBOOK_READ_ROUNDS));
      const oneToolCall = (chat.actions || chat.library || chat.programs || chat.madePicture || (chat.media && mediaConfigured(env)) || offerNotebook) && !chat.web && !chat.fetch;

      async function callAnthropic(messages, tools) {
        const upstream = await fetchImpl(ANTHROPIC_URL, {
          method: "POST",
          headers: {
            "content-type": "application/json",
            "x-api-key": env.ANTHROPIC_API_KEY,
            "anthropic-version": ANTHROPIC_VERSION,
          },
          body: JSON.stringify(anthropicRequest({
            env, system, messages, tools, oneToolCall, programs: chat.programs, turnContext: chat.turnContext,
            model: chatModel(env, chat),
          })),
        });
        if (upstream.status === 401) {
          // Anthropic's own message is dropped: it can quote part of the key.
          throw new RelayError(502, "relay_key_rejected", keyRejectedMessage("ANTHROPIC_API_KEY"));
        }
        if (!upstream.ok) {
          let detail = `Claude API returned HTTP ${upstream.status}.`;
          let upstreamMessage = "";
          try {
            const e = await upstream.json();
            if (typeof e?.error?.message === "string") {
              upstreamMessage = e.error.message;
              detail = `Claude API: ${upstreamMessage}`;
            }
          } catch {}
          if (upstream.status === 400) {
            // Only structural metadata: never log user text, notebook contents,
            // thinking text, signatures, tool arguments, or credentials.
            const match = /messages\.(\d+)(?:\.content\.(\d+))?/.exec(upstreamMessage);
            const safeType = (block) => typeof block?.type === "string" && /^[a-z_]{1,64}$/.test(block.type)
              ? block.type : "unknown";
            console.warn("Claude request rejected (400)", JSON.stringify({
              messageIndex: match ? Number(match[1]) : null,
              blockIndex: match?.[2] !== undefined ? Number(match[2]) : null,
              messages: messages.map((message, index) => ({
                index,
                role: message.role,
                types: Array.isArray(message.content) ? message.content.map(safeType) : ["text"],
              })),
            }));
            if (/\b(?:thinking|redacted_thinking|signature)\b/i.test(upstreamMessage)) {
              detail = "Claude could not continue this tool reply. Please try sending your request again; you do not need to delete your chat.";
            }
          }
          if (chat.viewLibrary && (upstream.status === 413 ||
              (upstream.status === 400 && /(?:image|context|request|input|token).*(?:limit|large|many|maximum|exceed|size|long)|too many images/i.test(upstreamMessage)))) {
            throw new RelayError(upstream.status, "view_image_limit", "Claude's API rejected this image batch or the current request exceeds its limits. The rejected pixels were not accepted.");
          }
          // 403 from Anthropic means the relay's key lacks permission: a relay problem, not the user's.
          const status = upstream.status === 403 ? 502 : upstream.status;
          throw new RelayError(status, "upstream_error", detail);
        }
        if (!upstream.body) throw new RelayError(502, "upstream_error", "Claude API returned an empty response.");
        return new Response(
          logUsage(upstream.body, chatModel(env, chat), undefined, (usage) => addSpend(env.USAGE, uid, claudeCostUsd(usage, chatModel(env, chat)), now())),
          { status: upstream.status, headers: upstream.headers }
        );
      }

      const tools = chatTools(chat, env, { offerRead: offerNotebook });
      let messages = state ? state.history.concat([{ role: "user", content: viewResults }]) : chat.messages;
      let upstream;
      try {
        upstream = await callAnthropic(messages, tools);
      } catch (e) {
        // If the provider rejects newly supplied pixels, let the model explain the actual
        // limit, without pretending it saw them. Never silently discard accepted images.
        if (!state || e.code !== "view_image_limit" || !viewResults.some((r) =>
          Array.isArray(r.content) && r.content.some((b) => b.type === "image"))) throw e;
        const rejected = viewResults.map((r) =>
          Array.isArray(r.content) && r.content.some((b) => b.type === "image")
            ? { type: "tool_result", tool_use_id: r.tool_use_id, is_error: true,
                content: "Claude's API rejected this image batch or request size. These pixels were NOT seen. Explain the limit to the user; do not guess or retry this batch." }
            : r);
        messages = state.history.concat([{ role: "user", content: rejected }]);
        upstream = await callAnthropic(messages, tools);
      }
      const sseHeaders = { "content-type": "text/event-stream", "cache-control": "no-store" };
      // Old clients and ordinary chats keep their original streaming path.
      if (!offerNotebook && !chat.viewLibrary) return new Response(upstream.body, { status: 200, headers: sseHeaders });
      const { messages: _initialMessages, ...continuationChat } = chat;
      return new Response(notebookReadStream({
        firstResponse: upstream,
        entries: chat.notebook,
        messages,
        initialFullReads: state?.fullReads ?? 0,
        initialRounds: state?.rounds ?? 0,
        viewEnabled: chat.viewLibrary === true,
        videoEnabled: chat.viewLibraryVideo === true,
        pauseForViews: async ({ history, pending, fullReads, rounds }) =>
          sealViewState({ chat: continuationChat, history, pending, fullReads, rounds }, env.ANTHROPIC_API_KEY, uid, now()),
        callModel: (messages, { offerRead }) => callAnthropic(messages, chatTools(chat, env, { offerRead: offerRead && chat.notebook.length > 0 })),
      }), { status: 200, headers: sseHeaders });
    } catch (e) {
      if (e instanceof RelayError || ((isNova || isGrok) && e instanceof MediaError)) return errorResponse(e);
      return errorResponse(new RelayError(500, "relay_error", "The relay failed unexpectedly."));
    }
  };
}

const handle = createHandler();
export default { fetch: (request, env) => handle(request, env) };
