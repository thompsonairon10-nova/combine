import { execFile as execFileCallback } from 'node:child_process';
import { promisify } from 'node:util';
import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';
import os from 'node:os';

const execFile = promisify(execFileCallback);
const DEFAULT_REPO = process.env.NOVA_GITHUB_REPO || path.join(os.homedir(), 'combine');
const KNOWN_REPOS = {
  nova: path.join(os.homedir(), 'nova'),
  combine: path.join(os.homedir(), 'combine'),
  cli: path.join(os.homedir(), 'Nova-Powers-CLI'),
  powers: path.join(os.homedir(), 'Nova-Powers-CLI'),
  'nova-powers-cli': path.join(os.homedir(), 'Nova-Powers-CLI'),
};
const SECRET_PATH = /(?:^|[\\/])(?:\.env(?:\.[^\\/]*)?|credentials(?:\.[^\\/]*)?|secrets?(?:\.[^\\/]*)?|[^\\/]*\.(?:jks|keystore|p12|pfx)|nova-release\.(?:jks|p12)|nova-cert\.x509\.pem)(?:$|[\\/])/i;

function clean(value) {
  return String(value || '')
    .replace(/\b(?:gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{20,})\b/g, '[REDACTED]')
    .replace(/(https?:\/\/)[^/@\s]+:[^/@\s]+@/gi, '$1[REDACTED]@')
    .slice(0, 12000);
}

async function run(file, args, cwd, timeout = 120000) {
  try {
    const { stdout = '', stderr = '' } = await execFile(file, args, {
      cwd,
      timeout,
      windowsHide: true,
      maxBuffer: 4 * 1024 * 1024,
      env: { ...process.env, GIT_TERMINAL_PROMPT: '0' },
    });
    return { ok: true, stdout: clean(stdout.trim()), stderr: clean(stderr.trim()) };
  } catch (error) {
    const message = clean(error?.stderr || error?.stdout || error?.message || 'Command failed.');
    return { ok: false, error: message, code: error?.code || null };
  }
}

async function repoRoot(input) {
  const raw = String(input || '').trim();
  const alias = raw ? KNOWN_REPOS[raw.toLowerCase()] : null;
  const requested = alias || raw || DEFAULT_REPO;
  if (!requested) throw new Error('Give the local repository folder in the repo field.');
  const absolute = path.resolve(requested.replace(/^~(?=$|[\\/])/, os.homedir()));
  if (!existsSync(absolute)) {
    throw new Error(`Repository folder was not found: ${absolute}. Known repos: nova (${KNOWN_REPOS.nova}), combine (${KNOWN_REPOS.combine}), cli (${KNOWN_REPOS.cli}).`);
  }
  const result = await run('git', ['rev-parse', '--show-toplevel'], absolute, 15000);
  if (!result.ok) throw new Error('That folder is not inside a Git repository. Supply the local repo folder.');
  return result.stdout;
}

function ghRepo(remote) {
  const value = String(remote || '').trim();
  const match = value.match(/^(?:https:\/\/github\.com\/|git@github\.com:)?([^/\s:]+\/[^/\s]+?)(?:\.git)?\/?$/i);
  if (!match || /\.\.|[?#]/.test(match[1])) throw new Error('Use a GitHub repository as owner/name or a github.com URL.');
  return match[1];
}

async function requireClean(root) {
  const status = await run('git', ['status', '--porcelain'], root, 15000);
  if (!status.ok) throw new Error(status.error);
  if (status.stdout) throw new Error('The working tree has uncommitted changes. Review and commit them before pushing.');
}

function githubToken() {
  if (process.env.GITHUB_TOKEN) return process.env.GITHUB_TOKEN;
  if (process.env.GH_TOKEN) return process.env.GH_TOKEN;
  try {
    const c = JSON.parse(readFileSync(path.join(os.homedir(), '.nova-cli', 'config.json'), 'utf8'));
    return c.GitHubToken || c.GithubToken || '';
  } catch { return ''; }
}

async function githubApi(token, method, apiPath, body) {
  const res = await fetch(`https://api.github.com${apiPath}`, {
    method,
    headers: { Authorization: `Bearer ${token}`, Accept: 'application/vnd.github+json', 'X-GitHub-Api-Version': '2022-11-28', 'User-Agent': 'nova-powers' },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(30000),
  });
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text || '{}'); } catch {}
  return { ok: res.ok, status: res.status, json, text };
}

export async function runNovaGitHub(act = {}) {
  const action = String(act.action || 'status').toLowerCase();
  try {
    if (action === 'auth' || action === 'login-status') {
      const auth = await run('gh', ['auth', 'status', '--hostname', 'github.com'], process.cwd(), 20000);
      return auth.ok
        ? { ok: true, authenticated: true, host: 'github.com', note: 'GitHub CLI credentials remain in the PC keyring; no token was read or returned.' }
        : { ok: false, authenticated: false, host: 'github.com', error: 'GitHub CLI is not authenticated on this PC. Run `gh auth login` in the PC terminal.' };
    }
    if (action === 'clone') {
      const slug = ghRepo(act.remote || act.url || act.repository);
      const target = String(act.path || '').trim();
      if (!target) throw new Error('Give a destination folder in path before cloning.');
      const destination = path.resolve(target.replace(/^~(?=$|[\\/])/, os.homedir()));
      if (existsSync(destination)) throw new Error('The clone destination already exists; choose an empty, new folder.');
      const cloned = await run('gh', ['repo', 'clone', slug, destination], process.cwd(), 600000);
      if (!cloned.ok) throw new Error(cloned.error);
      return { ok: true, repository: slug, path: destination, result: cloned.stdout || 'Clone completed.' };
    }
    if (action === 'repositories' || action === 'repos') {
      const list = await run('gh', ['repo', 'list', '--limit', String(Math.min(100, Math.max(1, Number(act.limit) || 30))), '--json', 'nameWithOwner,url,isPrivate,description'], process.cwd(), 60000);
      if (!list.ok) throw new Error(list.error);
      return { ok: true, repositories: JSON.parse(list.stdout || '[]') };
    }

    if (action === 'visibility' || action === 'set-visibility') {
      const slug = ghRepo(act.remote || act.repository || act.repo);
      const token = githubToken();
      if (!token) throw new Error('No GitHub token available (GitHubToken in ~/.nova-cli/config.json or GITHUB_TOKEN env).');
      const want = String(act.visibility || '').toLowerCase();
      const priv = want === 'private' || want === 'true' || act.private === true;
      const r = await githubApi(token, 'PATCH', `/repos/${slug}`, { private: priv });
      if (!r.ok) throw new Error(`Visibility change failed (${r.status}): ${JSON.stringify(r.json || r.text).slice(0, 300)}`);
      return { ok: true, repository: slug, private: r.json?.private, visibility: r.json?.private ? 'private' : 'public' };
    }
    if (action === 'repo-info' || action === 'info') {
      const slug = ghRepo(act.remote || act.repository || act.repo);
      const token = githubToken();
      if (!token) throw new Error('No GitHub token available (GitHubToken in ~/.nova-cli/config.json or GITHUB_TOKEN env).');
      const r = await githubApi(token, 'GET', `/repos/${slug}`);
      if (!r.ok) throw new Error(`Repo info failed (${r.status}): ${JSON.stringify(r.json || r.text).slice(0, 300)}`);
      return { ok: true, repository: r.json?.full_name || slug, private: r.json?.private, visibility: r.json?.private ? 'private' : 'public', defaultBranch: r.json?.default_branch || '', description: r.json?.description || '' };
    }
    const root = await repoRoot(act.repo);
    if (action === 'status' || action === 'inspect') {
      const [status, remote, branch, log, diff] = await Promise.all([
        run('git', ['status', '--short', '--branch'], root, 15000),
        run('git', ['remote', 'get-url', 'origin'], root, 15000),
        run('git', ['branch', '--show-current'], root, 15000),
        run('git', ['log', '-5', '--oneline', '--decorate'], root, 15000),
        run('git', ['diff', '--stat'], root, 15000),
      ]);
      const failed = [status, remote, branch, log, diff].find(item => !item.ok);
      if (failed) throw new Error(failed.error);
      return { ok: true, repo: root, remote: clean(remote.stdout).replace(/(https?:\/\/)[^/@\s]+:[^/@\s]+@/gi, '$1[REDACTED]@'), branch: branch.stdout, status: status.stdout, recentCommits: log.stdout, unstagedDiff: diff.stdout };
    }
    if (action === 'diff') {
      const result = await run('git', ['diff', '--', ...(Array.isArray(act.files) ? act.files.map(String) : [])], root, 30000);
      if (!result.ok) throw new Error(result.error);
      return { ok: true, repo: root, diff: result.stdout || '(No unstaged diff.)' };
    }
    if (action === 'branch') {
      const name = String(act.name || '').trim();
      if (!/^[A-Za-z0-9][A-Za-z0-9._/-]{0,99}$/.test(name) || name.includes('..') || name.endsWith('/') || name.endsWith('.')) {
        throw new Error('Provide a valid branch name.');
      }
      const result = await run('git', ['switch', '-c', name], root, 30000);
      if (!result.ok) throw new Error(result.error);
      return { ok: true, repo: root, branch: name, result: 'Created and switched to the branch.' };
    }
    if (action === 'commit') {
      const message = String(act.message || '').trim();
      const files = Array.isArray(act.files) ? act.files.map(value => String(value).trim()).filter(Boolean) : [];
      if (!message || message.length > 180) throw new Error('Provide a commit message up to 180 characters.');
      if (!files.length) throw new Error('List the exact files to stage in the files array; this tool never stages everything implicitly.');
      if (files.some(file => path.isAbsolute(file) || file.split(/[\\/]/).includes('..') || file.startsWith(':') || /[*?\[\]]/.test(file) || SECRET_PATH.test(file))) {
        throw new Error('A file path is unsafe or looks like credentials/signing material. No files were staged.');
      }
      const alreadyStaged = await run('git', ['diff', '--cached', '--name-only'], root, 15000);
      if (!alreadyStaged.ok) throw new Error(alreadyStaged.error);
      if (alreadyStaged.stdout) throw new Error('The index already contains staged files. Review or commit them first; this action will not mix staged work.');
      const add = await run('git', ['--literal-pathspecs', 'add', '--', ...files], root, 30000);
      if (!add.ok) throw new Error(add.error);
      const staged = await run('git', ['diff', '--cached', '--name-only'], root, 15000);
      if (!staged.ok) throw new Error(staged.error);
      const stagedFiles = staged.stdout.split(/\r?\n/).filter(Boolean);
      if (!stagedFiles.length) throw new Error('No changes were staged.');
      if (stagedFiles.some(file => SECRET_PATH.test(file))) {
        await run('git', ['reset', '--', ...stagedFiles], root, 15000);
        throw new Error('A staged path looks like credentials/signing material. Staging was cleared for those paths.');
      }
      const check = await run('git', ['diff', '--cached', '--check'], root, 15000);
      if (!check.ok) throw new Error(`Staged diff check failed: ${check.error}`);
      const committed = await run('git', ['commit', '-m', message], root, 60000);
      if (!committed.ok) throw new Error(committed.error);
      const sha = await run('git', ['rev-parse', '--short', 'HEAD'], root, 15000);
      return { ok: true, repo: root, commit: sha.stdout, files: stagedFiles, result: committed.stdout || committed.stderr };
    }
    if (action === 'push') {
      await requireClean(root);
      const branch = await run('git', ['branch', '--show-current'], root, 15000);
      if (!branch.ok || !branch.stdout) throw new Error('Cannot push from a detached HEAD. Switch to a named branch first.');
      const remote = String(act.remote || 'origin');
      const fetch = await run('git', ['fetch', '--quiet', remote, branch.stdout], root, 120000);
      if (!fetch.ok && !/couldn't find remote ref|could not find remote ref|no such ref/i.test(fetch.error)) throw new Error(`Could not check the remote branch before pushing: ${fetch.error}`);
      if (fetch.ok) {
        const ancestor = await run('git', ['merge-base', '--is-ancestor', `${remote}/${branch.stdout}`, 'HEAD'], root, 15000);
        if (!ancestor.ok) throw new Error(`Remote ${remote}/${branch.stdout} has commits not present here. Nothing was pushed; integrate the remote changes first.`);
      }
      const pushed = await run('git', ['push', '--porcelain', '--set-upstream', remote, `HEAD:refs/heads/${branch.stdout}`], root, 180000);
      if (!pushed.ok) throw new Error(pushed.error);
      return { ok: true, repo: root, remote, branch: branch.stdout, result: pushed.stdout || 'Push completed.' };
    }
    if (action === 'pull') {
      const branch = await run('git', ['branch', '--show-current'], root, 15000);
      if (!branch.ok || !branch.stdout) throw new Error('Cannot pull into a detached HEAD.');
      await requireClean(root);
      const result = await run('git', ['pull', '--ff-only', String(act.remote || 'origin'), branch.stdout], root, 180000);
      if (!result.ok) throw new Error(`Fast-forward pull stopped safely: ${result.error}`);
      return { ok: true, repo: root, branch: branch.stdout, result: result.stdout || 'Updated by fast-forward.' };
    }
    if (action === 'issues' || action === 'prs' || action === 'pull-requests') {
      const repo = String(act.repository || '').trim();
      const args = action === 'issues' ? ['issue', 'list'] : ['pr', 'list'];
      if (repo) args.push('--repo', ghRepo(repo));
      args.push('--limit', String(Math.min(100, Math.max(1, Number(act.limit) || 20))));
      const result = await run('gh', args, process.cwd(), 60000);
      if (!result.ok) throw new Error(result.error);
      return { ok: true, items: result.stdout || '(None found.)' };
    }
    throw new Error('Supported actions: auth, repos, clone, status, diff, branch, commit, push, pull, issues, prs.');
  } catch (error) {
    return { ok: false, error: clean(error?.message || error) };
  }
}
