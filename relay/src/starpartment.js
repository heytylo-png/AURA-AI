// Starpartment v0.1: pure offline world reducer. No network, timers, or provider secrets.
// Nova is a fictional character configuration, not a transfer of a ChatGPT instance.
export const CHARACTERS = Object.freeze({
  star: Object.freeze({ id: 'star', name: 'Star', provider: 'anthropic', voice: null }),
  nova: Object.freeze({ id: 'nova', name: 'Nova', provider: 'openai', voice: null }),
});
export const STATIONS = Object.freeze(['couch', 'bookshelf', 'corkboard', 'turntable', 'workstation', 'easel']);
const ROUTINES = Object.freeze({
  star: ['couch', 'easel', 'workstation', 'corkboard', 'turntable', 'bookshelf'],
  nova: ['bookshelf', 'workstation', 'couch', 'turntable', 'corkboard', 'easel'],
});
const ACTIVITIES = Object.freeze({ couch: 'resting', bookshelf: 'reading', corkboard: 'planning', turntable: 'listening', workstation: 'working', easel: 'painting' });
const IDS = Object.keys(CHARACTERS);
const MAX_EVENTS = 40;
const MAX_TURNS = 24;
const MAX_TEXT = 4000;
const STEP_MS = 15 * 60 * 1000;
const validId = id => IDS.includes(id);
const validStation = station => STATIONS.includes(station);
const validTime = time => Number.isSafeInteger(time) && time >= 0;
const copy = value => JSON.parse(JSON.stringify(value));
const assert = (condition, message) => { if (!condition) throw new Error(message); };
function actor(station) { return { station, activity: ACTIVITIES[station] }; }

export function createApartment(now = Date.now()) {
  assert(validTime(now), 'Invalid time');
  return { version: 1, revision: 0, mode: 'dormant', selected: 'star', simulatedAt: now,
    actors: { star: actor('couch'), nova: actor('bookshelf') }, events: [] };
}

// Only simulated activity can be changed here; no task execution or API calls.
// All callers must serialize writes or use a compare-and-swap on the saved revision.
export function updateApartment(state, action, expectedRevision) {
  assert(expectedRevision === state.revision, 'Stale apartment revision');
  assert(action && typeof action === 'object', 'Invalid action');
  const next = copy(state);
  switch (action.type) {
    case 'select':
      assert(validId(action.character), 'Unknown character');
      next.selected = action.character;
      break;
    case 'mode':
      assert(['dormant', 'ambient'].includes(action.mode), 'Unknown mode');
      assert(validTime(action.now) && action.now >= next.simulatedAt, 'Invalid time');
      next.mode = action.mode;
      next.simulatedAt = action.now;
      break;
    case 'move': {
      assert(validId(action.character), 'Unknown character');
      assert(validStation(action.station), 'Unknown station');
      const other = IDS.find(id => id !== action.character);
      assert(action.station !== next.actors[other].station, 'Station occupied');
      next.actors[action.character] = actor(action.station);
      next.events.push({ type: 'move', character: action.character, station: action.station });
      break;
    }
    case 'tick': {
      assert(validTime(action.now) && action.now >= next.simulatedAt, 'Invalid time');
      if (next.mode === 'dormant') { next.simulatedAt = action.now; break; }
      const steps = Math.floor((action.now - next.simulatedAt) / STEP_MS);
      if (!steps) break;
      // Derive from the absolute simulated clock: a long absence never causes a backlog of calls.
      const index = Math.floor(action.now / STEP_MS) % STATIONS.length;
      for (const id of IDS) {
        const choices = ROUTINES[id];
        const other = IDS.find(candidate => candidate !== id);
        const rotated = [...choices.slice(index), ...choices.slice(0, index)];
        const destination = rotated.find(station => station !== next.actors[other].station);
        next.actors[id] = actor(destination);
      }
      next.simulatedAt += steps * STEP_MS;
      next.events.push({ type: 'ambient', at: next.simulatedAt });
      break;
    }
    default: throw new Error('Unknown action');
  }
  next.events = next.events.slice(-MAX_EVENTS);
  next.revision++;
  return next;
}

// Separate, bounded chat histories. They are not included in world snapshots or ambient events.
// Persist in the signed-in user's private storage only, never in a shared apartment document.
export function emptyHistories() { return { star: [], nova: [] }; }
export function appendTurn(histories, character, role, text) {
  assert(validId(character), 'Unknown character');
  assert(['user', 'assistant'].includes(role), 'Invalid role');
  assert(typeof text === 'string' && text.trim() && text.length <= MAX_TEXT, 'Invalid text');
  return { ...histories, [character]: [...histories[character], { role, text }].slice(-MAX_TURNS) };
}
export function characterContext(state, histories, character) {
  assert(validId(character), 'Unknown character');
  return { profile: { ...CHARACTERS[character] }, apartment: copy(state.actors), history: copy(histories[character]) };
}

// Deliberately unconnected: explicit user initiation only. A later authenticated relay adapter
// must apply consent, provider moderation, usage caps, and handle errors before returning a reply.
export async function requestCharacterReply({ state, histories, character, prompt, adapter, cloudAllowed = false }) {
  assert(cloudAllowed === true, 'Cloud chat not authorized');
  assert(validId(character), 'Unknown character');
  assert(typeof adapter === 'function', 'Provider adapter not configured');
  const pending = appendTurn(histories, character, 'user', prompt);
  const context = characterContext(state, pending, character);
  const reply = await adapter(context);
  return { reply, histories: appendTurn(pending, character, 'assistant', reply) };
}

// Versioned snapshot for a future per-user store. Reject malformed or unsupported saves;
// reconstruct known fields rather than trusting arbitrary properties from storage.
export function restoreApartment(json) {
  const raw = JSON.parse(json);
  assert(raw?.version === 1 && validTime(raw.revision) && validTime(raw.simulatedAt), 'Invalid snapshot');
  assert(['dormant', 'ambient'].includes(raw.mode) && validId(raw.selected), 'Invalid snapshot mode or character');
  assert(IDS.every(id => validStation(raw.actors?.[id]?.station)), 'Invalid snapshot station');
  assert(raw.actors.star.station !== raw.actors.nova.station, 'Station occupied');
  assert(Array.isArray(raw.events) && raw.events.length <= MAX_EVENTS, 'Invalid snapshot events');
  const events = raw.events.map(event => {
    if (event?.type === 'move' && validId(event.character) && validStation(event.station)) {
      return { type: 'move', character: event.character, station: event.station };
    }
    if (event?.type === 'ambient' && validTime(event.at) && event.at <= raw.simulatedAt) {
      return { type: 'ambient', at: event.at };
    }
    throw new Error('Invalid snapshot event');
  });
  return { version: 1, revision: raw.revision, mode: raw.mode, selected: raw.selected, simulatedAt: raw.simulatedAt,
    actors: Object.fromEntries(IDS.map(id => [id, actor(raw.actors[id].station)])), events };
}
