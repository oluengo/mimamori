import { build } from 'esbuild';
import { cp, mkdir, rm, writeFile } from 'node:fs/promises';

await rm('dist', { recursive: true, force: true });
await mkdir('dist/live', { recursive: true });
await build({ entryPoints: ['src/app.js'], bundle: true, minify: true, format: 'esm', target: 'es2022', outfile: 'dist/live/app.js', legalComments: 'eof' });
await cp('live', 'dist/live', { recursive: true });
await writeFile('dist/index.html', '<!doctype html><meta charset="utf-8"><title>Mimamori</title><meta http-equiv="refresh" content="0; url=live/"><a href="live/">Mimamori</a>\n');
