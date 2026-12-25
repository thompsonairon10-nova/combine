import { readdirSync, readFileSync, existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { TOOL_CATALOG } from './nova-tool-catalog.mjs';

function skillDescription(text, fallback) {
  const m = String(text || '').match(/^---\r?\n([\s\S]*?)\r?\n---/);
  if (!m) return fallback;
  const line = m[1].split(/\r?\n/).find(item => item.startsWith('description:'));
  if (!line) return fallback;
  return line.slice('description:'.length).trim().replace(/^["']|["']$/g, '') || fallback;
}

function skillSlashCommands(reserved) {
  const dir = process.env.NOVA_SKILLS_DIR || join(dirname(fileURLToPath(import.meta.url)), 'skills');
  const out = [];
  const seen = new Set(reserved);
  const add = (name, text) => {
    const slash = String(name || '').trim().toLowerCase();
    if (!/^[a-z0-9][a-z0-9_-]*$/.test(slash) || seen.has(slash)) return;
    seen.add(slash);
    out.push(['/' + slash, skillDescription(text, `Use the ${slash} skill`), 'skill']);
  };
  let entries = [];
  try { entries = readdirSync(dir, { withFileTypes: true }); } catch { return out; }
  for (const entry of entries) {
    if (entry.isFile() && entry.name.endsWith('.md') && entry.name !== 'INDEX.md') {
      try { add(entry.name.slice(0, -3), readFileSync(join(dir, entry.name), 'utf8')); } catch { }
    }
  }
  for (const entry of entries) {
    if (!entry.isDirectory()) continue;
    const direct = join(dir, entry.name, 'SKILL.md');
    if (existsSync(direct)) {
      try { add(entry.name, readFileSync(direct, 'utf8')); } catch { }
    }
    let nested = [];
    try { nested = readdirSync(join(dir, entry.name), { withFileTypes: true }); } catch { continue; }
    for (const child of nested) {
      if (!child.isDirectory()) continue;
      const path = join(dir, entry.name, child.name, 'SKILL.md');
      if (!existsSync(path)) continue;
      try { add(child.name, readFileSync(path, 'utf8')); } catch { }
    }
  }
  return out;
}

const SHORTCUTS = [
  ['reach', 'Manage verified assistant handoffs'],
  ['work-check', 'List or run developer checks'],
  ['work', 'Show local code checks and developer tools'],
  ['work-pause', 'Pause before the next foreground tool'],
  ['work-resume', 'Resume paused foreground tools'],
  ['commands', 'Search the complete slash-command catalog'],
  ['absorb', 'Absorb a skill into Powers'],
  ['skill-factory', 'Create or reuse a verified skill for an objective'],
  ['interaction', 'Select and run the unified interaction engine'],
  ['help', 'Show the complete command and tool list'],
  ['cancel', 'Cancel the current request'],
  ['chat', 'Send a conversation message'],
  ['choose', 'Select a model by number (same as /pick)'],
  ['cloud', 'Use the OpenRouter model provider'],
  ['cls', 'Clear terminal output'],
  ['command', 'Search the slash-command catalog'],
  ['agent', 'Start agent mode'],
  ['mode', 'Show/set approval mode: auto (full access) | review'],
  ['auto', 'Auto-approval FULL ACCESS on (same as /mode auto)'],
  ['full', 'Alias for /mode auto (full access)'],
  ['approve', 'Alias for /mode auto (full access)'],
  ['review', 'Request review before consequential actions (/mode review)'],
  ['models', 'Search and select a model'],
  ['pick', 'Select a model by number'],
  ['openrouter', 'Use OpenRouter and optionally select a model'],
  ['model', 'Choose a model by id or number'],
  ['local', 'Use the Mac local model'],
  ['experiential', 'Use Experiential Labs models'],
  ['level', 'Set reasoning level'],
  ['status', 'Show provider and model status'],
  ['runtime', 'Show loaded runtime revision, staleness, processes and duplicates (/runtime [freshness|processes|duplicates|repair_lookup|restart_safety|verify_restart])'],
  ['version', 'Alias for /runtime'],
  ['save', 'Save the selected model'],
  ['busy', 'Choose interrupt, queue, or steer while Powers works'],
  ['queue', 'Show, clear, or add queued messages'],
  ['steer', 'Steer the current task'],
  ['interrupt', 'Interrupt the current task'],
  ['theme', 'Change terminal theme'],
  ['banner', 'Show terminal banner'],
  ['logo', 'Show Nova logo'],
  ['clear', 'Clear terminal output'],
  ['tools', 'Show the full capability map'],
  ['debugnote', 'Write a debugging note'],
  ['deepaudit', 'Run a deeper code audit'],
  ['disk', 'Check disk space'],
  ['doc', 'Create or inspect a document'],
  ['exec', 'Run a command (same as /run)'],
  ['findskills', 'Search the available skills'],
  ['gemini', 'Start, stop, or inspect Gemini Live'],
  ['jobs', 'List active and recent jobs'],
  ['knowledge', 'Search Powers knowledge'],
  ['m', 'Select a model'],
  ['or', 'Switch to an OpenRouter model'],
  ['p', 'Manage model provider'],
  ['phone-source', 'Inspect phone source'],
  ['rag', 'Search local knowledge'],
  ['route', 'Route a task to a selected lane'],
  ['select', 'Select a model by number (same as /pick)'],
  ['self-heal', 'Inspect, repair, or roll back Powers source'],
  ['speak', 'Speak text aloud'],
  ['stop', 'Stop the current task'],
  ['task', 'Run a task in agent mode (/task <request>)'],
  ['transcribe', 'Transcribe audio'],
  ['use', 'Choose a model by id or number (same as /model)'],
  ['whisper', 'Transcribe audio with Whisper'],
  ['run', 'Run a one-shot command'],
  ['test', 'Run and check a command'],
  ['verify', 'Run a verification command'],
  ['rerun', 'Run the last command again'],
  ['last', 'Show the last run'],
  ['read', 'Read a file'],
  ['window', 'Read a section of a large file'],
  ['write', 'Write a file'],
  ['edit', 'Edit a file'],
  ['ls', 'List files'],
  ['glob', 'Find files by pattern'],
  ['grep', 'Search files'],
  ['parse', 'Parse errors'],
  ['doctor', 'Check the environment'],
  ['find', 'Find an installed app'],
  ['launch', 'Launch an app'],
  ['open', 'Open a URL or resource'],
  ['compile', 'Compile or build a project'],
  ['build', 'Build a project'],
  ['install', 'Install a project or package'],
  ['watch', 'Watch a process or repository'],
  ['events', 'Show watched events'],
  ['git', 'Run Git operations'],
  ['github', 'Use GitHub tools'],
  ['download', 'Download a file'],
  ['fetch', 'Fetch a webpage'],
  ['web', 'Fetch a webpage'],
  ['search', 'Search the web or local resources'],
  ['research', 'Research a question'],
  ['learn', 'Learn and save a skill'],
  ['skill', 'Find or use a skill'],
  ['harvest', 'Save knowledge as a skill'],
  ['image', 'Generate an image'],
  ['video', 'Build a video'],
  ['document', 'Create a document'],
  ['vault', 'Use the encrypted vault'],
  ['remember', 'Save a memory'],
  ['recall', 'Recall a memory'],
  ['note', 'Write a note'],
  ['notes', 'List notes'],
  ['forget', 'Forget a memory'],
  ['recap', 'Summarize the current task'],
  ['delegate', 'Delegate work'],
  ['parallel', 'Run independent tasks in parallel'],
  ['swarm', 'Run a multi-agent review'],
  ['evolve', 'Create a local tool'],
  ['clone', 'Clone a project or site'],
  ['plan', 'Manage the task plan'],
  ['todo', 'Manage task steps'],
  ['selfheal', 'Inspect, repair, or roll back Powers source'],
  ['syntax', 'Check source syntax'],
  ['surgical', 'Make a verified surgical edit'],
  ['diagnose', 'Diagnose an error'],
  ['audit', 'Audit code'],
  ['ps', 'List processes'],
  ['kill', 'Stop a process'],
  ['screenshot', 'Capture the screen'],
  ['apps', 'List installed apps'],
  ['adb', 'Use Android Debug Bridge'],
  ['workshop', 'Use the phone source workshop'],
  ['phonesource', 'Inspect phone source'],
  ['process', 'Manage processes'],
  ['debugger', 'Debug a program'],
  ['forge', 'Build or manage an app'],
  ['skills', 'List available skills'],
  ['provider', 'Manage the model provider'],
  ['phone', 'Phone tools'],
  ['debug', 'Debugging tools'],
  ['pc', 'PC tools'],
  ['browser', 'Browser tools'],
  ['app', 'App tools'],
  ['memory', 'Memory tools'],
  ['engine', 'Engines'],
  ['droid', 'Droid phone tools'],
  ['adbshell', 'Android shell via ADB (interactive or one command)'],
  ['buildnova', 'Build NovaPhone APK with vault credentials'],
  ['mediasearch', 'Search local media files'],
  ['sharestate', 'Shared session state (list|get|set)'],
  ['agentsmd', 'Load merged AGENTS.md guidance'],
  ['sandbox', 'Run a command in the sandbox'],
];

export function terminalCommandCatalog() {
  const byCommand = new Map();
  for (const [name, description] of SHORTCUTS) {
    byCommand.set('/' + name, { command: '/' + name, description, kind: 'shortcut' });
  }
  for (const [name, description] of TOOL_CATALOG) {
    byCommand.set('/' + name, { command: '/' + name, description, kind: 'tool' });
  }
  const reserved = new Set([...byCommand.keys()].map(command => command.slice(1)));
  for (const [command, description, kind] of skillSlashCommands(reserved)) {
    byCommand.set(command, { command, description, kind });
  }
  return [...byCommand.values()].sort((a, b) => a.command.localeCompare(b.command));
}
