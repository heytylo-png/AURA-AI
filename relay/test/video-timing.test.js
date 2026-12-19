import { test } from "node:test";
import assert from "node:assert/strict";
import { handleListen } from "../src/listen.js";

const wav = Buffer.alloc(32044);
wav.write("RIFF"); wav.writeUInt32LE(32036, 4); wav.write("WAVEfmt ", 8);
wav.writeUInt32LE(16, 16); wav.writeUInt32LE(65537, 20); wav.writeUInt32LE(16000, 24);
wav.writeUInt32LE(32000, 28); wav.writeUInt16LE(2, 32); wav.writeUInt16LE(16, 34);
wav.write("data", 36); wav.writeUInt32LE(32000, 40);
const clip = { audio: wav.toString("base64"), format: "wav", timeline: true, wordTiming: true };

async function run(words, body = clip, transcript = "Hi") {
  let calls = 0;
  const response = await handleListen({ body, env: { OPENAI_API_KEY: "test" }, uid: "test",
    limit: async () => {}, fetchImpl: async (url, init) => {
      if (url.endsWith("/chat/completions")) return Response.json({
        choices: [{ message: { content: "TRANSCRIPT: " + transcript + "\nSOUND: calm" } }]
      });
      calls++;
      assert.ok(url.endsWith("/audio/transcriptions"));
      assert.equal(init.body.get("timestamp_granularities[]"), "word");
      assert.equal(init.body.get("response_format"), "verbose_json");
      assert.equal(init.body.get("file").size, wav.length);
      if (!words) throw Error("offline");
      return Response.json({ words });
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
