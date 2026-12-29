import fs from 'node:fs/promises';
import Anthropic from '@anthropic-ai/sdk';
import sharp from 'sharp';
import { AI_MODEL } from './config.js';

// "List items in this photo": sends one bin photo to Claude and gets back a
// list of item names and counts for the person to review before adding.

let client;
const anthropic = () => (client ??= new Anthropic()); // credentials from the environment

const SCHEMA = {
  type: 'object',
  properties: {
    items: {
      type: 'array',
      items: {
        type: 'object',
        properties: { name: { type: 'string' }, qty: { type: 'integer' } },
        required: ['name', 'qty'],
        additionalProperties: false,
      },
    },
  },
  required: ['items'],
  additionalProperties: false,
};

const PROMPT = `This photo shows the contents of a storage bin (or something about to go into one). List the distinct items you can see so they can be added to the bin's inventory.

- Name each item the way a person would write it on a list: short and specific, like "Extension cord", "AA batteries", "Christmas ornaments (glass)". Sentence case, no articles, 1-5 words.
- qty is how many you can count. If you can't count them (a tangle of cables, a pile of screws), use 1 and name it as a group ("Assorted screws").
- Group identical things into one entry with a count. Don't list the bin, box or shelf itself, or background things that aren't being stored.
- Only list things you can actually see; leave out anything you'd be guessing at.`;

export class AiError extends Error {}

/** Returns [{name, qty}] for the photo at `file`. `existing` names are left out of the result. */
export async function suggestItems(file, existing = []) {
  // Claude works best with images around 1.5 megapixels; phone photos are larger.
  const image = await sharp(await fs.readFile(file)).rotate()
    .resize(1568, 1568, { fit: 'inside', withoutEnlargement: true })
    .jpeg({ quality: 80 }).toBuffer();

  const text = existing.length
    ? `${PROMPT}\n\nThe bin's list already has these, so leave them out: ${existing.join('; ')}`
    : PROMPT;

  let response;
  try {
    response = await anthropic().beta.messages.create({
      model: AI_MODEL,
      max_tokens: 16000,
      betas: ['server-side-fallback-2026-07-01'],
      fallbacks: 'default',
      output_config: { effort: 'medium', format: { type: 'json_schema', schema: SCHEMA } },
      messages: [{
        role: 'user',
        content: [
          { type: 'image', source: { type: 'base64', media_type: 'image/jpeg', data: image.toString('base64') } },
          { type: 'text', text },
        ],
      }],
    });
  } catch (e) {
    if (e instanceof Anthropic.AuthenticationError) throw new AiError('The server’s Anthropic API key was rejected.');
    if (e instanceof Anthropic.PermissionDeniedError) throw new AiError('The server’s Anthropic API key isn’t allowed to use this model.');
    if (e instanceof Anthropic.RateLimitError) throw new AiError('Too many requests right now. Try again in a minute.');
    if (e instanceof Anthropic.APIConnectionError) throw new AiError('The server couldn’t reach the Anthropic API.');
    if (e instanceof Anthropic.APIError) throw new AiError(`The AI request failed (${e.status ?? 'error'}).`);
    throw e;
  }

  if (response.stop_reason === 'refusal') throw new AiError('The AI declined to describe this photo.');
  if (response.stop_reason === 'max_tokens') throw new AiError('The AI’s answer was cut off. Try a photo with fewer things in it.');
  const out = response.content.find((b) => b.type === 'text')?.text;
  let parsed;
  try { parsed = JSON.parse(out ?? ''); } catch { throw new AiError('The AI returned an answer that couldn’t be read.'); }

  const have = new Set(existing.map((n) => n.toLowerCase()));
  const seen = new Set();
  return (Array.isArray(parsed?.items) ? parsed.items : [])
    .map((i) => ({ name: String(i?.name ?? '').trim().slice(0, 200), qty: Math.max(1, Math.min(9999, Math.round(Number(i?.qty)) || 1)) }))
    .filter((i) => i.name && !have.has(i.name.toLowerCase()) && !seen.has(i.name.toLowerCase()) && seen.add(i.name.toLowerCase()))
    .slice(0, 50);
}
