import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = dirname(dirname(fileURLToPath(import.meta.url)));
const now = new Date();
const outputPath = join(root, 'public', 'build-info.json');

mkdirSync(dirname(outputPath), { recursive: true });

writeFileSync(
  outputPath,
  `${JSON.stringify({
    builtAt: now.toISOString(),
    builtAtEpochMs: now.getTime()
  }, null, 2)}\n`,
  'utf8'
);
