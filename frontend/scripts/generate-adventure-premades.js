/*
  Generate characters/index.json for each adventure by scanning characters/*.json.
  Usage: node scripts/generate-adventure-premades.js
*/

const fs = require('fs');
const path = require('path');

const ROOT = path.resolve(__dirname, '..');
const ADVENTURES_DIR = path.join(ROOT, 'src', 'assets', 'adventures');

function ensureDir(p) {
  if (!fs.existsSync(p)) fs.mkdirSync(p, { recursive: true });
}

function readJsonSafe(file) {
  try { return JSON.parse(fs.readFileSync(file, 'utf8')); } catch { return null; }
}

function writeJsonPretty(file, obj) {
  const text = JSON.stringify(obj, null, 2) + '\n';
  fs.writeFileSync(file, text, 'utf8');
}

function computeIdFromFile(fileName) {
  const base = fileName.replace(/\.json$/i, '');
  return base.toLowerCase().replace(/\s+/g, '-');
}

function deriveEntryFromCard(fileName, card) {
  const id = computeIdFromFile(fileName);
  const name = (card && typeof card.name === 'string' && card.name.trim()) ? card.name.trim() : id;
  const cls = (card && typeof card.class === 'string') ? card.class : '';
  const level = (card && typeof card.level === 'number') ? card.level : 1;
  return { id, name, class: cls, level, file: fileName };
}

function processAdventure(adventurePath) {
  const charsDir = path.join(adventurePath, 'characters');
  if (!fs.existsSync(charsDir)) return;

  const manifestFile = path.join(charsDir, 'index.json');
  const manifest = readJsonSafe(manifestFile) || { premades: [] };
  const existing = Array.isArray(manifest.premades) ? manifest.premades : [];
  const byFile = new Map(existing.map(e => [String(e.file || '').toLowerCase(), e]));

  const files = fs.readdirSync(charsDir).filter(f => f.toLowerCase().endsWith('.json') && f.toLowerCase() !== 'index.json');
  let changed = false;

  for (const f of files) {
    const key = f.toLowerCase();
    if (byFile.has(key)) continue;
    const card = readJsonSafe(path.join(charsDir, f));
    const entry = deriveEntryFromCard(f, card);
    existing.push(entry);
    byFile.set(key, entry);
    changed = true;
  }

  // Sort by name for stable ordering
  existing.sort((a, b) => String(a.name).localeCompare(String(b.name)));

  ensureDir(charsDir);
  writeJsonPretty(manifestFile, { premades: existing });
  if (changed) {
    console.log('[premades] Updated', manifestFile, 'with', existing.length, 'entries');
  }
}

function main() {
  if (!fs.existsSync(ADVENTURES_DIR)) return;
  const adventures = fs.readdirSync(ADVENTURES_DIR);
  for (const folder of adventures) {
    const p = path.join(ADVENTURES_DIR, folder);
    if (fs.statSync(p).isDirectory()) {
      processAdventure(p);
    }
  }
}

main();
