// Structured, bounded details for the terminal step inspector.
const kinds = {
  run_command: 'terminal', debug_run: 'terminal', rerun_last: 'terminal',
  read_file: 'read', read_window: 'read', list_dir: 'folder', glob: 'search',
  grep: 'search', search_files: 'search', search_web: 'search',
  web_fetch: 'webfetch', write_file: 'write', edit_file: 'edit', surgical_edit: 'edit',
  verify: 'verify', verify_syntax: 'verify', compile_all: 'build', app_forge: 'build',
  set_model: 'think', plan: 'plan', delegate: 'agents', delegate_parallel: 'agents',
  subtask: 'agents', browser: 'web', open_browser: 'web', research_workaround: 'search',
  search_resources: 'search', search_skills: 'search', list_skills: 'list_resources',
  load_skill: 'read_resource', absorb_skill: 'build', skill_factory: 'build', skill_registry: 'search', compose_skill: 'build', evolve_skill: 'build', interaction: 'pc', generate_image: 'image',
  build_video: 'video', generate_document: 'write', self_heal: 'build',
  doctor: 'verify', audit_code: 'verify', diagnose_error: 'verify', parse_errors: 'verify',
  git: 'code', github: 'code', install_repo: 'build', watch_repo: 'code',
  project_init: 'plan', project_state: 'plan', project_checkpoint: 'build',
  computer: 'pc', find_app: 'pc', launch_terminal_app: 'pc',
  phone_debug: 'phone', phone_workshop: 'phone', droid_phone: 'phone',
  adb_action: 'phone', phone_link: 'phone', gather_phone_source: 'phone',
  speak: 'speak', calendar: 'calendar', mail: 'mail', download: 'download', upload: 'upload'
};
const sensitive = /(?:secret|password|passwd|credential|authorization|bearer|api.?key|access.?token|private.?key|-----BEGIN|sk-[\w-]+|gh[pousr]_[\w]+|\.env\b|\.jks\b|\.p12\b|\.pem\b)/i;
const protectedPath = /(?:secret|password|credential|\.env\b|\.jks\b|\.p12\b|\.pem\b|\.key\b|keychain|keystore)/i;
let sequence = 0;
const ids = new WeakMap();
function safeText(value, limit = 300) {
  return String(value || '').split(/\r?\n/).filter(line => !sensitive.test(line) &&
    !/[A-Za-z0-9_+/=-]{40,}/.test(line)).join('\n').slice(0, limit);
}
function safeUrl(value) {
  try {
    const u = new URL(String(value || ''));
    if (!['http:', 'https:'].includes(u.protocol)) return '';
    const clean = u.origin + u.pathname;
    return sensitive.test(clean) || /[A-Za-z0-9_=-]{40,}/.test(clean) ? u.origin : clean.slice(0, 300);
  } catch { return ''; }
}
function fileType(path) {
  const ext = String(path).split('.').at(-1).toLowerCase();
  return ({ kt:'Kotlin / Android', kts:'Kotlin / Gradle', java:'Java', js:'JavaScript',
    mjs:'JavaScript / Node.js', ts:'TypeScript', tsx:'TypeScript / JSX', jsx:'JavaScript / JSX',
    html:'HTML', css:'CSS', py:'Python', xml:'XML', json:'JSON', md:'Markdown',
    swift:'Swift', rs:'Rust', sh:'Shell' })[ext] || '';
}
function detectFrameworks(proposed) {
  const frameworks = [
        [/\bfrom\s*['"]react(?:-dom)?(?:\/[^'"]*)?['"]|require\(['"]react['"]\)/, 'React'],
        [/from\s*['"]next\//, 'Next.js'], [/from\s*['"]vue['"]/, 'Vue'],
        [/from\s*['"]@angular\//, 'Angular'], [/import\s+androidx\.compose\./, 'Jetpack Compose'],
        [/import\s+android\./, 'Android SDK'], [/from\s+django\b|import\s+django\b/, 'Django'],
        [/from\s+fastapi\b|import\s+fastapi\b/, 'FastAPI']
      ].filter(([pattern]) => pattern.test(proposed)).map(([,name]) => name);
  return frameworks.join(', ');
}

// Public progress describes the action and its immediate purpose. It never
// includes command arguments, source excerpts, tool results or private reasoning.
function publicProgress(type, target, action) {
  const name = String(target || '').split(/[\\/]/).filter(Boolean).at(-1) || '';
  const subject = name && /^[a-zA-Z0-9_.+-]{1,80}$/.test(name) && !sensitive.test(name) ? name : '';
  const file = subject ? ' ' + subject : ' the relevant file';
  if (type === 'terminal') {
    const command = String(action.command || action.cmd || '').toLowerCase();
    if (/\b(test|pytest|jest|vitest|check)\b/.test(command))
      return "I’m running checks to verify the requested changes.";
    if (/\b(build|compile|gradle|gradlew|assemble|kotlinc)\b/.test(command))
      return "I’m building the project to verify the updated work.";
    if (/\bgit\s+(status|diff|log)\b/.test(command))
      return "I’m reviewing the repository changes to confirm their scope.";
  }
  const steps = {
    read: "I’m reading" + file + " to check how it currently works.",
    read_resource: "I’m reading the relevant guidance to follow the project’s instructions.",
    folder: "I’m checking the folder contents to locate the relevant files.",
    search: "I’m searching for relevant information to locate what the task needs.",
    webfetch: "I’m reading the web page to check the source information.",
    edit: "I’m updating" + file + " to make the requested change.",
    write: "I’m writing" + file + " to implement the requested work.",
    terminal: "I’m running a terminal task to carry out the next part of the request.",
    verify: "I’m checking the result to see whether the change works.",
    build: "I’m building or repairing the project to verify the updated work.",
    code: "I’m checking the repository to understand its current state.",
    plan: "I’m organizing the work so the next steps are clear.",
    think: "I’m preparing the next step based on the task.",
    agents: "I’m coordinating work to complete the request.",
    phone: "I’m checking the phone connection or requested device action.",
    pc: "I’m checking the computer to continue the task.",
    web: "I’m checking the web page for the requested information."
  };
  return steps[type] || "I’m working on the next part of the task.";
}

export function terminalStepRecord(action = {}) {
  const tool = String(action.tool || '');
  const type = kinds[tool] || 'tool';
  const record = { type, icon: type, state: 'running' };
  if (type === 'folder' || type === 'list_resources') record.title = 'Listing folder';
  const path = String(action.path || action.file || action.cwd || '');
  const details = {};
  if (path && !protectedPath.test(path)) {
    const name = path.split(/[\\/]/).filter(Boolean).at(-1) || '';
    if (name && !sensitive.test(name)) record.target = name.replace(/[^a-zA-Z0-9_.+-]/g, '').slice(0, 80);
    const display = safeText(path);
    if (display) {
      details.path = display;
      if (type === 'folder' || type === 'list_resources') record.target = display;
    }
    const ft = fileType(path);
    if (ft) details.fileType = ft;
  }
  if (type === 'terminal') {
    const token = String(action.command || action.cmd || '').trim().split(/\s+/)[0].split('/').at(-1);
    if (token && !sensitive.test(token)) record.detail = token.replace(/[^a-zA-Z0-9_.+-]/g, '').slice(0, 40);
  }
  const project = String(action.project || action.repo || action.root || '');
  if (project && !protectedPath.test(project)) {
    const display = safeText(project);
    if (display) details.project = display;
  }
  const url = safeUrl(action.url);
  if (url) {
    details.url = url;
    if (type === 'webfetch') { record.target = new URL(url).hostname; record.sites = [record.target]; }
  }
  if (type === 'search') {
    const query = safeText(action.query || action.pattern || '', 100);
    if (query && !sensitive.test(query)) record.target = query.replace(/[^a-zA-Z0-9 _./+-]/g, '');
  }
  if (['edit','write'].includes(type) && path && !protectedPath.test(path)) {
    const proposed = safeText(action.replacement ?? action.newString ?? action.new_string ?? action.content ?? '', 4000);
    if (proposed) {
      details.proposed = proposed;
      const frameworks = detectFrameworks(proposed).split(', ').filter(Boolean);
      if (frameworks.length) details.frameworks = frameworks.join(', ');
    }
    if (action.preview === true) details.previewOnly = true;
  }
  if (Object.keys(details).length) record.details = details;
  record.progress = publicProgress(type, record.target, action);
  if (action && typeof action === 'object') {
    record.id = `${process.pid}-${++sequence}`;
    ids.set(action, record.id);
  }
  return record;
}
export function terminalStepResult(action, out) {
  const id = action && typeof action === 'object' ? ids.get(action) : '';
  if (!id) return null;
  const result = { id, state: out?.ok === false ? 'fail' : out?.preview === true ? 'preview' : 'done' };
  const urls = (Array.isArray(out?.items) ? out.items : []).slice(0, 5)
    .map(item => safeUrl(item?.url)).filter(Boolean);
  if (urls.length) result.urls = [...new Set(urls)];
  const path = String(action.path || action.file || '');
  if (['read_file', 'read_window'].includes(action.tool) && !protectedPath.test(path) &&
      /\.(?:kt|kts|java|js|mjs|ts|tsx|jsx|html|css|py|xml|swift|rs|sh)$/i.test(path) &&
      typeof out?.content === 'string' && !out.isDirectory) {
    const source = safeText(out.content, 4000);
    if (source) {
      result.source = source;
      const frameworks = detectFrameworks(source);
      if (frameworks) result.frameworks = frameworks;
    }
  }
  if (!protectedPath.test(path) && out?.preview !== true && typeof out?.diff === 'string') {
    const diff = safeText(out.diff, 4000);
    if (diff) result.diff = diff;
  }
  return result;
}

// A complete conversational reply travels separately from terminal output.
export function terminalChatFrame(agent, text) {
  return '[chat:message] ' + JSON.stringify({
    id: `${process.pid}-${Date.now()}-${++sequence}`,
    role: 'assistant', agent: String(agent || 'Powers'), text: String(text ?? '')
  });
}
