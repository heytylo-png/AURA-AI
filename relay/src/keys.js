// Checks that each provider key the relay is given looks like that provider's key, and words the
// error shown when a provider rejects one. Neither ever includes any part of a key.

/** Known key prefixes, most specific first ("sk-ant-" before "sk-"). */
const PREFIXES = [
  { prefix: "sk-ant-", provider: "Anthropic" },
  { prefix: "xai-", provider: "xAI" },
  { prefix: "sk-", provider: "OpenAI" },
];

/** The repository secrets the relay reads, the provider each is for, and how its keys start. */
export const RELAY_KEYS = {
  ANTHROPIC_API_KEY: { provider: "Anthropic", starts: "sk-ant-", uses: "chat" },
  OPENAI_API_KEY: { provider: "OpenAI", starts: "sk-", uses: "pictures, stickers and videos" },
  ELEVENLABS_API_KEY: { provider: "ElevenLabs", starts: null, uses: "read-aloud" },
};

/** Which provider a key looks like it's from, by its prefix, or null when it isn't recognised. */
export function guessProvider(key) {
  const k = String(key ?? "").trim();
  return PREFIXES.find((p) => k.startsWith(p.prefix))?.provider ?? null;
}

/**
 * A warning when the key in [secret] looks like another provider's, else null. Unset keys and
 * unrecognised formats get no warning, since providers change their formats.
 */
export function keyWarning(secret, key) {
  const spec = RELAY_KEYS[secret];
  const k = String(key ?? "").trim();
  if (!spec || !k || k === "not-set") return null;
  const looksLike = guessProvider(k);
  if (!looksLike || looksLike === spec.provider) return null;
  const expected = spec.starts ? ` (${spec.provider} keys start with ${spec.starts})` : "";
  // Every provider name here takes "an" (an Anthropic, an xAI, an OpenAI).
  return `${secret} looks like an ${looksLike} key, but it is for ${spec.provider}${expected}.`;
}

/** The message when a provider rejects the relay's key: says which secret to fix, and how. */
export function keyRejectedMessage(secret) {
  const spec = RELAY_KEYS[secret];
  return `The relay's ${spec.provider} key was rejected, so ${spec.uses} won't work. ` +
    `Fix the ${secret} secret in the GitHub repository's settings (Secrets and variables, Actions), ` +
    `then re-run the relay deployment.`;
}
