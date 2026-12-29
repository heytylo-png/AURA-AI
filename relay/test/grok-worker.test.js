import test from "node:test";
import assert from "node:assert/strict";
import { askGrok } from "../src/grok.js";

test("Grok works with the pinned Worker redirect modes", async () => {
  const reply = await askGrok({
    body: { prompt: "Hello" }, env: { XAI_API_KEY: "fixture" },
    fetchImpl: async (url, init) => {
      assert.equal(url, "https://api.x.ai/v1/responses");
      assert.equal(init.redirect, "manual");
      return Response.json({ output: [{ type: "message", role: "assistant",
        content: [{ type: "output_text", text: "Hello!" }] }] });
    },
    recordSpend: async () => {},
  });
  assert.equal(reply.text, "Hello!");
});

test("Grok rejects redirects without a second request, billing or disclosure", async () => {
  for (const status of [301, 302, 303, 307, 308]) {
    let calls = 0;
    let mode;
    await assert.rejects(askGrok({
      body: { prompt: "Hello" }, env: { XAI_API_KEY: "fixture" },
      fetchImpl: async (_, init) => {
        calls++;
        mode = init.redirect;
        return new Response("private", { status, headers: { location: "https://example.invalid/private" } });
      },
      recordSpend: async () => assert.fail("unexpected spend"),
    }), e => e.code === "xai_transport" && !e.message.includes("private"));
    assert.equal(calls, 1);
    assert.equal(mode, "manual");
  }
});
