import test from "node:test";
import assert from "node:assert/strict";
import { askNovaAudio, runRealtimeTurn, decodePcm, encodePcm, validateAudioTurn,
  readLimitedJson, speakStarPcm, validateStarSpeech, MAX_AUDIO_BYTES } from "../src/live-audio.js";

class FakeSocket extends EventTarget {
  sent = [];
  closed = false;
  accept() {}
  send(s) { this.sent.push(JSON.parse(s)); }
  close() { this.closed = true; }
  emit(data) { this.dispatchEvent(new MessageEvent("message", { data: JSON.stringify(data) })); }
}
const audio = encodePcm(new Uint8Array(4800));
const turn = { source: "star", audio };
function setup(ws) {
  ws.emit({ type: "session.created" });
  ws.emit({ type: "session.updated" });
}

test("validates exact format, origin, sample alignment and duration", () => {
  assert.deepEqual(validateAudioTurn({ ...turn, sampleRateHz: 24000 }), turn);
  for (const bad of [
    { ...turn, sampleRateHz: 16000 }, { ...turn, sampleRateHz: 24000, source: "nova" },
    { ...turn, sampleRateHz: 24000, audio: "invalid!" },
    { ...turn, sampleRateHz: 24000, audio: encodePcm(new Uint8Array(4801)) },
    { ...turn, sampleRateHz: 24000, audio: encodePcm(new Uint8Array(MAX_AUDIO_BYTES + 2)) }
  ]) assert.throws(() => validateAudioTurn(bad));
});

test("sends native input waveform and returns joined native output chunks without TTS", async () => {
  const ws = new FakeSocket();
  const result = runRealtimeTurn(ws, turn);
  setup(ws);
  ws.emit({ type: "session.updated" }); // duplicate must not trigger another paid response
  assert.deepEqual(ws.sent.map(e => e.type), ["session.update", "conversation.item.create", "response.create"]);
  assert.equal(ws.sent[0].session.audio.input.turn_detection, null);
  assert.equal(ws.sent[1].item.content[0].audio, audio);
  assert.equal(ws.sent[1].item.content[0].type, "input_audio");
  // Non-audible byte fixtures: verify independent base64 chunks and correct byte order.
  ws.emit({ type: "response.output_audio.delta", delta: "AQI=" });
  ws.emit({ type: "response.output_audio.delta", delta: "AwQFBg==" });
  ws.emit({ type: "response.output_audio_transcript.done", transcript: "fixture" });
  ws.emit({ type: "response.done", response: { status: "completed" } });
  const reply = await result;
  assert.deepEqual([...decodePcm(reply.audio)], [1, 2, 3, 4, 5, 6]);
  assert.equal(reply.source, "nova");
  assert.equal(reply.transcript, "fixture");
  assert.equal(ws.closed, true);
});

test("abort closes socket; late chunks cannot resolve a cancelled turn", async () => {
  const ws = new FakeSocket(), c = new AbortController();
  const result = runRealtimeTurn(ws, turn, { signal: c.signal });
  setup(ws);
  c.abort();
  ws.emit({ type: "response.done", response: { status: "completed" } });
  await assert.rejects(result, e => e.code === "live_audio_cancelled");
  assert.equal(ws.closed, true);
});

test("timeout, upstream error, empty and incomplete responses are rejected", async () => {
  const ws = new FakeSocket();
  await assert.rejects(runRealtimeTurn(ws, turn, { timeoutMs: 1 }), /Audio turn failed/);
  assert.equal(ws.closed, true);
  for (const event of [
    { type: "error", error: { message: "secret" } },
    { type: "response.done", response: { status: "completed" } },
    { type: "response.done", response: { status: "cancelled" } }
  ]) {
    const ws = new FakeSocket(), result = runRealtimeTurn(ws, turn);
    setup(ws); ws.emit(event);
    await assert.rejects(result, e => e.code === "live_audio_unavailable" && !e.message.includes("secret"));
    assert.equal(ws.closed, true);
  }
});

test("oversized output is rejected and socket closed", async () => {
  const ws = new FakeSocket(), result = runRealtimeTurn(ws, turn);
  setup(ws);
  ws.emit({ type: "response.output_audio.delta", delta: encodePcm(new Uint8Array(MAX_AUDIO_BYTES)) });
  ws.emit({ type: "response.output_audio.delta", delta: "AQI=" });
  await assert.rejects(result);
  assert.equal(ws.closed, true);
});

test("relay handshake keeps key server-side and adds stable safety identifier", async () => {
  const ws = new FakeSocket();
  const result = askNovaAudio({ turn, uid: "test", env: { OPENAI_API_KEY: "fixture-key" },
    fetchImpl: async (url, options) => {
      assert.match(url, /^https:\/\/api\.openai\.com\/v1\/realtime\?model=/);
      assert.equal(options.headers.Authorization, "Bearer fixture-key");
      assert.equal(options.headers.Upgrade, "websocket");
      assert.ok(options.headers["OpenAI-Safety-Identifier"]);
      setTimeout(() => {
        setup(ws);
        ws.emit({ type: "response.output_audio.delta", delta: "AQI=" });
        ws.emit({ type: "response.done", response: { status: "completed" } });
      }, 0);
      return { webSocket: ws };
    } });
  assert.equal((await result).audio, "AQI=");
});

test("bounded request parser rejects oversized and malformed request", async () => {
  const request = body => new Request("https://example.test", { method: "POST", body });
  assert.deepEqual(await readLimitedJson(request('{"x":1}')), { x: 1 });
  await assert.rejects(readLimitedJson(request("{")), e => e.status === 400);
  await assert.rejects(readLimitedJson(request("x".repeat(1_000_001))), e => e.status === 413);
});

test("configured Star voice returns PCM bytes; validates text and refuses oversized clips", async () => {
  assert.equal(validateStarSpeech({ text: " reply " }), "reply");
  assert.throws(() => validateStarSpeech({ text: "x".repeat(201) }));
  const env = { ELEVENLABS_API_KEY: "fixture", ELEVENLABS_VOICE_ID: "voice" };
  const out = await speakStarPcm({ text: "reply", env, fetchImpl: async (url, options) => {
    assert.match(url, /output_format=pcm_24000$/);
    assert.equal(options.headers["xi-api-key"], "fixture");
    return new Response(new Uint8Array([1, 2, 3, 4]), { headers: { "content-type": "audio/pcm" } });
  } });
  assert.deepEqual([...decodePcm(out.audio)], [1, 2, 3, 4]);
  assert.equal(out.source, "star");
  await assert.rejects(speakStarPcm({ text: "reply", env, fetchImpl: async () =>
    new Response(new Uint8Array(MAX_AUDIO_BYTES + 2)) }));
});

test("prior captions are bounded user data before the new audio item", async () => {
  const ws = new FakeSocket();
  const body = { ...turn, sampleRateHz: 24000, recent: "Nova: Earlier topic" };
  assert.throws(() => validateAudioTurn({ ...body, recent: "a".repeat(1801) }));
  const result = runRealtimeTurn(ws, validateAudioTurn(body));
  setup(ws);
  assert.equal(ws.sent[1].item.role, "user");
  assert.ok(ws.sent[1].item.content[0].text.includes(body.recent));
  assert.equal(ws.sent[2].item.content[0].audio, audio);
  ws.emit({ type: "response.output_audio.delta", delta: "AQI=" });
  ws.emit({ type: "response.done", response: { status: "completed" } });
  await result;
});
