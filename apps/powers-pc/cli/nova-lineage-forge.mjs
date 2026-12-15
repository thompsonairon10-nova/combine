import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const WORKSHOP_DIR = process.env.NOVA_WORKSHOP_DIR
  ? path.resolve(process.env.NOVA_WORKSHOP_DIR)
  : path.join(ROOT, 'workshop');
const KEYSTORE = path.join(WORKSHOP_DIR, 'nova-release.jks');
const ALIAS = process.env.NOVA_KEY_ALIAS || 'nova';

// Signing passwords come ONLY from the build environment
// (NOVA_KS_PASS / NOVA_KEY_PASS) or a 0600 file named by
// NOVA_WORKSHOP_PASS_FILE. Never hardcode a credential here:
// this file is git-tracked, and a previous literal password is
// in git history — rotate that keystore password.
function workshopPassword() {
  const fromEnv = process.env.NOVA_KS_PASS || process.env.NOVA_KEY_PASS || '';
  if (fromEnv) return fromEnv;
  const passFile = process.env.NOVA_WORKSHOP_PASS_FILE;
  if (passFile) {
    try { return fs.readFileSync(passFile, 'utf8').trim(); } catch {}
  }
  return '';
}

export function getWorkshopSigningEnvironment() {
  if (!fs.existsSync(KEYSTORE)) throw new Error('The PC workshop signing keystore is missing.');
  const password = workshopPassword();
  if (!password) throw new Error('Workshop signing password is not set: provide NOVA_KS_PASS in the build environment (never in source).');
  return {
    NOVA_KEYSTORE: KEYSTORE,
    NOVA_KS_PASS: password,
    NOVA_KEY_PASS: password,
    NOVA_KEY_ALIAS: ALIAS
  };
}
