import { writeFileSync } from 'node:fs';
import { terminalCommandCatalog } from '../apps/powers-pc/cli/nova-terminal-catalog.mjs';

const targets = process.argv.slice(2);
if (targets.length !== 2) {
  console.error('Usage: node tools/export-terminal-catalog.mjs <nova-phone-assets> <combine-phone-assets>');
  process.exit(2);
}
const data = JSON.stringify(terminalCommandCatalog(), null, 2) + '\n';
for (const dir of targets) writeFileSync(dir + '/powers-terminal-commands.json', data, { mode: 0o644 });
console.log('Exported ' + terminalCommandCatalog().length + ' commands to both phone asset folders.');
