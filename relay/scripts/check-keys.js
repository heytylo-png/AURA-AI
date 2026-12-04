// Run by the relay deployment: warns (never fails) when a provider key looks like another
// provider's, e.g. an xAI key in OPENAI_API_KEY. Prints only the secret's name, never the key.
import { RELAY_KEYS, keyWarning } from "../src/keys.js";

let warned = 0;
for (const secret of Object.keys(RELAY_KEYS)) {
  const warning = keyWarning(secret, process.env[secret]);
  if (warning) {
    console.log(`::warning title=Check ${secret}::${warning} The relay deploys anyway; fix the secret if this is wrong.`);
    warned++;
  }
}
if (warned === 0) console.log("Provider keys look right.");
