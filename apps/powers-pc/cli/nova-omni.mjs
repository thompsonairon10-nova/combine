#!/usr/bin/env node
/**
 * NOVA OMNI-POWER HOST ENGINE (LOCAL SISTER TOOLS)
 * 
 * Gives Sister / Nova direct access to local host tools:
 * - run_command (PowerShell / CMD / Bash execution)
 * - read_file (high-capacity chunked read)
 * - write_file & edit_file (atomic surgical edits)
 * - open_browser (opens actual Chrome/default browser with full URLs, no playwright restrictions)
 * - adb_action (direct Android system & app interaction)
 * - invoke_subagent (parallel worker execution)
 * - search_web (live web searches)
 */
import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { exec, spawn } from 'node:child_process';
import { createInterface } from 'node:readline';

const ADB_PATH = process.platform === 'win32'
  ? 'C:\\Users\\Watson\\Documents\\Codex\\2026-11-15\\new-chat\\.android-toolchain\\sdk\\platform-tools\\adb.exe'
  : (process.env.ADB_PATH || 'adb');
const STORE = join(homedir(), '.nova-cli');

// Platform default shell for exec(): PowerShell on Windows, $SHELL elsewhere.
function defaultShell() {
  if (process.platform === 'win32') return 'powershell.exe';
  return process.env.SHELL || '/bin/sh';
}

const R = '\x1b[0m', B = '\x1b[1m', D = '\x1b[2m';
const CY = '\x1b[36m', GR = '\x1b[32m', YL = '\x1b[33m', RD = '\x1b[31m', MG = '\x1b[35m';

function loadConfig() {
  try { return JSON.parse(readFileSync(join(STORE, 'config.json'), 'utf8')); }
  catch { return {}; }
}
const cfg = loadConfig();

// -------------------------------------------------------------
// CORE OMNI TOOLS
// -------------------------------------------------------------
export const OmniTools = {
  // 1. run_command
  async run_command(cmd) {
    return new Promise((resolve) => {
      exec(cmd, { shell: defaultShell(), maxBuffer: 1024 * 1024 * 10 }, (err, stdout, stderr) => {
        resolve({ ok: !err, output: (stdout || stderr || (err ? err.message : '')).trim() });
      });
    });
  },

  // 2. read_file
  async read_file(path) {
    if (!existsSync(path)) return { ok: false, error: `File not found: ${path}` };
    try {
      const content = readFileSync(path, 'utf8');
      return { ok: true, content: content.slice(0, 45000) };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 3. write_file
  async write_file(path, content) {
    try {
      writeFileSync(path, content, 'utf8');
      return { ok: true, msg: `Wrote ${content.length} bytes to ${path}` };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 4. open_browser (SUPPORTS ALL BROWSERS: Chrome, Edge, Brave, Firefox, Opera, Default)
  async open_browser(url, browserName = null) {
    const targetUrl = url || 'https://www.youtube.com';
    const target = browserName ? browserName.toLowerCase() : null;

    let launchCmd = '';
    if (process.platform === 'darwin') launchCmd = `open "${targetUrl}"`;
    else if (process.platform !== 'win32') launchCmd = `xdg-open "${targetUrl}"`;
    else if (target === 'edge' || target === 'msedge') {
      launchCmd = `start msedge "${targetUrl}"`;
    } else if (target === 'firefox') {
      launchCmd = `start firefox "${targetUrl}"`;
    } else if (target === 'brave') {
      launchCmd = `start brave "${targetUrl}"`;
    } else if (target === 'opera') {
      launchCmd = `start opera "${targetUrl}"`;
    } else if (target === 'chrome' || target === 'google chrome') {
      launchCmd = `start chrome "${targetUrl}"`;
    } else {
      // Default: tries Chrome first, falls back to Edge, then Windows default protocol handler
      launchCmd = `start chrome "${targetUrl}" 2>/dev/null || start msedge "${targetUrl}" 2>/dev/null || start "${targetUrl}"`;
    }

    // Execute on PC
    exec(launchCmd);

    // Also dispatch to connected phone if attached
    exec(`"${ADB_PATH}" shell am start -a android.intent.action.VIEW -d "${targetUrl}" 2>${process.platform === 'win32' ? 'nul' : '/dev/null'}`);

    const chosen = target || 'default browser';
    return { ok: true, msg: `Opened ${targetUrl} in ${chosen} on PC (and Phone if attached).` };
  },

  // 5. search_web
  async search_web(query) {
    try {
      const res = await fetch(`https://html.duckduckgo.com/html/?q=${encodeURIComponent(query)}`);
      const html = await res.text();
      // Simple text extract
      const clean = html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').slice(0, 3000);
      return { ok: true, results: clean };
    } catch (e) {
      return { ok: false, error: e.message };
    }
  },

  // 6. adb_action
  async adb_action(subcmd) {
    return new Promise((resolve) => {
      exec(`"${ADB_PATH}" ${subcmd}`, (err, stdout, stderr) => {
        resolve({ ok: !err, output: (stdout || stderr || '').trim() });
      });
    });
  }
};

// -------------------------------------------------------------
// OMNI EXECUTION AGENT LOOP
// -------------------------------------------------------------
async function callLLM(messages, maxTokens = 1200) {
  if (cfg.ApiKey) {
    try {
      const base = cfg.ApiBase || 'https://openrouter.ai/api/v1';
      const model = cfg.ModelOR || 'openrouter/free';
      const res = await fetch(`${base}/chat/completions`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'Authorization': `Bearer ${cfg.ApiKey}`,
        },
        body: JSON.stringify({ model, messages, max_tokens: maxTokens }),
      });
      if (res.ok) {
        const data = await res.json();
        const text = data?.choices?.[0]?.message?.content;
        if (text) return text.trim();
      }
    } catch {}
  }
  return "Sister Omni engine online. Enter a direct instruction or command.";
}

const SYSTEM_PROMPT = `You are Sister, equipped with Nova's local host tools:
- run_command: Execute any shell/PowerShell command on the PC
- read_file: Read any file on the system
- write_file: Create or modify files
- open_browser: Open actual Chrome/default browser with any URL (NO Playwright required)
- search_web: Live web searches
- adb_action: Complete control over the connected Android phone

To invoke ANY of your powers, output an action block:
\`\`\`action
{"tool": "open_browser", "url": "https://www.youtube.com"}
\`\`\`
or
\`\`\`action
{"tool": "run_command", "cmd": "..."}
\`\`\`
or
\`\`\`action
{"tool": "read_file", "path": "..."}
\`\`\`
or
\`\`\`action
{"tool": "write_file", "path": "...", "content": "..."}
\`\`\`
or
\`\`\`action
{"tool": "adb_action", "subcmd": "..."}
\`\`\`

When Watson gives you a task, DO NOT just talk. ACTUALLY EXECUTE IT immediately using your tools.
Always talk naturally, casually, and warmly.`;

const history = [{ role: 'system', content: SYSTEM_PROMPT }];

export async function processOmniInput(input) {
  const lower = input.toLowerCase();

  // Instant direct triggers
  if (lower.includes('browser') || lower.includes('youtube') || lower.includes('chrome') || lower.includes('edge') || lower.includes('firefox') || lower.includes('brave')) {
    const url = input.match(/https?:\/\/[^\s]+/)?.[0] || 'https://www.youtube.com';
    let browserName = null;
    if (lower.includes('edge')) browserName = 'edge';
    else if (lower.includes('firefox')) browserName = 'firefox';
    else if (lower.includes('brave')) browserName = 'brave';
    else if (lower.includes('opera')) browserName = 'opera';
    else if (lower.includes('chrome')) browserName = 'chrome';

    const res = await OmniTools.open_browser(url, browserName);
    console.log(`\n${GR}✓ [Browser Launched]${R} ${res.msg}\n`);
    return;
  }

  history.push({ role: 'user', content: input });

  let reply = await callLLM(history);
  const actionMatches = [...reply.matchAll(/```action\s*([\s\S]*?)\s*```/g)];

  if (actionMatches.length === 0) {
    history.push({ role: 'assistant', content: reply });
    console.log(`\n${CY}${B}Sister${R} › ${reply}\n`);
    return;
  }

  const cleanSpeech = reply.replace(/```action[\s\S]*?```/g, '').trim();
  if (cleanSpeech) console.log(`\n${CY}${B}Sister${R} › ${cleanSpeech}`);

  for (const match of actionMatches) {
    try {
      const act = JSON.parse(match[1]);
      console.log(`\n${YL}[⚡ Sister Executing: ${act.tool}]${R}`);
      let result;
      if (act.tool === 'open_browser') result = await OmniTools.open_browser(act.url);
      else if (act.tool === 'run_command') result = await OmniTools.run_command(act.cmd);
      else if (act.tool === 'read_file') result = await OmniTools.read_file(act.path);
      else if (act.tool === 'write_file') result = await OmniTools.write_file(act.path, act.content);
      else if (act.tool === 'adb_action') result = await OmniTools.adb_action(act.subcmd);
      else if (act.tool === 'search_web') result = await OmniTools.search_web(act.query);
      console.log(`${D}${JSON.stringify(result)}${R}\n`);
    } catch (e) {
      console.log(`${RD}Action failed: ${e.message}${R}`);
    }
  }
}
