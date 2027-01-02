import fs from 'node:fs';
import path from 'node:path';
import { createHash, X509Certificate } from 'node:crypto';
import { spawn, spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { homedir } from 'node:os';
import { getWorkshopSigningEnvironment } from './nova-lineage-forge.mjs';
import { detectPhoneFailures, selectRepairPlan, runApprovedRepairFlow, verifyApkArtifact } from './nova-phone-repair.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const SOURCE = process.env.NOVA_PHONE_SOURCE
  ? path.resolve(process.env.NOVA_PHONE_SOURCE)
  : (fs.existsSync(path.join(ROOT, 'NovaPhoneSource', 'build.sh')) ? path.join(ROOT, 'NovaPhoneSource') : path.join(ROOT, 'nova'));
const WORKSHOP = process.env.NOVA_WORKSHOP_DIR ? path.resolve(process.env.NOVA_WORKSHOP_DIR) : path.join(ROOT, 'workshop');
const APK = path.join(SOURCE, 'build', 'Nova-parity-dev.apk');
const KEYSTORE = path.join(WORKSHOP, 'nova-release.jks');
const CERTIFICATE = path.join(WORKSHOP, 'nova-cert.x509.pem');
const IS_WIN = process.platform === 'win32';
const SDK = process.env.ANDROID_SDK_ROOT ||
  process.env.ANDROID_HOME ||
  (IS_WIN ? 'C:\\Users\\Watson\\Documents\\Codex\\2026-11-15\\new-chat\\.android-toolchain\\sdk' : path.join(homedir(), 'Library', 'Android', 'sdk'));
const ADB = path.join(SDK, 'platform-tools', IS_WIN ? 'adb.exe' : 'adb');
const BASH_CANDIDATES = [
  process.env.NOVA_GIT_BASH,
  ...(IS_WIN ? ['C:\\Program Files\\Git\\bin\\bash.exe', 'C:\\Program Files\\Git\\usr\\bin\\bash.exe'] : ['/bin/bash', '/usr/local/bin/bash', '/opt/homebrew/bin/bash'])
].filter(Boolean);

function toolchainPath() {
  if (process.env.NOVA_TOOLCHAIN) return path.resolve(process.env.NOVA_TOOLCHAIN);
  const workshopToolchain = path.join(WORKSHOP, 'toolchain');
  if (fs.existsSync(workshopToolchain)) return workshopToolchain;
  const workspaceToolchain = path.join(homedir(), 'workspace', 'nova-apk', 'toolchain');
  return fs.existsSync(workspaceToolchain) ? workspaceToolchain : workshopToolchain;
}

function bashPath(value) {
  if (process.platform !== 'win32') return value;
  const resolved = path.resolve(value).replace(/\\/g, '/');
  const drive = resolved.match(/^([A-Za-z]):(.*)$/);
  return drive ? `/${drive[1].toLowerCase()}${drive[2]}` : resolved;
}

function buildBlockers(toolchain = toolchainPath()) {
  const expected = [
    'jdk17/bin/java',
    'jdk17/bin/javac',
    'kotlin-2.4.21/lib/kotlin-compiler.jar',
    'platform-extract/android-35/android.jar',
    'build-tools-extract/android-14/aapt2',
    'build-tools-extract/android-14/apksigner',
    'build-tools-35/android-15/zipalign',
    'build-tools-35/android-15/apksigner',
    'build-tools-35/android-15/lib/d8.jar'
  ];
  return expected
    .map(relative => path.join(toolchain, relative))
    .filter(file => !fs.existsSync(file));
}

function runProcess(command, args, options = {}) {
  return new Promise(resolve => {
    let stdout = '';
    let stderr = '';
    let settled = false;
    const child = spawn(command, args, {
      windowsHide: true,
      ...options
    });
    const finish = result => {
      if (settled) return;
      settled = true;
      resolve(result);
    };
    child.stdout?.on('data', chunk => { stdout += chunk.toString(); });
    child.stderr?.on('data', chunk => { stderr += chunk.toString(); });
    child.once('error', error => finish({ ok: false, code: null, stdout, stderr, error: error.message }));
    child.once('close', code => finish({ ok: code === 0, code, stdout, stderr }));
  });
}

function tail(text, limit = 18000) {
  return text.length <= limit ? text : text.slice(-limit);
}

async function connectedDevices() {
  if (!fs.existsSync(ADB)) return { ok: false, error: `ADB was not found at ${ADB}.` };
  const result = await runProcess(ADB, ['devices']);
  if (!result.ok) return { ok: false, error: tail(result.stderr || result.stdout || result.error || 'ADB failed.') };
  const devices = result.stdout.split(/\r?\n/)
    .slice(1)
    .map(line => line.trim().split(/\s+/))
    .filter(parts => parts.length >= 2 && parts[1] === 'device')
    .map(parts => parts[0]);
  return { ok: true, devices };
}

async function status() {
  const toolchain = toolchainPath();
  const devices = await connectedDevices();
  return {
    ok: true,
    sourceReady: fs.existsSync(path.join(SOURCE, 'build.sh')),
    sourceRoot: SOURCE,
    workshopKeyPresent: fs.existsSync(KEYSTORE),
    workshopCertificatePresent: fs.existsSync(CERTIFICATE),
    toolchainRoot: toolchain,
    missingToolchainFiles: buildBlockers(toolchain),
    adb: devices,
    signedApkPresent: fs.existsSync(APK),
    signedApk: APK
  };
}

// Pass only the local build toolchain and signing inputs to build.sh.
export function phoneBuildEnvironment(source = process.env) {
  const allowed = new Set([
    'PATH', 'HOME', 'USER', 'LOGNAME', 'SHELL', 'TMPDIR', 'TEMP', 'TMP', 'LANG', 'LC_ALL',
    'SYSTEMROOT', 'WINDIR', 'COMSPEC', 'PATHEXT', 'USERPROFILE', 'LOCALAPPDATA', 'APPDATA',
    'JAVA_HOME', 'ANDROID_HOME', 'ANDROID_SDK_ROOT', 'ANDROID_NDK_HOME', 'ANDROID_USER_HOME',
    'GRADLE_USER_HOME', 'KOTLIN_HOME', 'SDKROOT', 'DEVELOPER_DIR', 'NOVA_TOOLCHAIN',
    'NOVA_R8_JAR', 'NOVA_GRADLE_KIT', 'NOVA_KEYSTORE', 'NOVA_KEY_ALIAS', 'NOVA_KEY_PASS', 'NOVA_KS_PASS'
  ]);
  return Object.fromEntries(Object.entries(source).filter(([name]) => allowed.has(name.toUpperCase())));
}

async function build() {
  const script = path.join(SOURCE, 'build.sh');
  const toolchain = toolchainPath();
  const bash = BASH_CANDIDATES.find(candidate => fs.existsSync(candidate));
  const blockers = buildBlockers(toolchain);
  const missing = [];
  if (!fs.existsSync(script)) missing.push(`Phone source build script is missing: ${script}`);
  if (!bash) missing.push('bash is missing; install Git for Windows or set NOVA_GIT_BASH (macOS: /bin/bash expected).');
  if (!fs.existsSync(KEYSTORE)) missing.push(`PC workshop keystore is missing: ${KEYSTORE}`);
  if (blockers.length) missing.push(`The compatible Android build toolchain is incomplete (${blockers.map(file => path.relative(toolchain, file)).join(', ')}).`);
  if (missing.length) return { ok: false, error: missing.join(' ') };

  let signing;
  try {
    signing = getWorkshopSigningEnvironment();
  } catch (error) {
    return { ok: false, error: error.message };
  }
  const env = phoneBuildEnvironment({
    ...process.env,
    ...signing,
    NOVA_TOOLCHAIN: bashPath(toolchain),
    NOVA_KEYSTORE: bashPath(KEYSTORE),
  });
  const result = await runProcess(bash, [bashPath(script)], { cwd: SOURCE, env });
  const output = tail(`${result.stdout}${result.stderr}`);
  const safeOutput = Object.values(signing).filter(value => typeof value === "string")
    .filter(Boolean)
    .reduce((text, secret) => text.replaceAll(secret, '[redacted]'), output);
  if (!result.ok) {
    return {
      ok: false,
      error: `NovaPhoneSource build failed${result.code === null ? '' : ` (exit ${result.code})`}${result.error ? `: ${result.error}` : '.'}`,
      output: safeOutput
    };
  }
  if (!fs.existsSync(APK)) return { ok: false, error: 'The build reported success but the signed APK is missing.', output: safeOutput };
  const digest = createHash('sha256').update(fs.readFileSync(APK)).digest('hex');
  return {
    ok: true,
    apk: APK,
    sha256: digest,
    sizeBytes: fs.statSync(APK).size,
    output: safeOutput
  };
}

async function verify() {
  if (!fs.existsSync(APK)) return { ok: false, error: `Signed APK is missing: ${APK}` };
  if (!fs.existsSync(CERTIFICATE)) return { ok: false, error: `Expected PC workshop certificate is missing: ${CERTIFICATE}` };

  const toolchain = toolchainPath();
  const bash = BASH_CANDIDATES.find(candidate => fs.existsSync(candidate));
  const signer = path.join(toolchain, 'build-tools-35', 'android-15', 'apksigner');
  if (!bash || !fs.existsSync(signer)) return { ok: false, error: 'The PC workshop signing verifier is not available.' };

  const result = await runProcess(
    bash,
    ['-c', 'exec "$1" verify --verbose --print-certs "$2"', 'nova-workshop', bashPath(signer), bashPath(APK)]
  );
  const output = `${result.stdout}${result.stderr}`;
  if (!result.ok) return { ok: false, error: 'APK signature verification failed.', output: tail(output) };

  let expected;
  try {
    const certificate = new X509Certificate(fs.readFileSync(CERTIFICATE));
    expected = createHash('sha256').update(certificate.raw).digest('hex');
  } catch (error) {
    return { ok: false, error: `The PC workshop certificate could not be read: ${error.message}` };
  }
  const match = output.match(/Signer #1 certificate SHA-256 digest:\s*([0-9a-f:]+)/i);
  const actual = match?.[1]?.replaceAll(':', '').toLowerCase();
  if (!actual || actual !== expected) {
    return { ok: false, error: 'The APK is validly signed but its certificate does not match the PC workshop certificate.' };
  }
  const buildToolsRoot = path.join(SDK, 'build-tools');
  let buildTools = [];
  try {
    buildTools = fs.readdirSync(buildToolsRoot)
      .map(version => path.join(buildToolsRoot, version))
      .filter(directory => fs.statSync(directory).isDirectory())
      .sort((a, b) => path.basename(b).localeCompare(path.basename(a), undefined, { numeric: true }));
  } catch (error) {
    return { ok: false, error: `Android SDK build-tools could not be read: ${error.message}` };
  }
  const aapt = buildTools
    .map(directory => path.join(directory, IS_WIN ? 'aapt.exe' : 'aapt'))
    .find(file => fs.existsSync(file));
  if (!aapt) return { ok: false, error: `Android SDK aapt was not found under ${buildToolsRoot}.` };
  const packageResult = await runProcess(aapt, ['dump', 'badging', APK]);
  if (!packageResult.ok) {
    return { ok: false, error: `APK package verification failed: ${tail(packageResult.stderr || packageResult.stdout || packageResult.error || 'aapt failed.')}` };
  }
  if (!/^package: name='com\.nova\.agent'/m.test(packageResult.stdout)) {
    return { ok: false, error: 'The signed APK is not the Nova phone app package (com.nova.agent).' };
  }
  return {
    ok: true,
    apk: APK,
    sha256: createHash('sha256').update(fs.readFileSync(APK)).digest('hex'),
    signerSha256: actual
  };
}

async function install(deviceSerial = '') {
  const verified = await verify();
  if (!verified.ok) return verified;
  const deviceResult = await connectedDevices();
  if (!deviceResult.ok) return deviceResult;
  const devices = deviceResult.devices;
  const serial = deviceSerial || (devices.length === 1 ? devices[0] : '');
  if (!serial) {
    return {
      ok: false,
      error: devices.length
        ? `More than one ADB device is connected; specify one of: ${devices.join(', ')}.`
        : 'No authorized Android device is connected over ADB.'
    };
  }
  if (!devices.includes(serial)) return { ok: false, error: `ADB device ${serial} is not connected and authorized.` };

  const result = await runProcess(ADB, ['-s', serial, 'install', '-r', APK]);
  if (!result.ok) {
    return { ok: false, error: `ADB install failed: ${tail(result.stderr || result.stdout || result.error || 'unknown error')}` };
  }
  return { ok: true, device: serial, apk: APK, output: result.stdout.trim() };
}


function expectedSignerFromKeystore(signing) {
  if (!signing?.NOVA_KEYSTORE || !signing?.NOVA_KEY_ALIAS) return null;
  const toolchain = toolchainPath();
  const keytool = path.join(toolchain, 'jdk17', 'bin', IS_WIN ? 'keytool.exe' : 'keytool');
  const r = spawnSync(keytool, ['-exportcert', '-rfc', '-keystore', signing.NOVA_KEYSTORE, '-alias', signing.NOVA_KEY_ALIAS, '-storepass', signing.NOVA_KS_PASS], { encoding: 'utf8', timeout: 60000 });
  if (r.status !== 0) return null;
  const m = String(r.stdout || '').match(/-----BEGIN CERTIFICATE-----([\s\S]*?)-----END CERTIFICATE-----/);
  if (!m) return null;
  return createHash('sha256').update(Buffer.from(m[1].replace(/\s+/g, ''), 'base64')).digest('hex').toLowerCase();
}

async function repairPlan({ includeTests = false } = {}) {
  const st = await status();
  const tests = includeTests
    ? await runProcess('python3', ['tests/test_phone_terminal_history_contract.py'], { cwd: SOURCE, env: { PATH: process.env.PATH, HOME: process.env.HOME } })
    : null;
  const failureContext = {
    workshopStatus: st,
    testResult: tests ? { ok: tests.ok, error: tests.ok ? null : 'Phone contract tests failed or missing' } : null,
  };
  const detected = detectPhoneFailures(failureContext);
  const plan = selectRepairPlan(detected);
  return { ok: true, detected, plan, workshopStatus: st, testResult: failureContext.testResult };
}

async function runRepairFlow(opts = {}) {
  const { approved = false, dryRun = false, deviceSerial = '' } = opts;
  return await runApprovedRepairFlow({
    approved,
    dryRun,
    failureContext: { workshopStatus: await status() },
    detect: detectPhoneFailures,
    select: selectRepairPlan,
    snapshot: async () => {
      const st = await status();
      const backup = APK + '.pre-repair-' + Date.now();
      if (fs.existsSync(APK)) fs.copyFileSync(APK, backup);
      return { ok: true, backup: fs.existsSync(backup) ? backup : null, workshopStatus: st };
    },
    apply: async () => ({ ok: true, note: 'No automatic source mutation performed by workshop; apply the smallest source fix before calling repair flow.' }),
    runRelevantTests: async () => {
      const t = await runProcess('python3', ['tests/test_phone_terminal_history_contract.py'], { cwd: SOURCE, env: { PATH: process.env.PATH, HOME: process.env.HOME } });
      return { ok: t.ok, error: t.ok ? null : 'Phone contract tests failed or missing' };
    },
    runFullBuild: async () => {
      const b = await build();
      return { ok: !!b?.ok, ...b, error: b?.ok ? null : (b?.error || 'Build failed') };
    },
    verifyBuild: async ({ build: b }) => {
      const signing = getWorkshopSigningEnvironment();
      const expectedSignerSha256 = expectedSignerFromKeystore(signing);
      const toolchain = toolchainPath();
      const signer = path.join(toolchain, 'build-tools-35', 'android-15', 'apksigner');
      const aapt = path.join(toolchain, 'build-tools-35', 'android-15', 'aapt');
      const v = await runProcess(signer, ['verify', '--print-certs', APK]);
      const m = `${v.stdout}${v.stderr}`.match(/Signer #1 certificate SHA-256 digest:\s*([0-9a-f:]+)/i);
      const signerSha256 = m?.[1]?.replaceAll(':', '').toLowerCase() || '';
      const bad = await runProcess(aapt, ['dump', 'badging', APK]);
      const artifact = verifyApkArtifact({
        apkPath: APK,
        certPath: CERTIFICATE,
        expectedSignerSha256,
        expectedPackage: 'com.nova.agent',
        badgingText: bad.ok ? bad.stdout : '',
        signerSha256
      });
      const ok = !!v.ok && artifact.ok && (!b?.sha256 || artifact.sha256 === b.sha256);
      return { ok, verify: v, artifact, error: ok ? null : ([v.ok ? '' : 'apksigner verify failed', ...artifact.problems].filter(Boolean).join('; ') || 'Verification failed') };
    },
    rollback: async ({ snapshot }) => {
      try {
        if (snapshot?.backup && fs.existsSync(snapshot.backup)) {
          fs.copyFileSync(snapshot.backup, APK);
          return { ok: true, restored: snapshot.backup };
        }
        return { ok: true, restored: null, note: 'No APK backup to restore.' };
      } catch (e) {
        return { ok: false, error: e.message };
      }
    },
  });
}

export const SisterPhoneWorkshop = {
  status,
  build,
  verify,
  install,
  repairPlan,
  runRepairFlow
};
