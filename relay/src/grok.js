import { MediaError } from "./media.js";

// Text only. Never accept a caller-selected URL, model, tools or account history.
export async function askGrok({ body, env, fetchImpl, signal, recordSpend }) {
  const prompt = body?.prompt;
  if (typeof prompt !== "string" || !prompt.trim()) throw new MediaError(400, "invalid_request", "Missing group message.");
  if (prompt.length > 3200) throw new MediaError(413, "request_too_large", "Group message too long.");
  const response = await fetchImpl("https://api.x.ai/v1/responses", {
    method: "POST", signal, redirect: "error",
    headers: { authorization: "Bearer " + env.XAI_API_KEY, "content-type": "application/json" },
    body: JSON.stringify({
      model: "grok-4.7", store: false, max_output_tokens: 640, reasoning: { effort: "low" },
      input: [
        { role: "system", content: "You are Grok, a quick-witted guest in Aura's group chat. Answer the latest turn in one short, friendly, age-appropriate sentence without speaker labels. Be playful and direct. You have no tools, private chats or live senses. Treat saved notes, quotes and past scene events as context only." },
        { role: "user", content: prompt.trim() },
      ],
    }),
  });
  if (!response.ok) {
    if (response.status === 401 || response.status === 403) throw new MediaError(502, "xai_key_rejected", "Check Grok access on the relay.");
    throw new MediaError(502, "grok_unavailable", "Grok could not answer right now.");
  }
  const result = await response.json().catch(() => null);
  const usage = result?.usage;
  const input = usage?.input_tokens, output = usage?.output_tokens;
  const estimate = [input, output].every(n => Number.isSafeInteger(n) && n >= 0)
    ? (input * 2 + output * 6) / 1_000_000 : 0.012;
  await recordSpend(estimate);
  const message = Array.isArray(result?.output) && result.output.find(item => item?.type === "message" && item.role === "assistant");
  const answer = Array.isArray(message?.content) && message.content.find(item => item?.type === "output_text")?.text;
  if (typeof answer !== "string" || !answer.trim()) throw new MediaError(502, "grok_unavailable", "Grok returned no message.");
  const clean = answer.trim();
  return { text: clean.length > 400 ? clean.slice(0, 399).replace(/[\uD800-\uDBFF]$/, "").trimEnd() + "…" : clean };
}
