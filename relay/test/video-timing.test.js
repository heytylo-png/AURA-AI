import { test } from "node:test";
import assert from "node:assert/strict";
import { handleListen } from "../src/listen.js";

const wav = Buffer.alloc(32044);
wav.write("RIFF"); wav.writeUInt32LE(32036, 4); wav.write("WAVEfmt ", 8);
wav.writeUInt32LE(16, 16); wav.writeUInt32LE(65537, 20); wav.writeUInt32LE(16000, 24);
wav.writeUInt32LE(32000, 28); wav.writeUInt16LE(2, 32); wav.writeUInt16LE(16, 34);
wav.write("data", 36); wav.writeUInt32LE(32000, 40);
const clip = { audio: wav.toString("base64"), format: "wav", timeline: true, wordTiming: true };

async function run(words, body = clip, transcript = "Hi", raw, text, segments) {
  let calls = 0;
  const response = await handleListen({ body, env: { OPENAI_API_KEY: "test" }, uid: "test",
    limit: async () => {}, fetchImpl: async (url, init) => {
      if (url.endsWith("/chat/completions")) return Response.json({
        choices: [{ message: { content: raw ?? "TRANSCRIPT: " + transcript + "\nSOUND: calm" } }]
      });
      calls++;
      assert.ok(url.endsWith("/audio/transcriptions"));
      assert.deepEqual(init.body.getAll("timestamp_granularities[]"), ["word", "segment"]);
      assert.equal(init.body.get("response_format"), "verbose_json");
      assert.equal(init.body.get("file").size, wav.length);
      if (!words) throw Error("offline");
      return Response.json({ words, text, segments });
    } });
  return { calls, heard: await response.json() };
}
test("video returns measured word intervals separately from the listener", async () => {
  const result = await run([{ word: " Hey", start: 0.125, end: 0.67 }]);
  assert.deepEqual(result, { calls: 1, heard: { transcript: "Hi", sound: "calm",
    words: [{ word: "Hey", startMs: 125, endMs: 670 }] } });
});
test("missing or invalid timing leaves listener intact", async () => {
  for (const words of [null, [], [{ word: "Hi", start: 3, end: 4 }], [{ word: "Hi", start: 0.8, end: 0.2 }]]) {
    assert.deepEqual((await run(words)).heard, { transcript: "Hi", sound: "calm" });
  }
});
test("silence, legacy and ordinary clips skip timing", async () => {
  assert.equal((await run([], clip, "none")).calls, 0);
  assert.equal((await run([], { ...clip, wordTiming: false })).calls, 0);
  assert.equal((await run([], { ...clip, timeline: false })).calls, 0);
});

test("malformed transcript with listener instructions recovers speech independently", async () => {
  const raw = "You are a listener for an assistant that cannot hear. You happy?\nSOUND: Pause near 0:06.";
  const { calls, heard } = await run([{ word: "Here's", start: 0, end: 0.32 }], clip, "", raw, "Here's your clip. You happy?");
  assert.equal(calls, 1);
  assert.equal(heard.transcript, "Here's your clip. You happy?");
  assert.equal(heard.sound, "Pause near 0:06.");
  assert.deepEqual(heard.words, [{ word: "Here's", startMs: 0, endMs: 320 }]);
});
test("an echoed template cannot populate either field", async () => {
  const raw = "TRANSCRIPT: the words spoken, word for word (write none if nobody speaks)\nSOUND: two to four sentences on how it sounds";
  const { heard } = await run([{ word: "hello", start: 0, end: 0.5 }], clip, "", raw);
  assert.equal(heard.transcript, "hello");
  assert.equal(heard.sound, "(sound description unavailable)");
});
test("accept markdown and same-line fields without leaking preamble", async () => {
  const { heard } = await run([], clip, "", "Task description\n**Transcript:** hello **Sound:** cheerful");
  assert.deepEqual(heard, { transcript: "hello", sound: "cheerful" });
});
test("empty reply can recover text even without usable times", async () => {
  const { heard } = await run([], clip, "", "", "Recovered");
  assert.equal(heard.transcript, "Recovered");
  assert.equal(heard.words, undefined);
});
test("a bad final interval does not erase earlier speech", async () => {
  const { heard } = await run([{ word: "Hi", start: 0, end: 0.25 }, { word: "bad", start: 1, end: 1.1 }]);
  assert.deepEqual(heard.words, [{ word: "Hi", startMs: 0, endMs: 250 }]);
});
test("two failures never turn raw output into a sound report", async () => {
  await assert.rejects(run(null, clip, "", "arbitrary raw text"), /no transcript was recovered/);
});

test("sound survives missing word intervals, no phrase becomes a word", async () => {
  const audio = JSON.stringify({ sound: "Warm and playful. No music.", transcript: "The stars!" });
  const { calls, heard } = await run([{ word: "the", start: 0.01, end: 0.79 },
    { word: "stars", start: 0.79, end: 0.79 }], clip, "", audio, "The stars!",
    [{ text: "The stars!", start: 0, end: 1 }]);
  assert.equal(calls, 1);
  assert.equal(heard.transcript, "The stars!");
  assert.deepEqual(heard.words, [{ word: "the", startMs: 10, endMs: 790 }]);
  assert.match(heard.sound, /^Warm and playful\. No music\.\n\[Timing notes/);
  assert.match(heard.sound, /caution at 0.010s/);
  assert.match(heard.sound, /"stars" near 0.790s/);
  assert.match(heard.sound, /Phrase only 0.000–1.000s.*"stars"/);
});
test("retain complete sound from truncated JSON, recover transcript separately", async () => {
  const { heard } = await run([], clip, "", '{"sound":"Bright voice.","transcript":"Hey', "Hey there");
  assert.deepEqual(heard, { transcript: "Hey there", sound: "Bright voice." });
});
test("voice notes survive alternative headings and silent music clips", async () => {
  const { heard, calls } = await run([], clip, "", "Sound description: Quiet flute.\nTranscript: none");
  assert.equal(calls, 0);
  assert.deepEqual(heard, { transcript: "", sound: "Quiet flute." });
});
test("intersecting word ranges are flagged without changing speech times", async () => {
  const { heard } = await run([{word:"Hi",start:0,end:0.4},{word:"there",start:0.35,end:0.6}],
    clip, "Hi there", undefined, undefined, [{text:"Hi there.",start:0,end:0.6}]);
  assert.match(heard.sound, /overlapping/);
  assert.doesNotMatch(heard.sound, /Phrase only/);
  assert.equal(heard.words[1].startMs, 350);
});
test("no speech timing fabricated from a segment alone", async () => {
  const { heard } = await run([], clip, "Stars", undefined, undefined,
    [{text:"Stars",start:0.2,end:0.95},{text:"bad",start:-1,end:0.5}]);
  assert.equal(heard.words, undefined);
  assert.match(heard.sound, /Phrase only 0.200–0.950s/);
  assert.doesNotMatch(heard.sound, /bad/);
});
