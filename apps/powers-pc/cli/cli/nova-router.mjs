// Task router for Nova-Powers (owner order 2026-12-14: "create a
// router for this"). One deterministic classifier sends each job to
// the right hands instead of the owner choosing manually:
//   memory/history lookup  -> RAG (hybridText)
//   Antigravity explicitly -> antigravity ask (sandboxed)
//   phone-screen work      -> Nova phone (SisterPhoneBridge sendTask)
//   code/debug/build       -> OpenCode run (archived session)
//   anything else          -> local (Sister handles it normally)
// External-agent routes are approval-gated by the caller; the
// Powers slash command `/route <task>` is the owner typing it
// themself, so it passes approved:true. Results are handed back
// for Sister to verify — a routed agent's output is never trusted
// as completion by itself.
import { hybridText } from '../nova-rag.mjs';

const RULES = [
  { route: 'rag', reason: 'memory/history lookup', re: /\b(remember|recall|what did we|past fix|search .*?(memory|obsidian|notes)|look up|history of)\b/i },
  { route: 'antigravity', reason: 'Antigravity explicitly named', re: /antigravity|\bagy\b|second opinion|another agent/i },
  { route: 'phone', reason: 'phone-screen work', re: /(on my phone|phone screen|tap |swipe|type on.*phone|screenshot.*phone|open .* app on.*phone)/i },
  // Reverse engineering must be checked BEFORE opencode — "crash", "error", "apk",
  // "build" are reverse-specific when paired with file/binary context.
  { route: 'reverse', reason: 'reverse engineering analysis', re: /\b(reverse.?engineer|inspect.*binary|decompile|analyze.*apk|firmware|binary.*compar|identify.*file|strings.*extract|security.*audit|crash\w*[^.]{0,40}\b(binary|native|executable|application|apk|firmware)\b|\b(binary|native|executable|application|apk|firmware)\b[^.]{0,40}crash\w*|check.*feature.*apk|find.*cause.*crash|compare.*(build|binary|apk)|inspect.*application.*dependenc|find.*cause.*error.*diagnostic|extract.*string|unknown.*file|file.*type|format.*file|architecture.*file)/i },
  { route: 'opencode', reason: 'code/debug/build work', re: /\b(debug|fix|build|error|broken|bug|refactor|implement|compile|install|lint)\b/i },
];

export function classifyRoute(task) {
  const t = String(task || '');
  for (const r of RULES) {
    if (r.re.test(t)) return { route: r.route, reason: r.reason };
  }
  return { route: 'local', reason: 'default — Sister handles it here' };
}

export async function routeTask(act = {}) {
  const task = String(act.task || act.prompt || act.text || '').trim();
  if (!task) return { ok: false, error: 'route needs a task.' };
  const { route, reason } = classifyRoute(task);
  const timeoutMs = act.timeoutMs || act.timeout || 300000;
  try {
    if (route === 'rag') {
      const r = hybridText(task, { limit: 8 });
      return { ok: r.ok !== false, route, reason, result: r.output || JSON.stringify(r.hits || r).slice(0, 4000) };
    }
    if (route === 'local') {
      return { ok: true, route, reason, result: 'Routed local — just ask it normally (no delegation needed).' };
    }
    if (route === 'phone') {
      const { SisterPhoneBridge } = await import('../nova-phone-bridge.mjs');
      const res = await SisterPhoneBridge.sendTask(task);
      const text = typeof res === 'string' ? res : JSON.stringify(res);
      return { ok: true, route, reason, result: String(text).slice(0, 4000), note: 'Sent to Nova on the phone. Verify on the phone/Powers link before trusting completion.' };
    }
    // External-agent routes need approval at the module boundary too.
    if (act.approved !== true && act.confirm !== true) {
      return { ok: false, needsApproval: true, route, reason, error: `Route "${route}" runs an external agent — re-call with approved:true after the owner approves this specific task.` };
    }
    if (route === 'antigravity') {
      const { antigravityAction } = await import('./nova-antigravity.mjs');
      const r = antigravityAction({ action: 'ask', prompt: task, timeoutMs, sandbox: act.sandbox !== false, model: act.model, mode: act.mode });
      return { ok: r.ok === true, route, reason, result: String(r.text || r.error || '').slice(0, 12000), conversationId: r.conversationId || null, note: 'Antigravity result — Sister must verify before integration.' };
    }
    if (route === 'opencode') {
      const { opencodeAction } = await import('./nova-opencode.mjs');
      const r = await opencodeAction({ action: 'ask', prompt: task, timeoutMs, archived: act.archived !== false, model: act.model });
      return { ok: r.ok === true, route, reason, result: String(r.text || r.error || '').slice(0, 12000), sessionId: r.sessionId || null, note: 'OpenCode result — Sister must verify before integration.' };
    }
    if (route === 'reverse') {
      const { reverseActions } = await import('../nova-reverse.mjs');
      const t = task.toLowerCase();
      let action = 'identify';
      let filePath = undefined;
      let oldPath = undefined;
      let newPath = undefined;
      let approvalCode = undefined;

      // Extract quoted file paths
      const fileMatch = task.match(/(['"])(.*?)\1/);
      if (fileMatch) filePath = fileMatch[2];

      // Determine operation from keywords
      if (/\b(compare|diff|difference|two build|two binary|two apk|old.*new|new.*old|version.*compar)/i.test(t)) action = 'compare';
      else if (/\b(decompile|reverse.?compile|source.*from.*binary|java.*from.*apk|kotlin.*from.*apk)/i.test(t)) action = 'decompile';
      else if (/\b(apk|android.*package|manifest.*apk|permission.*apk|dex.*apk|native.*lib.*apk)/i.test(t)) action = 'apk';
      else if (/\b(firmware|embedded.*filesystem|binwalk|flash.*image|rom.*image)/i.test(t)) action = 'firmware';
      else if (/\b(audit|security.*scan|unsafe.*config|suspicious.*string|exposed.*data|vulnerab)/i.test(t)) action = 'audit';
      else if (/\b(strings|obfuscated.*string|hidden.*string|extract.*string|printable.*string)/i.test(t)) action = 'strings';
      else if (/\b(debug|crash|stack.*trace|thread|memory.*diagnos|runtime.*attach|runtime.*diagnos|llbd|gdb|frida)/i.test(t)) action = 'debug';
      else if (/\b(inspect|static.*analysis|disassembly|symbol|import|export|binary.*analy|file.*analy)/i.test(t)) action = 'inspect';
      else if (/\b(identify|unknown.*file|file.*type|what.*file|format.*file|architecture.*file)/i.test(t)) action = 'identify';

      // Extract old/new paths for compare
      if (action === 'compare') {
        const paths = task.match(/(['"])(.*?)\1/g);
        if (paths && paths.length >= 2) {
          oldPath = paths[0].replace(/['"]/g, '');
          newPath = paths[1].replace(/['"]/g, '');
        }
      }

      const revResult = await reverseActions({ action, file: filePath, old: oldPath, new: newPath, approvalCode });
      return { ok: revResult?.summary?.failed === 0 && revResult?.summary?.unsupported === 0, route, reason, ...revResult };
    }
    return { ok: false, route, reason, error: `Unknown route: ${route}` };
  } catch (e) {
    return { ok: false, route, reason, error: `route ${route} failed: ${String(e?.message || e).slice(0, 240)}` };
  }
}
