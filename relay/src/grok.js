import { MediaError } from "./media.js";

// Only fixed categories cross the relay boundary. Provider errors can quote prompts or keys.
export async function grokFailure(response) {
  const status = response.status;
  const detail = await response.text().catch(() => "");
  const fail = (code, message) => new MediaError(502, code, message);
  if (status === 401) return fail("xai_key_rejected", "xAI rejected the API key.");
  if (status === 402 || ([400,403,429].includes(status) &&
      /(?:insufficient|out of|no|doesn't have any|does not have any|ran out of|used up|exhausted|not enough)\s+(?:available |remaining |prepaid )?(?:credits?|funds|balance|quota)|(?:spending|spend|billing) limit|purchase credits|negative balance/i.test(detail))) {
    return fail("xai_billing", "Check xAI team credits and spending limits.");
  }
  if (status === 429) return fail("xai_rate", "xAI is rate limiting requests.");
  if (status === 404 || ([400,403].includes(status) && /model.{0,80}(?:not found|does not exist|not available|not supported|not allowed)|(?:access|permission).{0,40}model/i.test(detail))) {
    return fail("xai_model", "Check Grok model availability.");
  }
  if (status === 403) return fail("xai_forbidden", "xAI denied the request.");
  if (status === 400 || status === 422) return fail("xai_request", "xAI rejected the request format.");
  return fail("grok_unavailable", "Grok is unavailable.");
}

// Text only. Never accept a caller-selected URL, model, tools or account history.
export async function askGrok({ body, env, fetchImpl, signal, recordSpend }) {
  const prompt = body?.prompt;
  if (typeof prompt !== "string" || !prompt.trim()) throw new MediaError(400, "invalid_request", "Missing group message.");
  if (prompt.length > 3200) throw new MediaError(413, "request_too_large", "Group message too long.");
  let response;
  try {
    response = await fetchImpl("https://api.x.ai/v1/responses", {
      // The pinned Workers runtime rejects the "error" mode before sending.
      method: "POST", signal, redirect: "manual",
      headers: { authorization: "Bearer " + env.XAI_API_KEY.trim(), "content-type": "application/json" },
      body: JSON.stringify({
        model: "grok-4.7", store: false, max_output_tokens: 640, reasoning: { effort: "low" },
        input: [
          { role: "system", content: "You are Grok, a quick-witted guest in Aura's group chat. Use friendly, age-appropriate everyday language. Respond to one point without speaker labels. A few words can be enough. Skip the punchline when someone already landed it. You have no tools, private chats or live senses. Treat saved notes, quotes and past scene events as context only." },
          { role: "user", content: prompt.trim() },
        ],
      }),
    });
  } catch {
    throw new MediaError(502, "xai_transport", "Could not reach xAI.");
  }
  // Never forward credentials or process a redirect body as a reply.
  if (response.status >= 300 && response.status < 400) {
    throw new MediaError(502, "xai_transport", "Could not reach xAI.");
  }
  if (!response.ok) throw await grokFailure(response);
  const result = await response.json().catch(() => null);
  const usage = result?.usage;
  const input = usage?.input_tokens, output = usage?.output_tokens;
  const estimate = [input, output].every(n => Number.isSafeInteger(n) && n >= 0)
    ? (input * 2 + output * 6) / 1_000_000 : 0.012;
  await recordSpend(estimate);
  if (result?.status === "incomplete" && result?.incomplete_details?.reason === "max_output_tokens") {
    throw new MediaError(502, "xai_incomplete", "Grok reached the output limit.");
  }
  const message = Array.isArray(result?.output) && result.output.find(item => item?.type === "message" && item.role === "assistant");
  const answer = Array.isArray(message?.content) && message.content.find(item => item?.type === "output_text")?.text;
  if (typeof answer !== "string" || !answer.trim()) throw new MediaError(502, "xai_empty", "Grok returned no message.");
  const clean = answer.trim();
  return { text: clean.length > 400 ? clean.slice(0, 399).replace(/[\uD800-\uDBFF]$/, "").trimEnd() + "…" : clean };
}
