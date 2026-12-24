/**
 * Local skill designer.
 * Turns a natural-language objective into a verified local-compute recipe.
 * No network, no new privileges, no invented integrations.
 */

function localRecipe(spec) {
  const exportName = spec.name.replace(/-/g, '_');
  return {
    ...spec,
    exportName,
    inputSchema: spec.inputSchema,
    outputSchema: spec.outputSchema,
    code: spec.code,
    testSource: spec.testSource,
  };
}

function wrap(exportName, body) {
  return `export async function ${exportName}(act = {}) {\n${body}\n}\nexport default ${exportName};\n`;
}

function testFor(exportName, sample, expect) {
  const args = JSON.stringify(sample);
  const asserts = Object.entries(expect).map(([k, v]) => `assert.equal(r.${k}, ${JSON.stringify(v)});`).join('\n');
  return `import assert from 'node:assert/strict';
import { ${exportName} } from './candidate.mjs';
const r = await ${exportName}(${args});
assert.equal(r.ok, true);
${asserts}
`;
}

export const RECIPES = [
  localRecipe({
    name: 'kebab-slug-count',
    description: 'Convert a phrase into a kebab-case slug and report the slug plus character count.',
    intents: ['kebab', 'slug', 'kebab-case', 'character', 'count', 'phrase'],
    match: /\b(kebab(?:-case)?|slug)\b/i,
    inputSchema: { type: 'object', required: ['phrase'], properties: { phrase: { type: 'string' } } },
    outputSchema: { type: 'object', required: ['slug', 'count'], properties: { slug: { type: 'string' }, count: { type: 'number' } } },
    sample: { phrase: 'Nova Skill Factory' },
    expect: { slug: 'nova-skill-factory', count: 18 },
    code: wrap('kebab_slug_count', `  const phrase = String(act.phrase || act.text || act.input || '');
  if (!phrase.trim()) return { ok: false, error: 'phrase is required' };
  const slug = phrase.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');
  return { ok: true, slug, count: slug.length, phrase };`),
    testSource: testFor('kebab_slug_count', { phrase: 'Nova Skill Factory' }, { slug: 'nova-skill-factory', count: 18 }),
  }),
  localRecipe({
    name: 'vowel-count',
    description: 'Count vowels in a text string and return the count with the original length.',
    intents: ['vowel', 'count', 'text', 'letters'],
    match: /\bvowels?\b/i,
    inputSchema: { type: 'object', required: ['text'], properties: { text: { type: 'string' } } },
    outputSchema: { type: 'object', required: ['vowels'], properties: { vowels: { type: 'number' } } },
    sample: { text: 'Nova' },
    expect: { vowels: 2 },
    code: wrap('vowel_count', `  const text = String(act.text || act.phrase || act.input || '');
  const vowels = (text.match(/[aeiou]/gi) || []).length;
  return { ok: true, vowels, length: text.length, text };`),
    testSource: testFor('vowel_count', { text: 'Nova' }, { vowels: 2 }),
  }),
  localRecipe({
    name: 'word-count',
    description: 'Count the words in a sentence or text string and return the word count with the original length.',
    intents: ['word', 'words', 'count', 'sentence', 'text'],
    match: /\b(word[- ]count|count(?: the)? words|words? in (?:a |the )?(?:sentence|text|phrase|string))\b/i,
    inputSchema: { type: 'object', required: ['text'], properties: { text: { type: 'string' } } },
    outputSchema: { type: 'object', required: ['words'], properties: { words: { type: 'number' } } },
    sample: { text: 'Nova skill factory works' },
    expect: { words: 4 },
    code: wrap('word_count', `  const text = String(act.text || act.phrase || act.sentence || act.input || '');
  const words = text.trim() ? text.trim().split(/\\s+/).length : 0;
  return { ok: true, words, length: text.length, text };`),
    testSource: testFor('word_count', { text: 'Nova skill factory works' }, { words: 4 }),
  }),
  localRecipe({
    name: 'snake-case',
    description: 'Convert a phrase into snake_case and report the result.',
    intents: ['snake', 'snake-case', 'snake_case', 'phrase'],
    match: /\bsnake(?:-case| case|_case)\b/i,
    inputSchema: { type: 'object', required: ['phrase'], properties: { phrase: { type: 'string' } } },
    outputSchema: { type: 'object', required: ['snake'], properties: { snake: { type: 'string' } } },
    sample: { phrase: 'Nova Skill Factory' },
    expect: { snake: 'nova_skill_factory' },
    code: wrap('snake_case', `  const phrase = String(act.phrase || act.text || act.input || '');
  if (!phrase.trim()) return { ok: false, error: 'phrase is required' };
  const snake = phrase.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '');
  return { ok: true, snake, phrase };`),
    testSource: testFor('snake_case', { phrase: 'Nova Skill Factory' }, { snake: 'nova_skill_factory' }),
  }),
  localRecipe({
    name: 'reverse-text',
    description: 'Reverse a text string and return the reversed value.',
    intents: ['reverse', 'text', 'string', 'phrase'],
    match: /\breverse(?: the)? (?:text|string|phrase|words)\b/i,
    inputSchema: { type: 'object', required: ['text'], properties: { text: { type: 'string' } } },
    outputSchema: { type: 'object', required: ['reversed'], properties: { reversed: { type: 'string' } } },
    sample: { text: 'Nova' },
    expect: { reversed: 'avoN' },
    code: wrap('reverse_text', `  const text = String(act.text || act.phrase || act.input || '');
  return { ok: true, reversed: [...text].reverse().join(''), text };`),
    testSource: testFor('reverse_text', { text: 'Nova' }, { reversed: 'avoN' }),
  }),
  localRecipe({
    name: 'unique-word-count',
    description: 'Count unique words in a text string, ignoring case.',
    intents: ['unique', 'words', 'count', 'text'],
    match: /\bunique words?\b/i,
    inputSchema: { type: 'object', required: ['text'], properties: { text: { type: 'string' } } },
    outputSchema: { type: 'object', required: ['unique'], properties: { unique: { type: 'number' } } },
    sample: { text: 'Nova nova skill' },
    expect: { unique: 2 },
    code: wrap('unique_word_count', `  const text = String(act.text || act.phrase || act.input || '');
  const words = text.toLowerCase().match(/[a-z0-9]+/g) || [];
  return { ok: true, unique: new Set(words).size, text };`),
    testSource: testFor('unique_word_count', { text: 'Nova nova skill' }, { unique: 2 }),
  }),
  localRecipe({
    name: 'palindrome-check',
    description: 'Check whether a phrase is a palindrome after ignoring case and punctuation.',
    intents: ['palindrome', 'phrase', 'check'],
    match: /\bpalindrome\b/i,
    inputSchema: { type: 'object', required: ['phrase'], properties: { phrase: { type: 'string' } } },
    outputSchema: { type: 'object', required: ['palindrome'], properties: { palindrome: { type: 'boolean' } } },
    sample: { phrase: 'Never odd or even' },
    expect: { palindrome: true },
    code: wrap('palindrome_check', `  const phrase = String(act.phrase || act.text || act.input || '');
  const cleaned = phrase.toLowerCase().replace(/[^a-z0-9]/g, '');
  const palindrome = cleaned.length > 0 && cleaned === [...cleaned].reverse().join('');
  return { ok: true, palindrome, phrase };`),
    testSource: testFor('palindrome_check', { phrase: 'Never odd or even' }, { palindrome: true }),
  }),
];

export function pickRecipe(objective) {
  const text = String(objective || '');
  const hits = RECIPES.filter(r => r.match.test(text));
  if (!hits.length) return null;
  hits.sort((a, b) => b.name.length - a.name.length);
  return hits[0];
}

export function matchingRecipes(objective) {
  return RECIPES.filter(r => r.match.test(String(objective || '')));
}

export function designSkill(objective) {
  return pickRecipe(objective);
}

export function composePlan(objective) {
  const text = String(objective || '');
  if (!/\b(then|and then|after that)\b/i.test(text)) return null;
  const hits = matchingRecipes(text);
  if (hits.length < 2) return null;
  return hits.slice(0, 4).map(recipe => ({ tool: recipe.name, skill: recipe.name }));
}

export function extractInput(objective, recipe, provided) {
  if (provided && typeof provided === 'object' && Object.keys(provided).length) return provided;
  const text = String(objective || '');
  const quoted = text.match(/[“"]([^”"]+)[”"]/);
  const after = text.match(/\b(?:of|for|from|on|in)\s+(.+)$/i);
  const payload = (quoted?.[1] || after?.[1] || '').trim();
  if (!recipe) return payload ? { text: payload, phrase: payload, input: payload } : {};
  const key = recipe.inputSchema?.required?.[0] || 'text';
  if (!payload) return { ...recipe.sample };
  return { [key]: payload, text: payload, phrase: payload, input: payload };
}

export function factoryCanHandle(objective, discovered) {
  if (designSkill(objective) || composePlan(objective)) return true;
  const best = discovered?.matches?.[0];
  return Boolean(best?.skill?.implementation?.code && best.score >= 0.6 && best.skill.verified !== false && best.skill.active !== false);
}
