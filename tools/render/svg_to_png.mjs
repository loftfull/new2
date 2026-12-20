/**
 * Convert an SVG file to PNG with resvg.
 *
 * Used by tools/render/production_home_preview.py to turn the design preview
 * into a shareable raster image. This is a local developer aid; it is not part
 * of the visual acceptance gate, which uses the Roborazzi ACTUAL captures and
 * tools/visual_qa/phase1_gate.py.
 *
 * Usage:
 *   node tools/render/svg_to_png.mjs <input.svg> <output.png> [scale]
 *
 * Dependencies (not vendored into the repository):
 *   npm install @resvg/resvg-js @expo-google-fonts/roboto
 */

import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '..', '..');

let Resvg;
try {
  ({ Resvg } = await import('@resvg/resvg-js'));
} catch {
  console.error(
    'Missing dependency @resvg/resvg-js.\n' +
      'Run: npm install @resvg/resvg-js @expo-google-fonts/roboto'
  );
  process.exit(2);
}

const [input, output, scaleArg] = process.argv.slice(2);
if (!input || !output) {
  console.error('Usage: node tools/render/svg_to_png.mjs <input.svg> <output.png> [scale]');
  process.exit(2);
}

const scale = Number(scaleArg || 1);
const svg = readFileSync(resolve(input), 'utf8');

const resvg = new Resvg(svg, {
  fitTo: { mode: 'zoom', value: scale },
  font: {
    fontDirs: [resolve(root, 'node_modules/@expo-google-fonts/roboto')],
    loadSystemFonts: true,
    defaultFontFamily: 'Roboto',
  },
  background: 'white',
});

const rendered = resvg.render();
writeFileSync(resolve(output), rendered.asPng());
console.log(
  `wrote ${output} (${rendered.width}x${rendered.height}, ${scale}x scale)`
);
