import { existsSync } from 'node:fs';
import { homedir } from 'node:os';
import { delimiter, join } from 'node:path';

export function resolveAdb() {
  const explicit = process.env.NOVA_ADB || process.env.ADB_PATH || process.env.ADB;
  if (explicit) return explicit;
  const exe = process.platform === 'win32' ? 'adb.exe' : 'adb';
  const home = homedir();
  const candidates = [
    ...[process.env.ANDROID_SDK_ROOT, process.env.ANDROID_HOME].filter(Boolean).map(p => join(p, 'platform-tools', exe)),
    join(home, 'Library', 'Android', 'sdk', 'platform-tools', exe),
    join(home, 'Android', 'Sdk', 'platform-tools', exe),
    join(home, 'AppData', 'Local', 'Android', 'Sdk', 'platform-tools', exe),
    join(home, '.nova-cli', 'platform-tools', exe),
    join(home, 'platform-tools', exe),
    ...String(process.env.PATH || '').split(delimiter).filter(Boolean).map(p => join(p, exe))
  ];
  return candidates.find(p => existsSync(p)) || exe;
}
