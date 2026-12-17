import { readFileSync } from 'node:fs';

const read = path => readFileSync(new URL('./superpowers/' + path, import.meta.url), 'utf8');

export function superpowersPrompt(input) {
  try {
    const { guide, routes } = JSON.parse(read('routes.json'));
    const matches = pattern => new RegExp('\\b(?:' + pattern + ')\\b', 'i').test(input);
    const route = routes.find(([name]) => matches(name)) || routes.find(([,pattern]) => matches(pattern));
    return route ? '\n\n' + guide + '\n' + read('skills/' + route[0] + '/SKILL.md') : '';
  } catch {
    return '';
  }
}
