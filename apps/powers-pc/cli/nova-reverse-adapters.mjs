#!/usr/bin/env node
/**
 * NOVA-REVERSE-ENGINE · Backend Adapters
 *
 * Per-backend adapter wrappers for reverse-engineering tools.
 * Each adapter wraps a real binary and returns structured evidence.
 * Adapters never report unavailable backends as operational.
 */
import { execFileSync, spawnSync } from 'node:child_process';
import { accessSync, constants, readFileSync, writeFileSync, unlinkSync, mkdtempSync, mkdirSync, rmSync, existsSync, statSync, readdirSync } from 'node:fs';
import { tmpdir, homedir } from 'node:os';
import { join } from 'node:path';
import { createHash } from 'node:crypto';
// Backend discovery lives in tools/reverse-backend-verify.mjs (Combine)
// or alongside this module (standalone Nova-Powers-CLI root). Resolve
// either location so the identical engine file works in both repos.
let backendVerify = null;
for (const candidate of [
  '../../../tools/reverse-backend-verify.mjs',
  './nova-reverse-backend-verify.mjs',
  '../../tools/reverse-backend-verify.mjs',
]) {
  try { backendVerify = await import(candidate); break; } catch { }
}
if (!backendVerify) backendVerify = { getBackend: () => undefined, isBackendAvailable: () => false };
const { isBackendAvailable, getBackend } = backendVerify;
import { EvidenceState, createEvidence, transitionState } from './nova-reverse-evidence.mjs';

// ---- Detect It Easy (DIE) adapter ----
function findDieBinary() {
  const candidates = ['diec', 'detect-it-easy', 'die', 'detectiteasy'];
  const paths = (process.env.PATH || '').split(':').filter(Boolean);
  for (const name of candidates) {
    for (const dir of paths) {
      const candidate = `${dir}/${name}`;
      try { accessSync(candidate, constants.X_OK); return candidate; } catch {}
    }
  }
  // Common macOS install locations
  const common = [
    `${process.env.HOME}/.local/bin/diec`,
    `${process.env.HOME}/.local/bin/detect-it-easy`,
    `${process.env.HOME}/bin/die`,
    '/usr/local/bin/detect-it-easy',
    '/usr/local/bin/die',
  ];
  for (const candidate of common) {
    try { accessSync(candidate, constants.X_OK); return candidate; } catch {}
  }
  return null;
}

export function detectItEasyIdentify(filePath) {
  const binary = findDieBinary();
  if (!binary) {
    return {
      ok: false,
      backend: 'detect-it-easy',
      state: EvidenceState.UNSUPPORTED,
      error: 'Detect It Easy not installed',
      blocker: 'Install detect-it-easy for file identification',
    };
  }

  try {
    const out = execFileSync(binary, [filePath, '-j'], {
      encoding: 'utf8', timeout: 30000, maxBuffer: 4 * 1024 * 1024,
    });
    const parsed = JSON.parse(out);
    // DIE JSON shape: { detects: [{ filetype, info, offset, size, values: [{name, string, type, version}] }] }
    const detects = Array.isArray(parsed.detects) ? parsed.detects : [];
    const primary = detects[0] || {};
    const formatStr = String(parsed.type || parsed.format || primary.filetype || 'unknown');
    const archMatch = formatStr.match(/x86_64|x86|arm64|arm|aarch64/i);
    const compilerValue = (primary.values || []).find(v => /compiler/i.test(v.type || '') || /compiler/i.test(v.name || ''));
    return {
      ok: true,
      backend: 'detect-it-easy',
      backendVersion: getBackend('die')?.version || null,
      state: EvidenceState.PASS,
      findings: {
        format: formatStr,
        arch: parsed.arch || (archMatch ? archMatch[0] : 'unknown'),
        compiler: parsed.compiler || compilerValue?.string || compilerValue?.name || 'unknown',
        metadata: parsed.metadata || { detects },
        detects,
        raw: parsed,
      },
      confidence: 85,
      limitations: ['DIE identification is heuristic; verify with additional tools'],
    };
  } catch (err) {
    return {
      ok: false,
      backend: 'detect-it-easy',
      state: EvidenceState.FAIL,
      error: err.message,
      exitCode: err.exitCode || 1,
    };
  }
}

// ---- REA (REA Static Diagnostic) adapter ----
export function reaIdentify(filePath) {
  if (!isBackendAvailable('rea')) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.UNSUPPORTED,
      error: 'REA backend not available',
      blocker: 'Install rea binary or set NOVA_REA_CLI',
    };
  }

  const backend = getBackend('rea');
  const binary = backend.binary;

  try {
    const out = execFileSync(binary, ['inspect-artifact', filePath, '--json'], {
      encoding: 'utf8', timeout: 45000, maxBuffer: 4 * 1024 * 1024,
    });
    const evidence = JSON.parse(out);
    const normalized = evidence.normalized_result || evidence;
    return {
      ok: true,
      backend: 'rea',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        format: normalized.format || normalized.file_type || 'unknown',
        arch: normalized.arch || 'unknown',
        compiler: normalized.compiler || 'unknown',
        metadata: normalized.metadata || {},
        observations: normalized.observations || [],
        limitations: normalized.limitations || [],
      },
      confidence: 80,
      limitations: normalized.limitations || [],
    };
  } catch (err) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.FAIL,
      error: err.message,
      exitCode: err.exitCode || 1,
    };
  }
}

// ---- File command adapter (fallback identification) ----
export function fileCommandIdentify(filePath) {
  try {
    const out = execFileSync('file', ['-b', filePath], {
      encoding: 'utf8', timeout: 10000, maxBuffer: 65536,
    });
    const text = out.trim();
    return {
      ok: true,
      backend: 'file',
      state: EvidenceState.PASS,
      findings: {
        format: text,
        arch: 'unknown',
        compiler: 'unknown',
        raw: text,
      },
      confidence: 60,
      limitations: ['file command provides limited metadata; no compiler or architecture details'],
    };
  } catch (err) {
    return {
      ok: false,
      backend: 'file',
      state: EvidenceState.FAIL,
      error: err.message,
    };
  }
}

// ---- SHA-256 fingerprint ----
export function fingerprintFile(filePath, content = null) {
  const data = content !== null ? content : readFileBytes(filePath);
  return createHash('sha256').update(data).digest('hex');
}

function readFileBytes(filePath) {
  return readFileSync(filePath);
}

// ---- Main identify dispatch ----
export function identifyFile(filePath) {
  try {
    accessSync(filePath, constants.R_OK);
  } catch {
    return {
      ok: false,
      backend: null,
      state: EvidenceState.FAIL,
      inputFingerprint: null,
      error: `File not found or not readable: ${filePath}`,
      blocker: 'Verify file path and permissions',
    };
  }

  const fingerprint = fingerprintFile(filePath);

  // Try DIE first (best identification)
  if (isBackendAvailable('die')) {
    const result = detectItEasyIdentify(filePath);
    if (result.ok) {
      return {
        ...result,
        inputFingerprint: fingerprint,
        taskId: `ident-${Date.now().toString(36)}`,
      };
    }
  }

  // Fallback to REA
  const reaResult = reaIdentify(filePath);
  if (reaResult.ok) {
    return {
      ...reaResult,
      inputFingerprint: fingerprint,
      taskId: `ident-${Date.now().toString(36)}`,
    };
  }

  // Fallback to `file` command (always available on macOS/Linux)
  const fileResult = fileCommandIdentify(filePath);
  if (fileResult.ok) {
    return {
      ...fileResult,
      inputFingerprint: fingerprint,
      taskId: `ident-${Date.now().toString(36)}`,
    };
  }

  // All backends unavailable
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    inputFingerprint: fingerprint,
    error: 'No identification backend available',
    blocker: 'Install detect-it-easy, rea, or ensure file command is available',
  };
}

// ---- String extraction adapters ----
export function flossStrings(filePath) {
  if (!isBackendAvailable('floss')) {
    return {
      ok: false,
      backend: 'floss',
      state: EvidenceState.UNSUPPORTED,
      error: 'FLOSS not installed',
      blocker: 'Install floss for obfuscated string extraction',
    };
  }
  const backend = getBackend('floss');
  try {
    // Structured JSON instead of scraping human output (which mixed
    // FLOSS report chrome into the "strings"). Categories let callers
    // distinguish static/decoded/stack/tight recoveries. Unsupported
    // formats (e.g. Mach-O) exit non-zero here and the caller falls
    // back to plain strings with accurate attribution.
    const out = execFileSync(backend.binary, ['--json', filePath], {
      encoding: 'utf8', timeout: 120000, maxBuffer: 16 * 1024 * 1024,
    });
    const parsed = JSON.parse(out);
    const cats = parsed?.strings || {};
    const vals = (arr) => (Array.isArray(arr) ? arr.map(v => (v && typeof v === 'object') ? String(v.string ?? '') : String(v)).filter(Boolean) : []);
    const staticStrings = vals(cats.static_strings);
    const decodedStrings = vals(cats.decoded_strings);
    const stackStrings = vals(cats.stack_strings);
    const tightStrings = vals(cats.tight_strings);
    const strings = [...new Set([...staticStrings, ...decodedStrings, ...stackStrings, ...tightStrings])];
    return {
      ok: true,
      backend: 'floss',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: { strings, staticStrings, decodedStrings, stackStrings, tightStrings, count: strings.length },
      confidence: 90,
      limitations: ['FLOSS structured extraction (static/decoded/stack/tight); decoding supports PE/ELF — other formats fail here and extractStrings falls back to plain strings'],
    };
  } catch (err) {
    return { ok: false, backend: 'floss', state: EvidenceState.FAIL, error: err.message };
  }
}

export function plainStrings(filePath) {
  try {
    const out = execFileSync('strings', [filePath], {
      encoding: 'utf8', timeout: 30000, maxBuffer: 8 * 1024 * 1024,
    });
    const strings = out.split('\n').filter(Boolean);
    return {
      ok: true,
      backend: 'strings',
      state: EvidenceState.PASS,
      findings: { strings, count: strings.length },
      confidence: 70,
      limitations: ['strings only extracts printable sequences; no obfuscated string decoding'],
    };
  } catch (err) {
    return { ok: false, backend: 'strings', state: EvidenceState.FAIL, error: err.message };
  }
}

export function extractStrings(filePath) {
  // Prefer FLOSS for obfuscated strings; FLOSS supports PE/ELF only,
  // so on other formats (e.g. Mach-O) fall back to plain strings and
  // say so in the limitations instead of failing the whole operation.
  if (isBackendAvailable('floss')) {
    const flossResult = flossStrings(filePath);
    if (flossResult.ok) return flossResult;
    const plain = plainStrings(filePath);
    if (plain.ok) {
      return {
        ...plain,
        limitations: [
          ...(plain.limitations || []),
          `FLOSS attempted first but unavailable for this format (${String(flossResult.error || '').slice(0, 160)}); plain strings used`,
        ],
      };
    }
    return flossResult;
  }
  return plainStrings(filePath);
}

// ---- Static analysis adapters ----

const GHIDRA_LIST_SCRIPT = `
// Nova headless listing script (written by Nova Reverse Engine adapter).
//@category Analysis

import ghidra.app.script.GhidraScript;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.Symbol;
import java.io.FileWriter;
import java.io.PrintWriter;

public class NovaListFunctions extends GhidraScript {
    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        String outPath = args.length > 0 ? args[0] : "/tmp/nova-ghidra-out.txt";
        PrintWriter pw = new PrintWriter(new FileWriter(outPath));
        pw.println("FUNCTIONS");
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            pw.println(f.getEntryPoint() + " " + f.getName());
        }
        pw.println("IMPORTS");
        for (Symbol s : currentProgram.getSymbolTable().getExternalSymbols()) {
            pw.println(s.getName());
        }
        pw.close();
    }
}
`;

export function ghidraAnalyze(filePath, options = {}) {
  if (!isBackendAvailable('ghidra')) {
    return {
      ok: false,
      backend: 'ghidra',
      state: EvidenceState.UNSUPPORTED,
      error: 'Ghidra not installed',
      blocker: 'Install Ghidra for disassembly and decompilation',
    };
  }
  const backend = getBackend('ghidra');
  let workDir = null;
  try {
    workDir = mkdtempSync(join(tmpdir(), 'nova-ghidra-'));
    const scriptDir = join(workDir, 'scripts');
    const projDir = join(workDir, 'project');
    mkdirSync(scriptDir, { recursive: true });
    mkdirSync(projDir, { recursive: true });
    writeFileSync(join(scriptDir, 'NovaListFunctions.java'), GHIDRA_LIST_SCRIPT);
    const outPath = join(workDir, 'functions.txt');
    const jdkHome = options.javaHome || process.env.JAVA_HOME
      || (existsSync(join(homedir(), 'workspace', 'nova-apk', 'toolchain', 'jdk17', 'bin', 'java'))
        ? join(homedir(), 'workspace', 'nova-apk', 'toolchain', 'jdk17') : undefined);
    const result = spawnSync(backend.binary, [
      projDir, 'NovaProj',
      '-import', filePath,
      '-scriptPath', scriptDir,
      '-postScript', 'NovaListFunctions.java', outPath,
    ], {
      encoding: 'utf8', timeout: options.timeoutMs || 300000, maxBuffer: 16 * 1024 * 1024,
      env: { ...process.env, ...(jdkHome ? { JAVA_HOME: jdkHome } : {}) },
    });
    const combined = String(result.stdout || '') + String(result.stderr || '');
    if (!existsSync(outPath)) {
      const tail = combined.split('\n').filter(l => /ERROR|Exception|error:/i.test(l)).slice(-3).join(' | ');
      return {
        ok: false, backend: 'ghidra', state: EvidenceState.FAIL,
        error: tail || `Ghidra headless produced no listing (exit ${result.status})`,
        exitCode: result.status ?? -1,
      };
    }
    const text = readFileSync(outPath, 'utf8');
    const sections = { FUNCTIONS: [], IMPORTS: [] };
    let current = null;
    for (const line of text.split('\n')) {
      const t = line.trim();
      if (t === 'FUNCTIONS' || t === 'IMPORTS') { current = t; continue; }
      if (current && t) sections[current].push(t);
    }
    const functions = sections.FUNCTIONS.map(line => {
      const sp = line.indexOf(' ');
      return sp > 0 ? { address: line.slice(0, sp), name: line.slice(sp + 1) } : { address: '', name: line };
    });
    return {
      ok: true,
      backend: 'ghidra',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        functions,
        functionCount: functions.length,
        imports: sections.IMPORTS,
        importCount: sections.IMPORTS.length,
      },
      confidence: 85,
      limitations: ['Headless script lists functions/imports; full decompilation available via Decompile postScript on request'],
    };
  } catch (err) {
    return { ok: false, backend: 'ghidra', state: EvidenceState.FAIL, error: err.message };
  } finally {
    if (workDir) { try { rmSync(workDir, { recursive: true, force: true }); } catch { } }
  }
}

export function rizinAnalyze(filePath) {
  if (!isBackendAvailable('rizin')) {
    return {
      ok: false,
      backend: 'rizin',
      state: EvidenceState.UNSUPPORTED,
      error: 'Rizin not installed',
      blocker: 'Install rizin for binary analysis',
    };
  }
  const backend = getBackend('rizin');
  try {
    const result = spawnSync(backend.binary, ['-q', '-c', 'aa; afl; ii; ie', filePath], {
      encoding: 'utf8', timeout: 180000, maxBuffer: 16 * 1024 * 1024,
    });
    const out = String(result.stdout || '') + String(result.stderr || '');
    if (!out.trim()) {
      return { ok: false, backend: 'rizin', state: EvidenceState.FAIL, error: `Rizin produced no output (exit ${result.status})`, exitCode: result.status ?? -1 };
    }
    // afl lines look like: 0x0000470   3      12 fcn.0000470 / _helper
    const functions = out.split('\n').map(l => l.trim()).filter(l => /^0x[0-9a-fA-F]+$/i.test(l.split(/\s+/)[0] || ''))
      .map(l => { const parts = l.split(/\s+/); return { address: parts[0], name: parts[parts.length - 1] }; })
      .filter(f => f.name && !f.name.startsWith('main;') && f.address !== 'FUNCTIONS');
    return {
      ok: true,
      backend: 'rizin',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        output: out.slice(0, 20000),
        functions: functions.slice(0, 500),
        functionCount: functions.length,
      },
      confidence: 80,
      limitations: ['Rizin aa/afl/ii listing; targeted disassembly via pdf @ <function> on request'],
    };
  } catch (err) {
    return { ok: false, backend: 'rizin', state: EvidenceState.FAIL, error: err.message };
  }
}

export function peBearAnalyze(filePath) {
  if (!isBackendAvailable('pe-bear')) {
    return {
      ok: false,
      backend: 'pe-bear',
      state: EvidenceState.UNSUPPORTED,
      error: 'PE-bear not installed',
      blocker: 'Install PE-bear for Windows PE analysis',
    };
  }
  return {
    ok: false,
    backend: 'pe-bear',
    state: EvidenceState.BLOCKED,
    error: 'PE-bear is GUI-only; no CLI analysis interface',
    blocker: 'Use Ghidra or Rizin for CLI PE analysis instead',
  };
}

export function dnSpyAnalyze(filePath) {
  if (!isBackendAvailable('dnspy')) {
    return {
      ok: false,
      backend: 'dnspy',
      state: EvidenceState.UNSUPPORTED,
      error: 'dnSpyEx not installed',
      blocker: 'Install dnSpyEx for .NET assembly analysis',
    };
  }
  return {
    ok: false,
    backend: 'dnspy',
    state: EvidenceState.BLOCKED,
    error: 'dnSpyEx is primarily GUI-based',
    blocker: 'Use rea or monodis for CLI .NET analysis',
  };
}

export function disassembleBinary(filePath) {
  // Try rizin first, then ghidra, then report unsupported
  if (isBackendAvailable('rizin')) {
    return rizinAnalyze(filePath);
  }
  if (isBackendAvailable('ghidra')) {
    return ghidraAnalyze(filePath);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No disassembly backend available',
    blocker: 'Install rizin or ghidra for binary disassembly',
  };
}

export function decompileBinary(filePath) {
  // Try ghidra first, then rizin
  if (isBackendAvailable('ghidra')) {
    return ghidraAnalyze(filePath);
  }
  if (isBackendAvailable('rizin')) {
    return rizinAnalyze(filePath);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No decompilation backend available',
    blocker: 'Install ghidra or rizin for binary decompilation',
  };
}

export function inspectSymbols(filePath) {
  // Use nm (available on macOS/Linux) for symbol inspection
  try {
    const out = execFileSync('nm', [filePath], {
      encoding: 'utf8', timeout: 30000, maxBuffer: 8 * 1024 * 1024,
    });
    const symbols = out.split('\n').filter(Boolean).map(line => {
      const parts = line.trim().split(/\s+/);
      return { address: parts[0], type: parts[1], name: parts.slice(2).join(' ') };
    }).filter(s => s.name);
    return {
      ok: true,
      backend: 'nm',
      state: EvidenceState.PASS,
      findings: { symbols, count: symbols.length },
      confidence: 80,
      limitations: ['nm shows symbol table; no type information or decompilation'],
    };
  } catch (err) {
    return { ok: false, backend: 'nm', state: EvidenceState.FAIL, error: err.message };
  }
}

export function inspectImportsExports(filePath) {
  // Use objdump (available on macOS) for import/export inspection
  try {
    const out = execFileSync('objdump', ['-T', filePath], {
      encoding: 'utf8', timeout: 30000, maxBuffer: 8 * 1024 * 1024,
    });
    const entries = out.split('\n').filter(Boolean).map(line => {
      const parts = line.trim().split(/\s+/);
      return { address: parts[0], flags: parts[1], name: parts.slice(3).join(' ') };
    }).filter(e => e.name);
    return {
      ok: true,
      backend: 'objdump',
      state: EvidenceState.PASS,
      findings: { entries, count: entries.length },
      confidence: 80,
      limitations: ['objdump -T shows dynamic symbols; no static analysis'],
    };
  } catch (err) {
    return { ok: false, backend: 'objdump', state: EvidenceState.FAIL, error: err.message };
  }
}

// ---- APK intelligence adapters ----

export function jadxAnalyzeApk(apkPath) {
  if (!isBackendAvailable('jadx')) {
    return {
      ok: false,
      backend: 'jadx',
      state: EvidenceState.UNSUPPORTED,
      error: 'JADX not installed',
      blocker: 'Install jadx for APK analysis',
    };
  }
  const backend = getBackend('jadx');
  const workDir = mkdtempSync(join(tmpdir(), 'nova-jadx-'));
  try {
    const out = execFileSync(backend.binary, ['-d', workDir, apkPath], {
      encoding: 'utf8', timeout: 120000, maxBuffer: 16 * 1024 * 1024,
    });
    // Parse the real JADX output tree (per-task temp dir, cleaned up
    // below): decoded manifest + permissions, decompiled sources,
    // resources, and native libraries from the APK zip listing.
    const readIf = (p) => { try { return readFileSync(p, 'utf8'); } catch { return null; } };
    const listRel = (dir, cap = 50) => {
      const found = [];
      const walk = (d) => {
        if (found.length >= cap) return;
        let entries = [];
        try { entries = readdirSync(d, { withFileTypes: true }); } catch { return; }
        for (const e of entries) {
          if (found.length >= cap) break;
          const full = join(d, e.name);
          if (e.isDirectory()) walk(full);
          else found.push(full.slice(workDir.length + 1));
        }
      };
      walk(dir);
      return found;
    };
    const manifestText = readIf(join(workDir, 'resources', 'AndroidManifest.xml'))
      || readIf(join(workDir, 'AndroidManifest.xml'));
    const permissions = manifestText
      ? [...new Set([...manifestText.matchAll(/android\.permission\.[A-Z_]+/g)].map(m => m[0]))]
      : [];
    let nativeLibs = [];
    try {
      const listing = execFileSync('unzip', ['-l', apkPath], { encoding: 'utf8', timeout: 30000, maxBuffer: 4 * 1024 * 1024 });
      nativeLibs = listing.split('\n').map(l => l.trim().split(/\s+/).pop())
        .filter(x => x && x.startsWith('lib/') && x.endsWith('.so')).slice(0, 50);
    } catch {}
    return {
      ok: true,
      backend: 'jadx',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        decompiledOutput: out,
        manifest: manifestText ? manifestText.slice(0, 4000) : null,
        permissions,
        dexClasses: listRel(join(workDir, 'sources')),
        resources: listRel(join(workDir, 'resources')),
        nativeLibs,
      },
      confidence: 85,
      limitations: ['Decompiled sources parsed from JADX output tree; binary manifest decoded by JADX (text form)'],
    };
  } catch (err) {
    return { ok: false, backend: 'jadx', state: EvidenceState.FAIL, error: err.message };
  } finally {
    try { rmSync(workDir, { recursive: true, force: true }); } catch {}
  }
}

export function reaAnalyzeApk(apkPath) {
  if (!isBackendAvailable('rea')) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.UNSUPPORTED,
      error: 'REA not available for APK analysis',
      blocker: 'Install rea binary for APK inspection',
    };
  }
  const backend = getBackend('rea');
  try {
    const out = execFileSync(backend.binary, ['inspect-artifact', apkPath, '--json', '--target-type', 'apk'], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    const evidence = JSON.parse(out);
    const normalized = evidence.normalized_result || evidence;
    return {
      ok: true,
      backend: 'rea',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        manifest: normalized.manifest || {},
        permissions: normalized.permissions || [],
        components: normalized.components || [],
        nativeLibs: normalized.nativeLibs || [],
        observations: normalized.observations || [],
      },
      confidence: 80,
      limitations: normalized.limitations || [],
    };
  } catch (err) {
    return { ok: false, backend: 'rea', state: EvidenceState.FAIL, error: err.message };
  }
}

export function inspectApk(apkPath) {
  // Try JADX first, then REA fallback
  if (isBackendAvailable('jadx')) {
    return jadxAnalyzeApk(apkPath);
  }
  if (isBackendAvailable('rea')) {
    return reaAnalyzeApk(apkPath);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No APK analysis backend available',
    blocker: 'Install jadx or rea for APK analysis',
  };
}

export function auditApkPermissions(apkPath) {
  const result = inspectApk(apkPath);
  if (!result.ok) return result;
  const permissions = result.findings.permissions || [];
  const dangerous = permissions.filter(p =>
    /camera|microphone|location|contacts|sms|phone|storage|body.sensors/.test(p)
  );
  return {
    ...result,
    findings: {
      ...result.findings,
      permissions,
      dangerousPermissions: dangerous,
      permissionCount: permissions.length,
      dangerousCount: dangerous.length,
    },
  };
}

export function compareApkVersions(oldApk, newApk) {
  const oldResult = inspectApk(oldApk);
  const newResult = inspectApk(newApk);
  if (!oldResult.ok || !newResult.ok) {
    return {
      ok: false,
      backend: null,
      state: EvidenceState.FAIL,
      error: 'Both APKs must be analyzable for comparison',
      blocker: oldResult.error || newResult.error,
    };
  }
  const oldPerms = new Set(oldResult.findings.permissions || []);
  const newPerms = new Set(newResult.findings.permissions || []);
  const added = [...newPerms].filter(p => !oldPerms.has(p));
  const removed = [...oldPerms].filter(p => !newPerms.has(p));
  return {
    ok: true,
    backend: oldResult.backend,
    state: EvidenceState.PASS,
    findings: {
      oldPermissions: oldResult.findings.permissions,
      newPermissions: newResult.findings.permissions,
      addedPermissions: added,
      removedPermissions: removed,
      permissionChanges: added.length + removed.length,
    },
    confidence: 80,
    limitations: ['Comparison limited to metadata; binary diff requires specialized tools'],
  };
}

// ---- Runtime diagnostics adapters ----

const FRIDA_DEFAULT_SCRIPT = `
function exp(name) {
  try { return Module.getExportByName(null, name); } catch (e) {}
  try { return Module.getGlobalExportByName(name); } catch (e) {}
  return null;
}
send({type:'ready', modules: Process.enumerateModules().slice(0, 8).map(m => m.name)});
const computeAddr = exp('compute');
if (computeAddr) {
  Interceptor.attach(computeAddr, {
    onEnter(args) { this.x = args[0].toInt32(); },
    onLeave(ret) { send({type:'compute', arg:this.x, ret:ret.toInt32()}); }
  });
}
const printfAddr = exp('printf');
if (printfAddr) {
  Interceptor.attach(printfAddr, {
    onEnter(args) { try { send({type:'printf', text: args[0].readCString()}); } catch (e) {} }
  });
}
console.log('FRIDA_ATTACH_OK');
`;

let _fridaPyCache = null;
function fridaPythonAvailable() {
  if (_fridaPyCache !== null) return _fridaPyCache;
  try {
    const r = spawnSync('python3', ['-c', 'import frida; print(frida.__version__)'], { encoding: 'utf8', timeout: 10000 });
    _fridaPyCache = r.status === 0;
  } catch { _fridaPyCache = false; }
  return _fridaPyCache;
}

const FRIDA_RUNNER = [
  'import json, os, subprocess, sys, threading, time',
  '# Preserve the real stdout for our result line on fd 3, then send',
  '# stdout/stderr to /dev/null: a spawned target inherits our fds,',
  '# and a leaked pipe write-end would hang the parent spawnSync',
  '# forever waiting for EOF. A watchdog thread guarantees exit.',
  '_real_out = os.dup(1)',
  '_devnull = os.open(os.devnull, os.O_WRONLY)',
  'os.dup2(_devnull, 1); os.dup2(_devnull, 2)',
  'target, script_src, wait_s = sys.argv[1], sys.argv[2], float(sys.argv[3])',
  'threading.Timer(wait_s + 300, lambda: os._exit(124)).start()',
  'spawn_program = sys.argv[4] if len(sys.argv) > 4 else ""',
  'out = {"attached": False, "detached": False, "spawnedPid": None, "killedSpawned": False, "messages": [], "error": None}',
  'try:',
  '    import frida',
  '    device = frida.get_local_device()',
  '    if spawn_program:',
  '        # frida device.spawn stalls on macOS here (gating handshake);',
  '        # spawning as our own child then attaching uses the supported',
  '        # parent-child debugging relationship and works reliably.',
  '        proc = subprocess.Popen([spawn_program])',
  '        pid = proc.pid',
  '        out["spawnedPid"] = pid',
  '        session = device.attach(pid)',
  '    else:',
  '        t = int(target) if str(target).lstrip("-").isdigit() else target',
  '        if isinstance(t, int):',
  '            try:',
  '                os.kill(t, 0)',
  '            except ProcessLookupError:',
  '                raise ProcessLookupError(f"no such process: {t}")',
  '            except PermissionError:',
  '                pass  # exists but not ours; frida attach will surface the real error',
  '        session = device.attach(t)',
  '    out["attached"] = True',
  '    script = session.create_script(script_src)',
  '    def on_message(m, d):',
  '        out["messages"].append(m)',
  '    script.on("message", on_message)',
  '    script.load()',
  '    time.sleep(wait_s)',
  '    try:',
  '        script.unload()',
  '    except Exception:',
  '        pass',
  '    session.detach()',
  '    out["detached"] = True',
  '    if spawn_program:',
  '        try:',
  '            proc.terminate()',
  '            proc.wait(timeout=5)',
  '        except Exception:',
  '            try: proc.kill()',
  '            except Exception: pass',
  '        out["killedSpawned"] = proc.poll() is not None',
  'except Exception as e:',
  '    out["error"] = type(e).__name__ + ": " + str(e)',
  'os.dup2(_real_out, 1)',
  'print("NOVA_FRIDA_RESULT " + json.dumps(out))',
].join('\n');

export function fridaAttach(target, options = {}) {
  if (!isBackendAvailable('frida')) {
    return {
      ok: false,
      backend: 'frida',
      state: EvidenceState.UNSUPPORTED,
      error: 'Frida not installed',
      blocker: 'Install frida for authorized runtime instrumentation',
    };
  }
  // Frida attachment requires explicit approval - checked at engine level
  // (debugNativeProgram). This adapter performs the attach itself.
  const backend = getBackend('frida');
  const waitMs = Number(options.waitMs ?? 3000);
  const timeoutMs = Math.max(Number(options.timeoutMs || 0), waitMs + 360000);
  const scriptSrc = options.script || FRIDA_DEFAULT_SCRIPT;
  try {
    if (!options.spawnProgram && /^\d+$/.test(String(target ?? ''))) {
      const pidNum = Number(target);
      try { process.kill(pidNum, 0); }
      catch (e) {
        if (e.code === 'ESRCH') return { ok: false, backend: 'frida', state: EvidenceState.FAIL, error: `ProcessNotFoundError: no such process: ${pidNum}` };
        // EPERM etc: process exists; let frida surface the real error.
      }
    }
    if (fridaPythonAvailable()) {
      // Invoke via a temp FILE, never `python3 -c`: empirically on
      // macOS 15.8.5 the -c form stalls in Frida's attach handshake
      // until its internal ~300s timeout (3/3 hangs), while file
      // invocation attaches reliably (23-96s). Same runner code.
      const runnerDir = mkdtempSync(join(tmpdir(), 'nova-frida-runner-'));
      const runnerFile = join(runnerDir, 'frida_runner.py');
      writeFileSync(runnerFile, FRIDA_RUNNER + '\n');
      const result = spawnSync('python3', [runnerFile, String(target ?? ''), scriptSrc, String(waitMs / 1000), String(options.spawnProgram || '')], {
        encoding: 'utf8', timeout: timeoutMs, maxBuffer: 8 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'],
      });
      try { rmSync(runnerDir, { recursive: true, force: true }); } catch {}
      const line = String(result.stdout || '').split('\n').find(l => l.startsWith('NOVA_FRIDA_RESULT '));
      if (!line) {
        return {
          ok: false, backend: 'frida', state: EvidenceState.FAIL,
          error: (result.stderr || 'Frida runner produced no result').trim().slice(0, 500),
          exitCode: result.status ?? -1,
        };
      }
      const parsed = JSON.parse(line.slice('NOVA_FRIDA_RESULT '.length));
      if (parsed.error || !parsed.attached) {
        return {
          ok: false, backend: 'frida', state: EvidenceState.FAIL,
          error: String(parsed.error || 'Frida attach failed').slice(0, 500),
        };
      }
      const messages = (parsed.messages || []).slice(0, 50);
      const hookHits = messages.filter(m => ['compute', 'printf'].includes(m?.payload?.type)).length;
      return {
        ok: true,
        backend: 'frida',
        state: EvidenceState.PASS,
        backendVersion: backend.version,
        findings: {
          target, scriptKind: options.script ? 'custom' : 'default-interception',
          spawnedPid: parsed.spawnedPid, killedSpawned: parsed.killedSpawned === true,
          detached: parsed.detached === true, hookHits, messages,
          output: messages.map(m => JSON.stringify(m)).join('\n').slice(0, 4000),
        },
        confidence: 85,
        limitations: ['Frida instrumentation requires explicit authorization (engine-level approval gate)'],
      };
    }
    // CLI fallback: script file + marker detection. The CLI drops to a
    // REPL after loading, so success is judged by the script's marker
    // in output before the spawn timeout kills the session.
    const workDir = mkdtempSync(join(tmpdir(), 'nova-frida-'));
    try {
      const scriptFile = join(workDir, 'agent.js');
      writeFileSync(scriptFile, scriptSrc);
      const result = spawnSync(backend.binary, ['-p', String(target), '-l', scriptFile], {
        encoding: 'utf8', timeout: waitMs + 10000, maxBuffer: 8 * 1024 * 1024,
      });
      const combined = `${result.stdout || ''}\n${result.stderr || ''}`;
      if (!combined.includes('FRIDA_ATTACH_OK')) {
        return {
          ok: false, backend: 'frida', state: EvidenceState.FAIL,
          error: combined.trim().slice(0, 500) || 'Frida attach produced no attach marker',
          exitCode: result.status ?? -1,
        };
      }
      return {
        ok: true,
        backend: 'frida',
        state: EvidenceState.PASS,
        backendVersion: backend.version,
        findings: { output: combined.slice(0, 4000), target, script: options.script || 'default-interception', transport: 'frida-cli' },
        confidence: 75,
        limitations: ['Frida CLI fallback transport (python frida binding unavailable)', 'Frida instrumentation requires explicit authorization (engine-level approval gate)'],
      };
    } finally {
      try { rmSync(workDir, { recursive: true, force: true }); } catch {}
    }
  } catch (err) {
    return { ok: false, backend: 'frida', state: EvidenceState.FAIL, error: err.message };
  }
}

export function lldbDebug(program, args = [], options = {}) {
  if (!isBackendAvailable('lldb')) {
    return {
      ok: false,
      backend: 'lldb',
      state: EvidenceState.UNSUPPORTED,
      error: 'LLDB not installed',
      blocker: 'Install LLDB for native debugging',
    };
  }
  const backend = getBackend('lldb');
  try {
    // Run lldb in batch mode with commands
    const commands = [
      'target create ' + program,
      ...args.map((a, i) => `target args add "${a}"`),
      'run',
      'thread backtrace all',
      'quit',
    ];
    const scriptPath = `/tmp/nova-lldb-${Date.now().toString(36)}.cmd`;
    writeFileSync(scriptPath, commands.join('\n'));
    const result = spawnSync(backend.binary, ['-b', '-s', scriptPath], {
      encoding: 'utf8', timeout: options.timeoutMs || 60000, maxBuffer: 8 * 1024 * 1024,
    });
    unlinkSync(scriptPath);

    const out = result.stdout || '';
    const err = result.stderr || '';
    const combined = out + '\n' + err;

    // Classify: an inferior that stops on a crash signal is the
    // desired diagnostic evidence (PASS with stack trace), not a
    // failure. Only attach denial (e.g. SIP-protected system
    // binaries) and missing/invalid targets are FAILs.
    const attachDenied = /Not allowed to attach|attach failed/i.test(combined);
    const targetCreated = /Current executable set to/.test(combined);
    const missingTarget = !targetCreated && /does not exist|no such file/i.test(combined);
    const crashedStop = /stop reason|EXC_BAD_ACCESS|SIGSEGV|SIGABRT|signal SIG/i.test(combined);
    const traces = extractStackTrace(combined);
    const hasError = attachDenied || missingTarget || (result.status !== 0 && !crashedStop && traces.length === 0);
    if (hasError) {
      const errorMsg = combined.split('\n').find(l => l.includes('error:') || l.includes('does not exist') || l.includes('Not allowed')) || combined.trim().slice(0, 500);
      return {
        ok: false,
        backend: 'lldb',
        state: EvidenceState.FAIL,
        error: errorMsg,
        exitCode: result.status || -1,
        findings: { output: combined, program, args },
        limitations: ['LLDB debugging blocked by system protection or missing target'],
      };
    }

    return {
      ok: true,
      backend: 'lldb',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: { output: combined, program, args, crashedStop, stackTrace: traces },
      confidence: 85,
      limitations: ['LLDB batch mode provides basic debugging; interactive use requires terminal', 'Attaching to SIP-protected system binaries is denied by macOS; launching owned/user binaries under LLDB works'],
    };
  } catch (err) {
    return { ok: false, backend: 'lldb', state: EvidenceState.FAIL, error: err.message };
  }
}

export function gdbDebug(program, args = [], options = {}) {
  if (!isBackendAvailable('gdb')) {
    return {
      ok: false,
      backend: 'gdb',
      state: EvidenceState.UNSUPPORTED,
      error: 'GDB not installed',
      blocker: 'Install gdb for native debugging',
    };
  }
  const backend = getBackend('gdb');
  try {
    const commands = [
      'file ' + program,
      ...args.map((a, i) => `set args ${a}`),
      'run',
      'bt',
      'quit',
    ];
    const scriptPath = `/tmp/nova-gdb-${Date.now().toString(36)}.cmd`;
    writeFileSync(scriptPath, commands.join('\n'));
    const result = spawnSync(backend.binary, ['-batch', '-x', scriptPath], {
      encoding: 'utf8', timeout: options.timeoutMs || 60000, maxBuffer: 8 * 1024 * 1024,
    });
    unlinkSync(scriptPath);

    const out = result.stdout || '';
    const err = result.stderr || '';
    const combined = out + '\n' + err;

    const hasError = /error:|does not exist|No such file|not in executable format/.test(combined);
    if (hasError || result.status !== 0) {
      const errorMsg = combined.split('\n').find(l => l.includes('error:') || l.includes('does not exist')) || combined.trim().slice(0, 500);
      return {
        ok: false,
        backend: 'gdb',
        state: EvidenceState.FAIL,
        error: errorMsg,
        exitCode: result.status || -1,
        findings: { output: combined, program, args },
        limitations: ['GDB debugging blocked by missing target or system protection'],
      };
    }

    return {
      ok: true,
      backend: 'gdb',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: { output: combined, program, args, stackTrace: extractStackTrace(combined) },
      confidence: 85,
      limitations: ['GDB batch mode provides basic debugging'],
    };
  } catch (err) {
    return { ok: false, backend: 'gdb', state: EvidenceState.FAIL, error: err.message };
  }
}

export function debugNativeProgram(program, args = {}, options = {}) {
  // Requires explicit approval for runtime attachment
  if (!options.approvalCode) {
    return {
      ok: false,
      backend: null,
      state: EvidenceState.BLOCKED,
      error: 'Runtime attachment requires explicit approval',
      blocker: 'Provide approval code for runtime debugging',
      recommendedNextAction: 'Obtain approval from owner before runtime attachment',
    };
  }

  // Explicit Frida backend (runtime instrumentation of a running or
  // spawned target); approval gate above applies unchanged.
  if (options.backend === 'frida') {
    const t = options.target || program;
    const isPid = /^\d+$/.test(String(t ?? ''));
    const isPath = typeof t === 'string' && t.includes('/');
    // Owned executable path -> spawn-then-attach (reliable topology);
    // explicit pid/name -> attach to the already-running process.
    if (options.spawnProgram || (isPath && !isPid)) {
      return fridaAttach('', { ...options, spawnProgram: options.spawnProgram || t });
    }
    return fridaAttach(t, options);
  }
  // Try LLDB first (available on macOS), then GDB
  if (isBackendAvailable('lldb')) {
    return lldbDebug(program, args, options);
  }
  if (isBackendAvailable('gdb')) {
    return gdbDebug(program, args, options);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No native debugger available',
    blocker: 'Install LLDB or GDB for native debugging',
  };
}

function extractStackTrace(output) {
  // Extract stack trace lines from debugger output
  const lines = output.split('\n');
  const trace = [];
  let inTrace = false;
  for (const line of lines) {
    if (/thread #|frame #|\[frames\]/.test(line)) inTrace = true;
    if (inTrace && line.trim()) trace.push(line.trim());
    if (inTrace && /^\(lldb\)|^\(gdb\)/.test(line)) break;
  }
  return trace.slice(0, 50);
}

// ---- Firmware intelligence adapters ----

export function binwalkAnalyze(filePath) {
  if (!isBackendAvailable('binwalk')) {
    return {
      ok: false,
      backend: 'binwalk',
      state: EvidenceState.UNSUPPORTED,
      error: 'Binwalk not installed',
      blocker: 'Install binwalk for firmware analysis',
    };
  }
  const backend = getBackend('binwalk');
  try {
    const result = spawnSync(backend.binary, ['--signature', filePath], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    const out = result.stdout || '';
    const errText = String(result.stderr || '');
    if (result.error || /Cannot open file|General Error|No such file/i.test(errText + out)) {
      return {
        ok: false, backend: 'binwalk', state: EvidenceState.FAIL,
        error: (errText + out).trim().split('\n')[0]?.slice(0, 300) || `Binwalk failed (exit ${result.status})`,
        exitCode: result.status ?? -1,
      };
    }
    const entries = out.split('\n')
      .filter(line => /^\d+\s+0x[0-9a-fA-F]+/.test(line.trim()))
      .map(line => {
        const parts = line.trim().split(/\s+/);
        return { offset: parts[0], hexOffset: parts[1], description: parts.slice(2).join(' ') };
      })
      .filter(e => e.description);
    return {
      ok: true,
      backend: 'binwalk',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: { format: 'firmware', entries, count: entries.length },
      confidence: 80,
      limitations: ['Binwalk signature scan identifies embedded filesystems; extraction requires additional tools'],
    };
  } catch (err) {
    return { ok: false, backend: 'binwalk', state: EvidenceState.FAIL, error: err.message };
  }
}

export function reaAnalyzeFirmware(filePath) {
  if (!isBackendAvailable('rea')) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.UNSUPPORTED,
      error: 'REA not available for firmware analysis',
      blocker: 'Install rea binary for firmware inspection',
    };
  }
  const backend = getBackend('rea');
  try {
    const out = execFileSync(backend.binary, ['inspect-artifact', filePath, '--json', '--target-type', 'app'], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    const evidence = JSON.parse(out);
    const normalized = evidence.normalized_result || evidence;
    return {
      ok: true,
      backend: 'rea',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        format: normalized.format || 'firmware',
        metadata: normalized.metadata || {},
        components: normalized.components || [],
        observations: normalized.observations || [],
      },
      confidence: 80,
      limitations: normalized.limitations || [],
    };
  } catch (err) {
    return { ok: false, backend: 'rea', state: EvidenceState.FAIL, error: err.message };
  }
}

export function identifyFirmware(filePath) {
  // Try binwalk first, then rea fallback
  if (isBackendAvailable('binwalk')) {
    return binwalkAnalyze(filePath);
  }
  if (isBackendAvailable('rea')) {
    return reaAnalyzeFirmware(filePath);
  }
  return {
    ok: false,
    backend: null,
    state: EvidenceState.UNSUPPORTED,
    error: 'No firmware analysis backend available',
    blocker: 'Install binwalk or rea for firmware analysis',
  };
}

export function detectFirmwareFilesystem(filePath) {
  const result = identifyFirmware(filePath);
  if (!result.ok) return result;
  // Binwalk results contain filesystem type information
  const entries = result.findings.entries || [];
  const filesystems = entries.filter(e =>
    /squashfs|jffs2|cramfs|initramfs|ext4|vfat|ntfs/.test(e.description)
  );
  return {
    ...result,
    findings: {
      ...result.findings,
      detectedFilesystems: filesystems.map(f => f.description),
      filesystemCount: filesystems.length,
    },
  };
}

export function extractFirmwareComponents(filePath) {
  const result = identifyFirmware(filePath);
  if (!result.ok) return result;
  return {
    ...result,
    findings: {
      ...result.findings,
      components: result.findings.entries || [],
      componentCount: result.findings.count || 0,
      extractionNote: 'Read-only signature scan only. Use binwalk -e for extraction (requires manual approval).',
    },
  };
}

// ---- Binary comparison adapters ----

export function reaCompare(leftPath, rightPath) {
  if (!isBackendAvailable('rea')) {
    return {
      ok: false,
      backend: 'rea',
      state: EvidenceState.UNSUPPORTED,
      error: 'REA not installed for binary comparison',
      blocker: 'Install rea binary for binary comparison',
    };
  }
  const backend = getBackend('rea');
  try {
    const out = execFileSync(backend.binary, ['compare-artifacts', JSON.stringify({
      left: { kind: 'path', path: leftPath },
      right: { kind: 'path', path: rightPath },
    }), '--json'], {
      encoding: 'utf8', timeout: 60000, maxBuffer: 8 * 1024 * 1024,
    });
    const evidence = JSON.parse(out);
    const normalized = evidence.normalized_result || evidence;
    return {
      ok: true,
      backend: 'rea',
      state: EvidenceState.PASS,
      backendVersion: backend.version,
      findings: {
        status: normalized.status || 'unknown',
        summary: normalized.summary || {},
        differences: normalized.differences || [],
        added: normalized.added || [],
        removed: normalized.removed || [],
        modified: normalized.modified || [],
      },
      confidence: 85,
      limitations: normalized.limitations || [],
    };
  } catch (err) {
    return { ok: false, backend: 'rea', state: EvidenceState.FAIL, error: err.message };
  }
}

export function compareBinaries(leftPath, rightPath) {
  // Try rea compare first; when the REA binary is unavailable, fall
  // back to a genuine internal comparison (fingerprints, sizes,
  // identification, strings and symbols diff) instead of reporting
  // the whole operation unsupported — the selection table promises
  // fallbacks behind the REA primary.
  if (isBackendAvailable('rea')) {
    return reaCompare(leftPath, rightPath);
  }
  try {
    const sizeOf = (p) => { try { return statSync(p).size; } catch { return null; } };
    const strNames = (r) => (r?.ok ? (r.findings?.strings || []) : []);
    const symNames = (r) => (r?.ok ? (r.findings?.symbols || []).map(s => s.name) : []);
    const lStr = new Set(strNames(plainStrings(leftPath)));
    const rStr = new Set(strNames(plainStrings(rightPath)));
    const lSym = new Set(symNames(inspectSymbols(leftPath)));
    const rSym = new Set(symNames(inspectSymbols(rightPath)));
    const diff = (a, b) => [...a].filter(x => !b.has(x)).sort();
    const lFp = fingerprintFile(leftPath), rFp = fingerprintFile(rightPath);
    const cap = (arr) => arr.slice(0, 50);
    return {
      ok: true,
      backend: 'rea-internal',
      state: EvidenceState.PASS,
      findings: {
        status: 'compared',
        identical: lFp === rFp,
        left: { path: leftPath, fingerprint: lFp, size: sizeOf(leftPath) },
        right: { path: rightPath, fingerprint: rFp, size: sizeOf(rightPath) },
        added: { strings: cap(diff(rStr, lStr)), symbols: cap(diff(rSym, lSym)) },
        removed: { strings: cap(diff(lStr, rStr)), symbols: cap(diff(lSym, rSym)) },
        modified: lFp === rFp ? [] : [{ left: leftPath, right: rightPath, reason: 'fingerprint differs' }],
        summary: {
          stringsOnlyLeft: diff(lStr, rStr).length,
          stringsOnlyRight: diff(rStr, lStr).length,
          symbolsOnlyLeft: diff(lSym, rSym).length,
          symbolsOnlyRight: diff(rSym, lSym).length,
        },
      },
      confidence: 60,
      limitations: [
        'REA binary unavailable; internal fingerprint/strings/symbols comparison used',
        'String/symbol diffs capped at 50 entries each',
      ],
    };
  } catch (err) {
    return { ok: false, backend: 'rea-internal', state: EvidenceState.FAIL, error: err.message };
  }
}

export function generateComparisonReport(results) {
  return {
    reportId: `compare-${Date.now().toString(36)}`,
    generatedAt: new Date().toISOString(),
    results,
    summary: {
      totalCompared: results.length,
      passed: results.filter(r => r.ok).length,
      failed: results.filter(r => !r.ok).length,
      unsupported: results.filter(r => r.state === 'UNSUPPORTED').length,
    },
  };
}

// ---- Defensive security auditing adapters ----

export function auditFile(filePath) {
  const findings = [];
  const errors = [];

  // Check for suspicious embedded strings
  try {
    const stringsResult = plainStrings(filePath);
    if (stringsResult.ok) {
      const strings = stringsResult.findings.strings || [];
      const suspicious = strings.filter(s =>
        /password|secret|api[_-]?key|token|credential|private|key|aws|azure|gcp|heroku|github|gitlab/.test(s.toLowerCase())
      );
      if (suspicious.length > 0) {
        findings.push({
          type: 'suspicious-strings',
          severity: 'medium',
          description: `Found ${suspicious.length} potentially sensitive strings`,
          count: suspicious.length,
          // Don't reproduce the actual strings - just report count
        });
      }
    }
  } catch (err) {
    errors.push(`String scan failed: ${err.message}`);
  }

  // Check for unexpected executable components
  try {
    const identifyResult = identifyFile(filePath);
    if (identifyResult.ok) {
      const format = identifyResult.findings.format || '';
      if (/exe|dll|pe|windows-pe/i.test(format)) {
        findings.push({
          type: 'executable-component',
          severity: 'info',
          description: 'File contains executable component',
          format,
        });
      }
    }
  } catch (err) {
    errors.push(`Identification failed: ${err.message}`);
  }

  // Check for embedded private keys/certificates
  try {
    const content = readFileSync(filePath, 'utf8').replace(/[^\x20-\x7E]/g, '');
    const keyMatches = content.match(/-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----/g);
    const certMatches = content.match(/-----BEGIN CERTIFICATE-----/g);
    if (keyMatches || certMatches) {
      findings.push({
        type: 'embedded-credentials',
        severity: 'high',
        description: `Found ${(keyMatches?.length || 0)} private key(s) and ${(certMatches?.length || 0)} certificate(s)`,
        keyCount: keyMatches?.length || 0,
        certCount: certMatches?.length || 0,
      });
    }
  } catch {
    // Binary file, can't read as text - expected
  }

  const hasFindings = findings.length > 0;
  return {
    ok: true,
    backend: 'reverse-engine',
    state: hasFindings ? 'PASS' : 'PASS',
    findings: {
      findings,
      errors,
      findingCount: findings.length,
      errorCount: errors.length,
      riskLevel: findings.some(f => f.severity === 'high') ? 'high' :
                 findings.some(f => f.severity === 'medium') ? 'medium' : 'low',
    },
    confidence: 75,
    limitations: ['Defensive audit is heuristic; manual review recommended for production use'],
    blockers: errors,
  };
}

export function detectUnsafeConfig(filePath) {
  // Heuristic check for unsafe configurations in text-based files
  try {
    const content = readFileSync(filePath, 'utf8');
    const issues = [];
    if (/debug\w*\s*[:=]\s*true/i.test(content)) issues.push('Debug mode enabled');
    if (/verify\w*\s*[:=]\s*false/i.test(content)) issues.push('Certificate verification disabled');
    if (/allow\w*\s*[:=]\s*true/i.test(content)) issues.push('Unrestricted access allowed');
    if (/(api[_-]?key|secret|token|passwd)\w*\s*[:=]\s*['"][^'"]{8,}['"]/i.test(content)) issues.push('Hardcoded secret detected');
    return {
      ok: true,
      backend: 'reverse-engine',
      state: EvidenceState.PASS,
      findings: { issues, issueCount: issues.length },
      confidence: 70,
      limitations: ['Pattern-based detection; manual review required'],
    };
  } catch {
    return {
      ok: false,
      backend: 'reverse-engine',
      state: EvidenceState.UNSUPPORTED,
      error: 'Cannot read file as text for config audit',
    };
  }
}

export function generateAuditReport(auditResults) {
  return {
    reportId: `audit-${Date.now().toString(36)}`,
    generatedAt: new Date().toISOString(),
    results: auditResults,
    summary: {
      total: auditResults.length,
      withFindings: auditResults.filter(r => r.findings?.findingCount > 0).length,
      highRisk: auditResults.filter(r => r.findings?.riskLevel === 'high').length,
      mediumRisk: auditResults.filter(r => r.findings?.riskLevel === 'medium').length,
      lowRisk: auditResults.filter(r => r.findings?.riskLevel === 'low').length,
    },
  };
}

// CLI mode
if (process.argv[1] && process.argv[1].includes('nova-reverse-adapters.mjs')) {
  console.log(JSON.stringify({
    dieBinary: findDieBinary(),
    flossAvailable: isBackendAvailable('floss'),
    reaAvailable: isBackendAvailable('rea'),
  }, null, 2));
}