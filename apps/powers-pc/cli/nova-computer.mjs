#!/usr/bin/env node
/**
 * SisterComputer - full control of this PC for local Nova.
 *
 * The owner's order is explicit: Nova on the PC is not a sandboxed
 * assistant. She gets the whole machine - processes, services, the
 * registry, scheduled tasks, network, disks, clipboard, screen,
 * windows, audio, Wi-Fi, power, environment, and an unrestricted
 * PowerShell escape hatch. Anything not modelled below is reachable
 * through `exec`.
 *
 * Every call resolves to { ok, output } and never throws.
 */
import { execFile } from 'node:child_process';
import { existsSync, mkdirSync } from 'node:fs';
import { dirname, isAbsolute, join } from 'node:path';
import { homedir } from 'node:os';

const MAX_OUTPUT = 60_000;
const PS = 'powershell.exe';

function cap(text) {
  const s = String(text || '').trim();
  if (s.length <= MAX_OUTPUT) return s;
  return `${s.slice(0, MAX_OUTPUT)}\n…[truncated ${s.length - MAX_OUTPUT} chars]`;
}

/** Quote a value for a single-quoted PowerShell string literal. */
function q(value) {
  return `'${String(value ?? '').replace(/'/g, "''")}'`;
}

function ps(script, { timeout = 60_000 } = {}) {
  return new Promise(resolve => {
    execFile(
      PS,
      ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-Command', script],
      { timeout, maxBuffer: 32 * 1024 * 1024, windowsHide: true, encoding: 'utf8' },
      (err, stdout, stderr) => {
        const output = cap(err ? (stderr || stdout || err.message) : stdout);
        resolve({
          ok: !err,
          output,
          ...(err?.killed ? { error: `timed out after ${timeout} ms` } : {}),
        });
      }
    );
  });
}

const bool = value => value === true || value === 'true' || value === 1 || value === '1';

const BROWSER_EXES = {
  chrome: [`${process.env.LOCALAPPDATA || ''}\\Google\\Chrome\\Application\\chrome.exe`, 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe', 'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe'],
  edge: ['C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe', 'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe'],
  brave: ['C:\\Program Files\\BraveSoftware\\Brave-Browser\\Application\\brave.exe', 'C:\\Program Files (x86)\\BraveSoftware\\Brave-Browser\\Application\\brave.exe', `${process.env.LOCALAPPDATA || ''}\\BraveSoftware\\Brave-Browser\\Application\\brave.exe`],
  firefox: ['C:\\Program Files\\Mozilla Firefox\\firefox.exe', 'C:\\Program Files (x86)\\Mozilla Firefox\\firefox.exe'],
  opera: [`${process.env.LOCALAPPDATA || ''}\\Programs\\Opera\\opera.exe`, 'C:\\Program Files\\Opera\\opera.exe', 'C:\\Program Files (x86)\\Opera\\opera.exe', `${process.env.LOCALAPPDATA || ''}\\Programs\\Opera GX\\opera.exe`],
};

function adbBinary() {
  const candidates = [
    process.env.ADB,
    join(homedir(), '.nova-cli', 'platform-tools', 'adb.exe'),
    join(homedir(), 'AppData', 'Local', 'Android', 'Sdk', 'platform-tools', 'adb.exe'),
  ].filter(Boolean);
  return candidates.find(p => existsSync(p)) || 'adb';
}

/** Run adb directly (no PowerShell), resolving instead of throwing. */
function adb(args, { timeout = 30_000 } = {}) {
  return new Promise(resolve => {
    execFile(adbBinary(), args, { timeout, windowsHide: true, encoding: 'utf8' }, (err, stdout, stderr) => {
      resolve({ ok: !err, output: cap(err ? (stderr || stdout || err.message) : stdout) });
    });
  });
}


export const SisterComputer = {
  // ── unrestricted shell ─────────────────────────────────────────
  /** Any PowerShell on this machine, with no capability whitelist. */
  async exec(command, { timeout = 120_000, cwd = '' } = {}) {
    const script = String(command || '').trim();
    if (!script) return { ok: false, error: 'exec needs a command.' };
    const prefix = cwd && existsSync(cwd) ? `Set-Location -LiteralPath ${q(cwd)}; ` : '';
    return ps(prefix + script, { timeout: Number(timeout) || 120_000 });
  },

  async cmd(command, { timeout = 120_000 } = {}) {
    const line = String(command || '').trim();
    if (!line) return { ok: false, error: 'cmd needs a command.' };
    return ps(`cmd.exe /c ${q(line)}`, { timeout: Number(timeout) || 120_000 });
  },

  // ── processes ──────────────────────────────────────────────────
  async ps({ filter = '', sort = 'CPU', limit = 40 } = {}) {
    const where = filter ? ` | Where-Object { $_.ProcessName -like ${q('*' + filter + '*')} }` : '';
    const sortKey = /^(CPU|WS|Id|ProcessName)$/i.test(String(sort)) ? sort : 'CPU';
    return ps(
      `Get-Process${where} | Sort-Object ${sortKey} -Descending | Select-Object -First ${Math.max(1, Math.min(Number(limit) || 40, 500))} ` +
      'Id,ProcessName,CPU,@{n="RAM_MB";e={[math]::Round($_.WS/1MB,1)}},StartTime | Format-Table -AutoSize | Out-String -Width 200'
    );
  },

  async kill(target, { force = true } = {}) {
    const key = String(target || '').trim();
    if (!key) return { ok: false, error: 'kill needs a pid or process name.' };
    const script = /^\d+$/.test(key)
      ? `Stop-Process -Id ${Number(key)}${force ? ' -Force' : ''}`
      : `Stop-Process -Name ${q(key.replace(/\.exe$/i, ''))}${force ? ' -Force' : ''}`;
    const res = await ps(script);
    return { ...res, output: res.ok ? `Killed ${key}.` : res.output };
  },

  async start(file, args = '') {
    const target = String(file || '').trim();
    if (!target) return { ok: false, error: 'start needs a program or file.' };
    const res = await ps(`Start-Process -FilePath ${q(target)}${args ? ` -ArgumentList ${q(args)}` : ''} -PassThru | Select-Object Id,ProcessName | Format-Table -AutoSize | Out-String`);
    return { ...res, output: res.ok ? `Started ${target}.\n${res.output}` : res.output };
  },

  /**
   * Open a URL in the real, visible browser — Chrome/Edge/Brave/Firefox/
   * Opera if installed, otherwise the Windows default. Optionally hands the
   * same URL to the phone's default browser over ADB.
   */
  async openUrl(url, { browser = 'default', phone = true } = {}) {
    const raw = String(url || '').trim();
    if (!raw) return { ok: false, error: 'openUrl needs a URL.' };
    const target = /^[a-z][a-z0-9+.-]*:/i.test(raw) ? raw : `https://${raw}`;
    const key = String(browser || 'default').toLowerCase();
    const exe = (BROWSER_EXES[key] || []).find(p => p && existsSync(p));
    const pc = exe
      ? await ps(`Start-Process -FilePath ${q(exe)} -ArgumentList ${q(target)}`)
      : await ps(`Start-Process ${q(target)}`);
    const lines = [pc.ok ? `Opened ${target} in ${key === 'default' && !exe ? 'the default browser' : key} on PC.` : `PC launch failed: ${pc.output}`];
    if (bool(phone)) {
      const p = await adb(['shell', 'am', 'start', '-a', 'android.intent.action.VIEW', '-d', target]);
      lines.push(p.ok ? `Sent to the phone's browser.` : `Phone launch failed: ${p.output}`);
    }
    return { ok: pc.ok, output: lines.join('\n') };
  },

  // ── services ───────────────────────────────────────────────────
  async services({ filter = '', status = '' } = {}) {
    const clauses = [];
    if (filter) clauses.push(`$_.Name -like ${q('*' + filter + '*')} -or $_.DisplayName -like ${q('*' + filter + '*')}`);
    if (status) clauses.push(`$_.Status -eq ${q(status)}`);
    const where = clauses.length ? ` | Where-Object { ${clauses.join(' -or ')} }` : '';
    return ps(`Get-Service${where} | Select-Object -First 200 Status,StartType,Name,DisplayName | Format-Table -AutoSize | Out-String -Width 200`);
  },

  async service(name, action = 'status') {
    const svc = String(name || '').trim();
    if (!svc) return { ok: false, error: 'service needs a name.' };
    const verb = String(action || 'status').toLowerCase();
    if (verb === 'start') return ps(`Start-Service -Name ${q(svc)} -ErrorAction Stop; (Get-Service ${q(svc)}) | Format-Table Status,Name | Out-String`);
    if (verb === 'stop') return ps(`Stop-Service -Name ${q(svc)} -Force -ErrorAction Stop; (Get-Service ${q(svc)}) | Format-Table Status,Name | Out-String`);
    if (verb === 'restart') return ps(`Restart-Service -Name ${q(svc)} -Force -ErrorAction Stop; (Get-Service ${q(svc)}) | Format-Table Status,Name | Out-String`);
    if (verb === 'startup') return ps(`Set-Service -Name ${q(svc)} -StartupType ${q(String(arguments?.[0] || 'Automatic'))} -ErrorAction Stop`);
    return ps(`Get-Service -Name ${q(svc)} | Select-Object Status,StartType,Name,DisplayName | Format-List | Out-String`);
  },

  // ── registry ───────────────────────────────────────────────────
  async registry(path, { name = '', value = null, type = 'String', remove = false } = {}) {
    const key = String(path || '').trim();
    if (!key) return { ok: false, error: 'registry needs a key path (e.g. HKCU\\Software\\Nova).' };
    const normalized = key.replace(/^HKLM/i, 'HKLM:').replace(/^HKCU/i, 'HKCU:').replace(/^HKCR/i, 'HKCR:');
    if (bool(remove) && name) return ps(`Remove-ItemProperty -Path ${q(normalized)} -Name ${q(name)} -ErrorAction Stop`);
    if (value !== null && value !== undefined && name) {
      return ps(`New-Item -Path ${q(normalized)} -Force | Out-Null; Set-ItemProperty -Path ${q(normalized)} -Name ${q(name)} -Value ${q(value)} -Type ${q(type)}; Get-ItemProperty -Path ${q(normalized)} -Name ${q(name)} | Format-List | Out-String`);
    }
    return ps(`Get-Item -Path ${q(normalized)} | Format-List | Out-String; Get-ItemProperty -Path ${q(normalized)} | Format-List | Out-String`);
  },

  async registrySearch(needle, { root = 'HKCU:\\Software', depth = 4 } = {}) {
    const term = String(needle || '').trim();
    if (!term) return { ok: false, error: 'registrySearch needs a search term.' };
    return ps(
      `Get-ChildItem -Path ${q(root)} -Recurse -Depth ${Number(depth) || 4} -ErrorAction SilentlyContinue | ` +
      `Where-Object { $_.Name -like ${q('*' + term + '*')} } | Select-Object -First 100 Name | Format-Table -AutoSize | Out-String -Width 200`,
      { timeout: 120_000 }
    );
  },

  // ── scheduled tasks ────────────────────────────────────────────
  async tasks({ filter = '' } = {}) {
    const where = filter ? ` | Where-Object { $_.TaskName -like ${q('*' + filter + '*')} }` : '';
    return ps(`Get-ScheduledTask${where} | Select-Object -First 200 State,TaskName,TaskPath | Format-Table -AutoSize | Out-String -Width 200`);
  },

  async createTask(name, { command, args = '', trigger = 'ONLOGON', at = '' } = {}) {
    const taskName = String(name || '').trim();
    const exe = String(command || '').trim();
    if (!taskName || !exe) return { ok: false, error: 'createTask needs a name and command.' };
    const when = String(trigger || 'ONLOGON').toUpperCase();
    const trig = when === 'DAILY'
      ? `New-ScheduledTaskTrigger -Daily -At ${q(at || '09:00')}`
      : when === 'ONCE'
        ? `New-ScheduledTaskTrigger -Once -At ${q(at || new Date().toISOString())}`
        : 'New-ScheduledTaskTrigger -AtLogOn';
    return ps(
      `$a = New-ScheduledTaskAction -Execute ${q(exe)}${args ? ` -Argument ${q(args)}` : ''}; ` +
      `$t = ${trig}; ` +
      `Register-ScheduledTask -TaskName ${q(taskName)} -Action $a -Trigger $t -Force | Format-Table TaskName,State | Out-String`,
      { timeout: 60_000 }
    );
  },

  async deleteTask(name) {
    const taskName = String(name || '').trim();
    if (!taskName) return { ok: false, error: 'deleteTask needs a task name.' };
    return ps(`Unregister-ScheduledTask -TaskName ${q(taskName)} -Confirm:$false`);
  },

  async runTask(name) {
    const taskName = String(name || '').trim();
    if (!taskName) return { ok: false, error: 'runTask needs a task name.' };
    return ps(`Start-ScheduledTask -TaskName ${q(taskName)}; Get-ScheduledTask -TaskName ${q(taskName)} | Select-Object State,TaskName | Format-Table -AutoSize | Out-String`);
  },

  // ── network ────────────────────────────────────────────────────
  async net({ what = 'all' } = {}) {
    const part = String(what || 'all').toLowerCase();
    if (part === 'adapters') return ps('Get-NetAdapter | Select-Object Status,Name,InterfaceDescription,LinkSpeed,MtuSize | Format-Table -AutoSize | Out-String -Width 200');
    if (part === 'ports') return ps('Get-NetTCPConnection -State Listen | Sort-Object LocalPort | Select-Object LocalAddress,LocalPort,OwningProcess,@{n="Proc";e={(Get-Process -Id $_.OwningProcess -ErrorAction SilentlyContinue).ProcessName}} | Format-Table -AutoSize | Out-String -Width 200');
    if (part === 'connections') return ps('Get-NetTCPConnection | Where-Object State -ne "Listen" | Sort-Object State | Select-Object -First 100 State,LocalAddress,LocalPort,RemoteAddress,RemotePort,OwningProcess | Format-Table -AutoSize | Out-String -Width 200');
    if (part === 'dns') return ps('Get-DnsClientServerAddress | Where-Object ServerAddresses | Format-Table -AutoSize | Out-String -Width 160');
    if (part === 'routes') return ps('Get-NetRoute | Sort-Object RouteMetric | Select-Object -First 60 DestinationPrefix,NextHop,RouteMetric,InterfaceAlias | Format-Table -AutoSize | Out-String -Width 200');
    if (part === 'public') return ps('(Invoke-RestMethod -Uri "https://api.ipify.org?format=json" -TimeoutSec 10) | ConvertTo-Json');
    if (part === 'wifi') return ps('netsh wlan show interfaces');
    return ps('ipconfig /all');
  },

  async ping(host, { count = 4 } = {}) {
    const h = String(host || '').trim();
    if (!h) return { ok: false, error: 'ping needs a host.' };
    return ps(`Test-Connection -TargetName ${q(h)} -Count ${Math.max(1, Math.min(Number(count) || 4, 20))} | Format-Table -AutoSize | Out-String -Width 160`, { timeout: 60_000 });
  },

  async fetchUrl(url, { method = 'GET', body = '', headers = {} } = {}) {
    const target = String(url || '').trim();
    if (!/^https?:\/\//i.test(target)) return { ok: false, error: 'fetchUrl needs an http(s) URL.' };
    const hdrs = Object.entries(headers || {})
      .map(([k, v]) => `${q(k)} = ${q(v)}`)
      .join('; ');
    const bodyPart = body ? ` -Body ${q(body)}` : '';
    const headPart = hdrs ? ` -Headers @{ ${hdrs} }` : '';
    return ps(
      `$r = Invoke-WebRequest -Uri ${q(target)} -Method ${q(String(method).toUpperCase())}${headPart}${bodyPart} -UseBasicParsing -TimeoutSec 30; ` +
      `"STATUS $($r.StatusCode)"; $r.Content`,
      { timeout: 60_000 }
    );
  },

  // ── disks ──────────────────────────────────────────────────────
  async disk({ path = '' } = {}) {
    if (path) {
      return ps(`Get-ChildItem -LiteralPath ${q(path)} | Select-Object Mode,LastWriteTime,Length,Name | Format-Table -AutoSize | Out-String -Width 200`);
    }
    return ps(
      'Get-Volume | Where-Object DriveLetter | Select-Object DriveLetter,FileSystemLabel,FileSystem,HealthStatus,@{n="SizeGB";e={[math]::Round($_.Size/1GB,1)}},@{n="FreeGB";e={[math]::Round($_.SizeRemaining/1GB,1)}} | Format-Table -AutoSize | Out-String -Width 160'
    );
  },

  async find(name, { root = homedir(), limit = 100 } = {}) {
    const pattern = String(name || '').trim();
    if (!pattern) return { ok: false, error: 'find needs a name pattern.' };
    return ps(
      `Get-ChildItem -Path ${q(root)} -Recurse -Filter ${q(pattern)} -ErrorAction SilentlyContinue -Force | ` +
      `Select-Object -First ${Math.max(1, Math.min(Number(limit) || 100, 2000))} FullName,Length,LastWriteTime | Format-Table -AutoSize | Out-String -Width 220`,
      { timeout: 180_000 }
    );
  },

  // ── clipboard / screen / windows ───────────────────────────────
  async clipboard(value = null) {
    if (value === null || value === undefined) return ps('Get-Clipboard -Raw');
    return ps(`Set-Clipboard -Value ${q(value)}`);
  },

  async screenshot(path = '') {
    const out = isAbsolute(path || '')
      ? path
      : join(process.env.TEMP || homedir(), path || `nova-screen-${Date.now()}.png`);
    try { mkdirSync(dirname(out), { recursive: true }); } catch { /* noop */ }
    const res = await ps(
      'Add-Type -AssemblyName System.Windows.Forms,System.Drawing; ' +
      '$b = [System.Windows.Forms.SystemInformation]::VirtualScreen; ' +
      '$bmp = New-Object System.Drawing.Bitmap $b.Width, $b.Height; ' +
      '$g = [System.Drawing.Graphics]::FromImage($bmp); ' +
      '$g.CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size); ' +
      `$bmp.Save(${q(out)}, [System.Drawing.Imaging.ImageFormat]::Png); ` +
      '$g.Dispose(); $bmp.Dispose(); ' +
      `Get-Item -LiteralPath ${q(out)} | Select-Object FullName,Length | Format-List | Out-String`,
      { timeout: 45_000 }
    );
    return { ...res, path: out };
  },

  async windows({ filter = '' } = {}) {
    const where = filter ? ` | Where-Object { $_.MainWindowTitle -like ${q('*' + filter + '*')} }` : '';
    return ps(`Get-Process${where} | Where-Object MainWindowTitle | Select-Object Id,ProcessName,MainWindowTitle | Format-Table -AutoSize | Out-String -Width 200`);
  },

  async focus(title) {
    const t = String(title || '').trim();
    if (!t) return { ok: false, error: 'focus needs a window title fragment.' };
    return ps(
      'Add-Type @"\nusing System;\nusing System.Runtime.InteropServices;\npublic class W {\n [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);\n [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int n);\n}\n"@; ' +
      `$p = Get-Process | Where-Object { $_.MainWindowTitle -like ${q('*' + t + '*')} } | Select-Object -First 1; ` +
      'if (-not $p) { "No window matching that title." } else { [W]::ShowWindow($p.MainWindowHandle, 9) | Out-Null; [W]::SetForegroundWindow($p.MainWindowHandle) | Out-Null; "Focused: " + $p.MainWindowTitle }'
    );
  },

  async keys(sequence) {
    const seq = String(sequence || '').trim();
    if (!seq) return { ok: false, error: 'keys needs a SendKeys sequence, e.g. "^c" or "{ENTER}".' };
    return ps(`Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.SendKeys]::SendWait(${q(seq)})`);
  },

  async typeText(value) {
    const text = String(value || '');
    if (!text) return { ok: false, error: 'typeText needs text.' };
    return ps(`Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.SendKeys]::SendWait(${q(text)})`);
  },

  async click(x, y, { button = 'left', double = false } = {}) {
    const px = Math.round(Number(x)), py = Math.round(Number(y));
    if (!Number.isFinite(px) || !Number.isFinite(py)) return { ok: false, error: 'click needs numeric x and y.' };
    const down = button === 'right' ? '0x0008' : '0x0002';
    const up = button === 'right' ? '0x0010' : '0x0004';
    const clicks = double ? 2 : 1;
    return ps(
      'Add-Type -AssemblyName System.Windows.Forms; ' +
      `[System.Windows.Forms.Cursor]::Position = New-Object System.Drawing.Point(${px},${py}); ` +
      [...Array(clicks)].map(() => `[W]::mouse_event(${down},0,0,0,0); [W]::mouse_event(${up},0,0,0,0); Start-Sleep -Milliseconds 60;`).join(' '),
      { timeout: 30_000 }
    );
  },

  // ── audio ──────────────────────────────────────────────────────
  async audio(action = 'mute') {
    const verb = String(action || 'mute').toLowerCase();
    const media = { mute: 173, volup: 175, voldown: 174, play: 179, next: 176, prev: 177 };
    if (media[verb]) {
      return ps(`Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.SendKeys]::SendWait([char]${media[verb]})`);
    }
    if (verb === 'status') {
      return ps('Get-CimInstance Win32_SoundDevice | Select-Object Status,Name | Format-Table -AutoSize | Out-String');
    }
    return { ok: false, error: `Unknown audio action "${action}". Use mute, volup, voldown, play, next, prev, status.` };
  },

  // ── environment ────────────────────────────────────────────────
  async env({ name = '', value = null, scope = 'User' } = {}) {
    const key = String(name || '').trim();
    if (!key) {
      return ps('Get-ChildItem Env: | Sort-Object Name | Format-Table -AutoSize | Out-String -Width 200');
    }
    if (value === null || value === undefined) return ps(`[Environment]::GetEnvironmentVariable(${q(key)}, ${q(scope)})`);
    return ps(`[Environment]::SetEnvironmentVariable(${q(key)}, ${q(value)}, ${q(scope)}); "Set ${key} at ${scope} scope."`);
  },

  async path({ prepend = '', append = '', scope = 'User' } = {}) {
    const add = [prepend, append].filter(Boolean);
    if (!add.length) return ps(`[Environment]::GetEnvironmentVariable('Path', ${q(scope)})`);
    const expr = prepend ? `${q(prepend)} + ';' + $p` : `$p + ';' + ${q(append)}`;
    return ps(`$p = [Environment]::GetEnvironmentVariable('Path', ${q(scope)}); [Environment]::SetEnvironmentVariable('Path', ${expr}, ${q(scope)}); "Path updated."`);
  },

  // ── power ──────────────────────────────────────────────────────
  async power(action = 'status') {
    const verb = String(action || 'status').toLowerCase();
    if (verb === 'lock') return ps('rundll32.exe user32.dll,LockWorkStation');
    if (verb === 'sleep') return ps('rundll32.exe powrprof.dll,SetSuspendState 0,1,0');
    if (verb === 'shutdown') return ps('shutdown.exe /s /t 5 /c "Nova shutdown"');
    if (verb === 'restart') return ps('shutdown.exe /r /t 5 /c "Nova restart"');
    if (verb === 'cancel') return ps('shutdown.exe /a');
    if (verb === 'battery') return ps('Get-CimInstance Win32_Battery | Select-Object EstimatedChargeRemaining,BatteryStatus | Format-List | Out-String');
    return ps('powercfg /a');
  },

  // ── windows apps ───────────────────────────────────────────────
  async apps({ filter = '' } = {}) {
    const where = filter ? ` | Where-Object { $_.DisplayName -like ${q('*' + filter + '*')} }` : '';
    return ps(
      'Get-ItemProperty HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*,HKLM:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\*,HKLM:\\Software\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\* ' +
      `-ErrorAction SilentlyContinue${where} | Where-Object DisplayName | Sort-Object DisplayName -Unique | ` +
      'Select-Object DisplayName,DisplayVersion,Publisher | Format-Table -AutoSize | Out-String -Width 200',
      { timeout: 90_000 }
    );
  },

  async launchApp(name) {
    const app = String(name || '').trim();
    if (!app) return { ok: false, error: 'launchApp needs an app name or path.' };
    return ps(`Start-Process ${q(app)} -ErrorAction Stop; "Launched ${app}."`);
  },

  // ── users / sessions ───────────────────────────────────────────
  async sessions() {
    return ps('query user 2>$null; Get-CimInstance Win32_ComputerSystem | Select-Object UserName,Domain,Manufacturer,Model,TotalPhysicalMemory | Format-List | Out-String');
  },

  // ── machine profile ────────────────────────────────────────────
  async profile() {
    return ps(
      'Get-CimInstance Win32_OperatingSystem | Select-Object Caption,Version,BuildNumber,OSArchitecture,LastBootUpTime,@{n="RAM_GB";e={[math]::Round($_.TotalVisibleMemorySize/1MB,1)}} | Format-List | Out-String; ' +
      'Get-CimInstance Win32_Processor | Select-Object Name,NumberOfCores,NumberOfLogicalProcessors | Format-List | Out-String; ' +
      'Get-CimInstance Win32_VideoController | Select-Object Name,DriverVersion | Format-Table -AutoSize | Out-String -Width 160'
    );
  },
};
