import { build } from 'esbuild';
import { cp, mkdir, rm } from 'node:fs/promises';

await rm('dist', { recursive: true, force: true });
await mkdir('dist/live', { recursive: true });
await build({ entryPoints: ['src/app.js'], bundle: true, minify: true, format: 'esm', target: 'es2022', outfile: 'dist/live/app.js', legalComments: 'eof' });
await cp('live', 'dist/live', { recursive: true });
// The landing page (site/) goes at the root: oluengo.github.io/mimamori/.
await cp('../site', 'dist', { recursive: true });
