// Compiles web/src with tsc into web/dist and copies the static files and the recorded Java run next to it.
import { spawnSync } from 'node:child_process';
import { cpSync, rmSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';
const web = fileURLToPath(new URL('.', import.meta.url));
rmSync(join(web, 'dist'), { recursive: true, force: true });
const tsc = join(web, '..', 'node_modules', 'typescript', 'bin', 'tsc');
const r = spawnSync(process.execPath, [tsc, '-p', join(web, 'tsconfig.json')], { stdio: 'inherit' });
if (r.status !== 0) process.exit(r.status ?? 1);
for (const f of ['index.html', 'style.css']) cpSync(join(web, f), join(web, 'dist', f));
cpSync(join(web, 'test', 'fixtures', 'recorded.json'), join(web, 'dist', 'recorded.json'));
console.log('built web/dist');
