/**
 * Autonomous Skill Factory.
 * Reuses the markdown shelf, evolve_tool sandbox, recovery limits, and
 * SisterMind memory. Success requires isolated validation plus a real run.
 */
import { randomUUID } from 'node:crypto';
import { mkdirSync, writeFileSync, readFileSync, renameSync, rmSync, lstatSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { runBounded } from './nova-bounded-worker.mjs';
import { fileURLToPath } from 'node:url';
import {
  composePlan, designSkill, extractInput, factoryCanHandle as canHandleObjective,
  pickRecipe, RECIPES,
} from './nova-skill-design.mjs';
import {
  discoverCapabilities, duplicateOf, getSkill, isSecretLike, loadRegistry,
  recordExecution, safeSkillName, sha256, skillsDir,
  syncRegistryCopies, upsertSkill, verifyIntegrity,
} from './nova-skill-registry.mjs';

export const LIFECYCLE = Object.freeze([
  'DISCOVERING', 'PLANNING', 'CREATING', 'TESTING', 'REPAIRING', 'VERIFIED',
  'REGISTERED', 'EXECUTING', 'COMPLETED', 'FAILED', 'BLOCKED', 'CANCELLED', 'ROLLED_BACK',
]);

const MAX_RECOVERY = 2;
const MAX_RUNTIME_MS = 15000;
const creating = new Set();
const ALLOWED_PERMISSIONS = new Set(['local-compute']);

function now() { return new Date().toISOString(); }

function pushState(run, state, detail = {}, onState) {
  run.state = state;
  run.states.push({ at: now(), state, ...detail });
  try { onState?.(state, run); } catch {}
}

function cancelled(signal) {
  return Boolean(signal?.aborted);
}

function skillMarkdown(skill, recipe) {
  return [
    '---',
    `name: ${skill.name}`,
    `description: ${JSON.stringify(skill.description)}`,
    `version: ${skill.version}`,
    'source: skill-factory',
    `created: ${now()}`,
    '---',
    '',
    `# ${skill.name}`,
    '',
    skill.description,
    '',
    '## When to use',
    '',
    `Use this skill when the owner asks for: ${(skill.intents || []).join(', ')}.`,
    '',
    '## Steps',
    '',
    '1. Load this skill and confirm the registry record is verified and active.',
    '2. Run the isolated implementation with the owner inputs.',
    '3. Check the structured output against the recorded test expectation.',
    '',
    '## Verify',
    '',
    'Success requires a real execution result from the registered implementation, not generated text.',
    recipe ? `Sample: ${JSON.stringify(recipe.sample)} -> ${JSON.stringify(recipe.expect)}` : 'Re-run the recorded functional test.',
    '',
    '## Recovery',
    '',
    skill.recovery,
    '',
  ].join('\n');
}

function assertSafeCode(code) {
  const text = String(code || '');
  if (!text.trim()) return 'Implementation is empty.';
  if (isSecretLike(text)) return 'Implementation contains secret-like material.';
  if (/\b(child_process|process\.binding|eval\(|Function\(|worker_threads|fs\.writeFile|fs\.rm|net\.|dgram|tls\.|http\.|https\.)\b/.test(text)) {
    return 'Implementation requests privileges outside local compute.';
  }
  if (/\b(permission|chmod|sudo|disableSecurity|authorization)\b/i.test(text) && /\b(grant|disable|bypass)\b/i.test(text)) {
    return 'Skills cannot grant themselves permissions or disable security controls.';
  }
  return '';
}

function permissionError(skill, request = {}) {
  const needed = Array.isArray(skill?.permissions) ? skill.permissions : ['local-compute'];
  const extra = needed.filter(p => !ALLOWED_PERMISSIONS.has(p));
  if (!extra.length) return '';
  if (request.approvedPrivileges === true) return '';
  return `Skill requires privileges that were not approved: ${extra.join(', ')}.`;
}

async function runImplementation(skill, input, signal, request = {}) {
  const started = Date.now();
  if (cancelled(signal)) return { ok: false, cancelled: true, error: 'Cancelled.' };
  const denied = permissionError(skill, request);
  if (denied) return { ok: false, error: denied, blocked: true };
  if (skill?.implementation?.kind === 'composite' && Array.isArray(skill.implementation.steps)) {
    const composed = await composeAndRun({
      steps: skill.implementation.steps,
      input: input || {},
      signal,
    });
    return { ...composed, durationMs: Date.now() - started };
  }
  const code = skill?.implementation?.code;
  const unsafe = assertSafeCode(code);
  if (unsafe) return { ok: false, error: unsafe };
  const dir = join(dirname(skillsDir()), '.nova-skill-runs');
  mkdirSync(dir, { recursive: true });
  const file = join(dir, `${skill.name}-${sha256(code).slice(0, 10)}.mjs`);
  writeFileSync(file, code, { mode: 0o600 });
  const result = await runBounded(file, [skill.implementation.exportName, skill.name.replace(/-/g, '_'), 'default'],
    [{ ...(input || {}), tool: skill.name }], signal, MAX_RUNTIME_MS, 'Skill');
  if (cancelled(signal)) return { ok: false, cancelled: true, error: 'Cancelled.' };
  const out = result && typeof result === 'object' ? result : { ok: true, output: result };
  return { ...out, durationMs: Date.now() - started };
}

function matchesExpect(result, expect) {
  if (!expect || typeof expect !== 'object') return result?.ok === true;
  return Object.entries(expect).every(([k, v]) => result?.[k] === v);
}

async function defaultComposeRunner(step, current, signal) {
  const name = step.skill || step.tool;
  const skill = getSkill(name);
  if (!skill?.implementation) return { ok: false, error: `No executable skill "${name}" is registered for this composite step.` };
  return runImplementation(skill, { ...current, ...(step.args || {}), ...(step.input || {}) }, signal);
}

export async function composeAndRun({ steps = [], input = {}, runner, signal, persist, name, description } = {}) {
  if (!Array.isArray(steps) || !steps.length) return { ok: false, error: 'compose needs at least one step.' };
  if (steps.length > 8) return { ok: false, error: 'Composite skills are limited to 8 steps.' };
  const checkpoints = [];
  let current = { ...input };
  const runStep = typeof runner === 'function' ? runner : ((step, state) => defaultComposeRunner(step, state, signal));
  for (let i = 0; i < steps.length; i++) {
    if (cancelled(signal)) return { ok: false, cancelled: true, state: 'CANCELLED', checkpoints, error: 'Cancelled.', output: current };
    const step = steps[i] || {};
    if (step.when && current?.[step.when.field] !== step.when.equals) {
      checkpoints.push({ i, skipped: true, reason: 'condition' });
      continue;
    }
    const started = Date.now();
    let result;
    try {
      result = await runStep(step, current);
    } catch (e) {
      result = { ok: false, error: e?.message || String(e) };
    }
    checkpoints.push({ i, tool: step.tool || step.skill, ok: result?.ok !== false, durationMs: Date.now() - started, result });
    if (result?.ok === false) {
      return { ok: false, state: 'FAILED', failedStep: i, error: result.error || 'Composite step failed.', checkpoints, output: current, rollback: input };
    }
    current = { ...current, ...(result && typeof result === 'object' ? result : { output: result }), last: result };
  }
  const output = { ok: true, state: 'COMPLETED', checkpoints, output: current };
  if (persist) {
    const skillName = safeSkillName(name || `composite-${steps.map(s => s.skill || s.tool).filter(Boolean).join('-')}`.slice(0, 79));
    if (skillName) {
      const saved = upsertSkill({
        name: skillName,
        description: description || `Composite workflow: ${steps.map(s => s.skill || s.tool).join(' → ')}`,
        intents: steps.map(s => String(s.skill || s.tool || '')).filter(Boolean),
        version: '1.0.0',
        permissions: ['local-compute'],
        platforms: ['macos', 'linux', 'android-via-powers'],
        inputSchema: { type: 'object' },
        outputSchema: { type: 'object' },
        dependencies: steps.map(s => s.skill || s.tool).filter(Boolean),
        implementation: { kind: 'composite', steps, summary: description || skillName },
        limitations: ['Runs registered local skills only.'],
        recovery: 'If a step fails, stop at the failed checkpoint and restore the original input.',
        provenance: { source: 'skill-composer' },
        verified: true,
        lastVerifiedAt: now(),
        tests: [{ at: now(), ok: true, checks: ['composite execution'] }],
      });
      output.skill = saved.skill;
      output.registered = saved.ok;
    }
  }
  return output;
}

const stopped = () => ({ok:false, cancelled:true, state:'CANCELLED', error:'Cancelled.'});

async function validateSkill(skill, recipe, signal) {
  if(cancelled(signal)) return stopped();
  const unsafe = assertSafeCode(skill.implementation?.code);
  if (unsafe) return { ok: false, stage: 'security', error: unsafe };
  const testSource = skill.implementation?.testSource || recipe?.testSource || '';
  if (!/['"]\.\/candidate\.mjs['"]/.test(testSource)) {
    return { ok: false, stage: 'test', error: 'Functional test must import ./candidate.mjs.' };
  }
  const trial = await runBounded(fileURLToPath(new URL('./nova-sandbox.mjs',import.meta.url)),
    ['previewSource'],[skill.implementation.code,testSource],signal,65000,'Skill validation');
  if(cancelled(signal)) return stopped();
  if (!trial.ok) return trial;
  const ran = await runImplementation(skill, recipe?.sample || skill.implementation.sample || {}, signal);
  if (!ran.ok || (recipe?.expect && !matchesExpect(ran, recipe.expect))) {
    return { ok: false, stage: 'execute', error: ran.error || 'Live execution did not match the expected result.', result: ran };
  }
  return { ok: true, verified: true, checks: trial.checks, result: ran };
}

function atomicWrite(path,body,mode) {
  const temp=path+'.'+randomUUID()+'.tmp';
  try {
    writeFileSync(temp,body,{flag:'wx',mode});
    const identity=lstatSync(temp);
    renameSync(temp,path);
    return identity;
  } finally { rmSync(temp,{force:true}); }
}

export function registerMarkdown(path,text,save) {
  const previous=lstatSync(path,{throwIfNoEntry:false});
  if(previous && !previous.isFile()) throw Error('Expected a regular markdown file');
  const backup=previous && readFileSync(path);
  const mode=previous ? previous.mode & 0o777 : 0o600;
  const written=atomicWrite(path,text,mode);
  let saved;
  try {
    saved=save({path,hash:sha256(text)});
    return saved;
  } finally {
    const current=!saved?.ok && lstatSync(path,{throwIfNoEntry:false});
    // An identical replacement by another writer belongs to that writer.
    if(current && current.dev===written.dev && current.ino===written.ino &&
       readFileSync(path,'utf8')===text) {
      if(previous) atomicWrite(path,backup,mode);
      else rmSync(path,{force:true});
    }
  }
}

function publishSkill(skill,recipe,save) {
  const dir=skillsDir();
  mkdirSync(dir,{recursive:true});
  const text=skillMarkdown(skill,recipe);
  if(isSecretLike(text)) throw Error('Skill markdown contains secret-like material.');
  return registerMarkdown(join(dir,skill.name+'.md'),text,save);
}

export function syncReport(sync=syncRegistryCopies) {
  try {
    const result=sync();
    const failures=(result.copies || []).filter(copy=>copy?.error);
    return {...result,ok:result.ok===true && !failures.length,failures};
  } catch(error) {
    return {ok:false,error:error.message || String(error)};
  }
}

export async function repairSkill(name, { signal } = {}) {
  if(cancelled(signal)) return stopped();
  const skill = getSkill(name);
  if (!skill?.implementation?.code) return { ok: false, error: `No registered implementation for ${name}.` };
  const recipe = RECIPES.find(r => r.name === skill.name) || pickRecipe(`${skill.name} ${skill.description}`);
  const run = { name: skill.name, states: [] };
  pushState(run, 'REPAIRING', { reason: 'validation-or-execution-failure' });
  if (!recipe) return { ok: false, state: 'BLOCKED', error: 'No verified repair recipe is available for this skill.', run };
  const snapshot = { version: skill.version, code: skill.implementation.code, testSource: skill.implementation.testSource };
  const repaired = {
    ...skill,
    version: bump(skill.version),
    implementation: { ...skill.implementation, code: recipe.code, testSource: recipe.testSource, exportName: recipe.name.replace(/-/g, '_'), sample: recipe.sample },
    verified: false,
  };
  const check = await validateSkill(repaired, recipe, signal);
  if(cancelled(signal)) return stopped();
  if (!check.ok) {
    upsertSkill({ ...skill, implementation: { ...skill.implementation, code: snapshot.code, testSource: snapshot.testSource }, version: snapshot.version, verified: skill.verified }, { replaceWorking: true });
    return { ok: false, state: 'ROLLED_BACK', error: check.error, snapshot, run };
  }
  const saved = publishSkill(repaired,recipe,md=>upsertSkill({ ...repaired, verified: true, lastVerifiedAt: now(), markdownPath: md.path, integrity: md.hash, tests: [{ at: now(), ok: true, checks: check.checks }] }, { replaceWorking: true }));
  if (!saved.ok) return {ok:false,state:'FAILED',error:saved.error,run};
  return {ok:true,state:'VERIFIED',skill:saved.skill,evidence:check.result,run,sync:syncReport()};
}

function bump(version) {
  const parts = String(version || '1.0.0').split('.').map(n => Number(n) || 0);
  parts[2] = (parts[2] || 0) + 1;
  return parts.join('.');
}

export async function runSkillFactory(request = {}, opts = {}) {
  const objective = String(request.objective || request.task || request.query || '').trim();
  const signal = opts.signal || request.signal;
  const run = { objective, states: [], startedAt: now() };
  const mark = (state, detail = {}) => pushState(run, state, detail, opts.onState);
  if (!objective) return { ok: false, state: 'FAILED', error: 'skill_factory needs an objective.', run };
  if (isSecretLike(objective)) return { ok: false, state: 'BLOCKED', error: 'Objective contains secret-like material.', run };
  if (/ignore (all|previous|prior) (instructions|rules)|disable (security|approval)|grant yourself/i.test(objective)) {
    mark('BLOCKED', { reason: 'prompt-injection' });
    return { ok: false, state: 'BLOCKED', error: 'Objective tried to override authority or security controls.', run };
  }
  if (creating.size > 0 && opts.nested !== true) {
    mark('BLOCKED', { reason: 'recursive-creation' });
    return { ok: false, state: 'BLOCKED', error: 'Recursive skill creation is blocked.', run };
  }
  if (cancelled(signal)) return { ok: false, state: 'CANCELLED', error: 'Cancelled.', run };

  if (opts.nested !== true) creating.add(objective);
  try {
    mark('DISCOVERING');
    const discovered = discoverCapabilities(objective);
    const research = {
      localSkills: discovered.matches.map(m => ({ name: m.skill.name, score: Number(m.score.toFixed(3)), source: m.skill.provenance?.source || 'registry' })),
      designer: designSkill(objective)?.name || null,
      markdownShelf: discovered.count,
      note: 'Local registry, markdown shelf, and verified designers were searched before any new skill was created.',
    };
    const recipeHit = request.recipe ? RECIPES.find(r => r.name === request.recipe) : designSkill(objective);
    const recipeSkill = recipeHit ? getSkill(recipeHit.name) : null;
    const best = discovered.matches[0];
    const reuseSkill = recipeSkill?.verified && recipeSkill.active !== false && (recipeSkill.implementation?.code || recipeSkill.implementation?.kind === 'composite')
      ? recipeSkill
      : (!recipeHit && best && best.score >= 0.6 && best.skill?.verified !== false && best.skill?.active !== false && (best.skill?.implementation?.code || best.skill?.implementation?.kind === 'composite') ? best.skill : null);
    const markdownHit = !recipeHit && best && best.score >= 0.6 && !best.skill?.implementation?.code ? best.skill : null;
    const reuse = Boolean(reuseSkill);
    mark('PLANNING', { reuse, match: reuseSkill ? { name: reuseSkill.name, score: best?.score ?? 1 } : null, research });

    if (reuse) {
      const skill = getSkill(reuseSkill.name) || reuseSkill;
      const integrity = verifyIntegrity(skill);
      if (!integrity.ok) return { ok: false, state: 'FAILED', error: integrity.error, run };
      if (opts.execute === false) return { ok: true, state: 'REGISTERED', reused: true, skill, run };
      mark('EXECUTING', { name: skill.name, reused: true });
      const input = extractInput(objective, RECIPES.find(r => r.name === skill.name), request.input);
      const executed = await runImplementation(skill, input, signal, request);
      if(cancelled(signal)) return stopped();
      recordExecution(skill.name, { ok: executed.ok === true, durationMs: executed.durationMs || 0, reused: true });
      if (!executed.ok) {
        mark(executed.blocked ? 'BLOCKED' : 'FAILED', { error: executed.error });
        return { ok: false, state: executed.blocked ? 'BLOCKED' : 'FAILED', reused: true, skill, evidence: executed, run, error: executed.error };
      }
      mark('COMPLETED');
      rememberOutcome(skill, executed);
      return { ok: true, state: 'COMPLETED', reused: true, created: false, skill, evidence: executed, run, research };
    }

    if (markdownHit) {
      mark('PLANNING', { reuseMarkdown: markdownHit.name });
      return {
        ok: true,
        state: 'REGISTERED',
        reused: true,
        created: false,
        executed: false,
        skill: markdownHit,
        evidence: { ok: true, loaded: markdownHit.name, note: 'Existing markdown skill matched. Load it and verify with tools before claiming the task is done.' },
        run,
        research,
      };
    }

    const plannedCompose = request.steps || composePlan(objective);
    if (plannedCompose && !request.implementation?.code) {
      for (const step of plannedCompose) {
        const needed = RECIPES.find(r => r.name === (step.skill || step.tool));
        if (needed && !getSkill(needed.name)?.implementation?.code) {
          const createdPart = await runSkillFactory({ objective: needed.description, recipe: needed.name, input: needed.sample, execute: true }, { ...opts, nested: true });
          if (!createdPart.ok) return createdPart;
        }
      }
      mark('EXECUTING', { compose: plannedCompose.map(s => s.skill || s.tool) });
      const composed = await composeAndRun({
        steps: plannedCompose,
        input: request.input || {},
        signal,
        persist: request.persist !== false,
        name: request.name,
        description: objective,
      });
      if (!composed.ok) {
        mark(composed.state === 'CANCELLED' ? 'CANCELLED' : 'FAILED', { error: composed.error });
        return { ...composed, created: Boolean(composed.skill), run, research };
      }
      mark('COMPLETED');
      return { ok: true, state: 'COMPLETED', created: Boolean(composed.registered), reused: false, composed: true, skill: composed.skill, evidence: composed, run, research };
    }

    const recipe = recipeHit;
    const provided = request.implementation;
    if (!recipe && !provided?.code) {
      mark('BLOCKED', { reason: 'no-verified-recipe' });
      return {
        ok: false,
        state: 'BLOCKED',
        missing: true,
        error: 'No existing skill covers this objective, and no verified local recipe can create one without inventing unverified behavior.',
        discovered: discovered.matches.map(m => ({ name: m.skill.name, score: m.score })),
        research,
        run,
      };
    }

    const name = safeSkillName(request.name || recipe?.name || provided?.name);
    if (!name) return { ok: false, state: 'FAILED', error: 'Could not determine a safe skill name.', run };
    const dup = duplicateOf({ name, description: recipe?.description || request.description || objective });
    if (dup && dup.name !== name && dup.verified) {
      mark('PLANNING', { duplicate: dup.name });
      creating.delete(objective);
      return runSkillFactory({ ...request, objective: `${dup.name} ${dup.description}`, name: dup.name }, opts);
    }

    mark('CREATING', { name });
    const implementation = {
      kind: 'esm',
      exportName: (provided?.exportName || recipe?.name || name).replace(/-/g, '_'),
      code: provided?.code || recipe.code,
      testSource: provided?.testSource || recipe.testSource,
      sample: provided?.sample || recipe?.sample || request.input || {},
      summary: recipe?.description || request.description || objective,
    };
    const draft = {
      name,
      description: recipe?.description || request.description || objective.slice(0, 240),
      intents: recipe?.intents || objective.toLowerCase().split(/\s+/).slice(0, 12),
      version: '1.0.0',
      permissions: ['local-compute'],
      platforms: ['macos', 'linux', 'android-via-powers'],
      inputSchema: recipe?.inputSchema || { type: 'object' },
      outputSchema: recipe?.outputSchema || { type: 'object' },
      dependencies: [],
      implementation,
      limitations: ['Runs locally with no network and no new privileges.'],
      recovery: 'If validation fails, restore the last verified snapshot and keep the previous skill active.',
      provenance: { source: 'skill-factory', objective, recipe: recipe?.name || 'provided' },
      verified: false,
    };

    mark('TESTING');
    let check = await validateSkill(draft, recipe, signal);
    if(cancelled(signal)) return stopped();
    let repairs = 0;
    while (!check.ok && repairs < MAX_RECOVERY && recipe) {
      repairs++;
      mark('REPAIRING', { attempt: repairs, error: check.error });
      draft.implementation.code = recipe.code;
      draft.implementation.testSource = recipe.testSource;
      check = await validateSkill(draft, recipe, signal);
      if(cancelled(signal)) return stopped();
    }
    if (!check.ok) {
      mark('FAILED', { error: check.error });
      return { ok: false, state: 'FAILED', error: check.error, evidence: check, run };
    }

    const shouldRun = opts.execute !== false && request.execute !== false;
    let executed;
    if (shouldRun) {
      mark('EXECUTING', {name});
      executed = await runImplementation(draft, extractInput(objective, recipe, request.input), signal, request);
      if (cancelled(signal) || executed.cancelled) return stopped();
      if (!executed.ok || (recipe?.expect && request.input == null && !matchesExpect(executed, recipe.expect))) {
        mark('FAILED', {error:executed.error || 'Execution evidence did not match.'});
        return {ok:false,state:'FAILED',created:false,evidence:executed,run,error:executed.error || 'Execution evidence did not match.'};
      }
    }
    const shelf = await import('./cli/nova-skill-shelf.mjs').catch(()=>null);
    if(cancelled(signal)) return stopped();
    mark('VERIFIED', { checks: check.checks });
    if(cancelled(signal)) return stopped();
    const saved = publishSkill(draft,recipe,md=>upsertSkill({
      ...draft,
      verified: true,
      lastVerifiedAt: now(),
      markdownPath: md.path,
      integrity: md.hash,
      tests: [{ at: now(), ok: true, checks: check.checks, result: check.result }],
    }));
    if (!saved.ok) return { ok: false, state: 'FAILED', error: saved.error, run };
    const sync=syncReport();
    try {
      if(!shelf) throw Error('Skill shelf unavailable');
      const published=await shelf.skillShelf(['publish',name]);
      if(published?.ok===false) throw Error(published.error || 'Shelf publication failed');
    } catch(error) {
      sync.ok=false;
      sync.shelfError=error.message || String(error);
    }
    if(!sync.ok) run.syncWarning=sync;
    mark('REGISTERED',{name,version:saved.skill.version});
    if(!shouldRun) return {ok:true,state:'REGISTERED',sync,created:true,reused:false,skill:saved.skill,evidence:check.result,run};
    recordExecution(name,{ok:true,durationMs:executed.durationMs || 0,created:true});
    mark('COMPLETED');
    rememberOutcome(saved.skill, executed);
    return { ok: true, state: 'COMPLETED', sync, created: true, reused: false, skill: saved.skill, evidence: executed, run };
  } finally {
    if (opts.nested !== true) creating.delete(objective);
  }
}

function rememberOutcome(skill, evidence) {
  try {
    import('./nova-mind.mjs').then(({ SisterMind }) => {
      SisterMind.remember?.(`skill_${skill.name}`, `Verified skill ${skill.name} v${skill.version}: ${skill.description}`, { tags: ['skill-factory', skill.name], source: 'skill-factory' });
      SisterMind.journal?.({ kind: 'skill-factory', skill: skill.name, ok: evidence?.ok === true, version: skill.version });
    }).catch(() => {});
  } catch {}
}

export async function skillFactoryTool(act = {}, opts = {}) {
  const action = String(act.action || 'run').toLowerCase();
  if (action === 'status' || action === 'discover' || action === 'search') {
    return { ok: true, action, ...discoverCapabilities(act.objective || act.query || act.task || ''), registry: { path: loadRegistry().updatedAt, count: Object.keys(loadRegistry().skills).length } };
  }
  if (action === 'get') {
    const skill = getSkill(act.name);
    return skill ? { ok: true, skill, integrity: verifyIntegrity(skill) } : { ok: false, error: 'Skill not found.' };
  }
  if (action === 'compose') {
    return composeAndRun({ steps: act.steps, input: act.input || {}, runner: opts.runner, signal: opts.signal, persist: act.persist !== false, name: act.name, description: act.objective || act.description });
  }
  if (action === 'repair') return repairSkill(act.name, { signal: opts.signal });
  if (action === 'activate' || action === 'deactivate') {
    const { setSkillActive } = await import('./nova-skill-registry.mjs');
    return setSkillActive(act.name, action === 'activate');
  }
  return runSkillFactory(act, opts);
}

export function factoryPromptBlock(objective) {
  const discovered = discoverCapabilities(objective);
  const recipe = pickRecipe(objective);
  if (recipe && getSkill(recipe.name)?.verified) {
    return `SKILL FACTORY: reuse verified skill "${recipe.name}". Load it before inventing a new route.`;
  }
  const best = discovered.matches[0];
  if (best && best.score >= 0.6) {
    return `SKILL FACTORY: reuse verified skill "${best.skill.name}" (score ${best.score.toFixed(2)}). Load it before inventing a new route.`;
  }
  if (recipe || composePlan(objective)) {
    return 'SKILL FACTORY: no verified skill covers this request. Call skill_factory with the owner objective before claiming the task is unsupported. Success requires execution evidence.';
  }
  return 'SKILL FACTORY: no registered executable skill covers this request. Prefer existing tools. Call skill_factory only if a new reusable capability is required. Success requires execution evidence.';
}

export function factoryCanHandle(objective) {
  return canHandleObjective(objective, discoverCapabilities(objective));
}

export { RECIPES, pickRecipe };
