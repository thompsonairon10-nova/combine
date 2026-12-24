import { execSync } from 'child_process';

const modules = [
  'nova-powers-ui/fancy-server.mjs',
  'nova-powers-mcp.mjs',
  'nova-omega.mjs',
  'nova-browser.mjs',
  'nova-computer.mjs',
  'nova-github.mjs',
  'nova-reverse.mjs',
  'nova-appforge.mjs',
  'nova-droid-mcp.mjs',
  'nova-omni.mjs',
  'nova-lineage-forge.mjs',
  'nova-phone-workshop.mjs',
  'nova-rag-cli.mjs',
  'nova-chat.mjs',
  'nova-live-desktop.mjs',
  'nova-job-state.mjs',
  'nova-reach.mjs',
  'nova-otel.mjs',
  'nova-search-results.mjs',
  'nova-runtime-policy.mjs',
  'nova-agents-loader.mjs',
  'nova-autolearn.mjs',
  'nova-shared-state.mjs',
  'nova-terminal-render.mjs',
  'nova-reverse-backend-verify.mjs',
  'nova-pc-display.mjs',
  'nova-background-checkpoint.mjs',
  'power10-standards.mjs',
  'nova-media-search.mjs',
  'nova-preferences.mjs',
  'nova-runtime-version.mjs',
  'nova-adb-path.mjs'
];

let allPassed = true;
for (const mod of modules) {
  try {
    execSync(`node --check "${mod}"`, { cwd: '/Users/aironthompson/Nova-Powers-CLI', stdio: 'pipe' });
    console.log(`✅ ${mod}`);
  } catch (e) {
    console.log(`❌ ${mod}: ${e.stderr?.toString().trim() || e.message}`);
    allPassed = false;
  }
}
console.log(`\n${allPassed ? 'ALL PASSED' : 'SOME FAILED'}`);
process.exit(allPassed ? 0 : 1);
