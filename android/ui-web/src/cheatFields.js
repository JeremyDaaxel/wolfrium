// Names are hints from this project's databases. Always show the raw address alongside the hint.
import { t } from './i18n.js';
const clean = value => String(value ?? '').normalize('NFKC').trim();
const aliases = new Map([
  ['Dinero', '所持金|お金|資金|ゴールド|gold|money|currency|cash|dinero|oro'],
  ['Vida', 'hp|health|life|hit points|体力|生命力|残りhp|現在hp|vida|salud'],
  ['Vida máxima', 'maxhp|max hp|hp max|最大hp|hp最大値|hp上限'],
  ['Magia', 'mp|mana|magic points|現在mp|魔力|magia'],
  ['Magia máxima', 'maxmp|max mp|mp max|最大mp|mp最大値|mp上限'],
  ['Nivel', 'lv|lvl|level|レベル|nivel'],
  ['Experiencia', 'exp|experience|xp|経験値|累積経験値|experiencia'],
  ['Ataque', 'atk|attack|攻撃力|ataque'],
  ['Defensa', 'def|defense|defence|防御力|defensa'],
  ['Agilidad', 'agi|speed|敏捷性|素早さ|agilidad'],
  ['Cantidad', '個数|所持数|数量|amount|quantity|cantidad'],
  ['Capítulo', 'chapter|チャプター|capítulo'],
].flatMap(([label, names]) => names.split('|').map(n => [n, label])));

const ENGLISH = { 'Dinero': 'Money', 'Vida': 'HP', 'Vida máxima': 'Max HP', 'Magia': 'MP', 'Magia máxima': 'Max MP', 'Nivel': 'Level', 'Experiencia': 'Experience', 'Ataque': 'Attack', 'Defensa': 'Defense', 'Agilidad': 'Agility', 'Cantidad': 'Amount', 'Capítulo': 'Chapter' };

// The label in the app's language; the Spanish one stays the key. A game repeats a few names thousands of times.
let hints = new Map();
function hint(name) {
  if (!hints.has(name)) hints.set(name, findHint(name));
  return hints.get(name);
}
function findHint(name) {
  const label = aliases.get(name.toLowerCase().replace(/^[▶▼○■・\s]+|[：:].*$/gu, '').trim());
  return label && t(label, ENGLISH[label]);
}

function variablePath(key) {
  const n = Number(key);
  if (n >= 2000000 && n < 3000000) {
    const bank = Math.floor((n - 2000000) / 100000);
    return 'V' + (bank || '') + '[' + n % 100000 + ']';
  }
  if (n >= 9000000 && n < 9100000) return 'Sys[' + (n - 9000000) + ']';
  if (n >= 15000000 && n < 16000000) return 'CE ' + Math.floor((n - 15000000) / 100) + ' · Self ' + n % 100;
  if (n >= 2 ** 40) return t('Mapa ', 'Map ') + Math.floor((n - 2 ** 40) / 2 ** 24)
    + t(' · Evento ', ' · Event ') + Math.floor(n % 2 ** 24 / 10) + ' · Self ' + n % 10;
  return 'Variable ' + key;
}

export function cheatFields(spec) {
  const items = [];
  hints = new Map(); // the language may have changed
  const money = t('Dinero', 'Money'), number = t('N.º ', 'No. '), rowWord = t('Fila ', 'Row ');
  const add = (id, name, path, raw, value, group, priority) => {
    const label = hint(name);
    const title = label ? label + ' · ' + name : name || raw;
    const detail = path + (name ? ' · ' + raw : '');
    items.push({ id, title, detail, value, group, identified: !!label,
      rank: (label ? label === money ? 0 : 5 : name ? 16 : 24) + priority + (value === 0 ? 1 : 0) });
  };
  for (const [key, name, value] of spec.variables ?? []) {
    const path = variablePath(key);
    add('n' + key, clean(name), number + key, path, value, 'vars', path.startsWith('V') ? 0 : 8);
  }
  for (const table of spec.tables ?? []) {
    const name = clean(table.name) || t('Tabla ', 'Table ') + table.id;
    const fields = table.fields.map(clean);
    for (const [r, rowName, row] of table.rows) {
      const rowLabel = clean(rowName);
      const path = name + ' · ' + (rowLabel || rowWord + r);
      row.forEach((value, f) => {
        if (!Number.isInteger(value)) return;
        const key = table.id + ':' + r + ':' + f;
        const field = fields[f] || '';
        const useRow = rowLabel && (!field || ['数','数値','value'].includes(field));
        add('d' + key, useRow ? rowLabel : field, useRow ? name + ' · ' + (field || rowWord + r) : path,
            'DB[' + key + ']', value, 'db', r === 0 ? 0 : 2);
      });
    }
  }
  return items.sort((a,b) => a.rank - b.rank);
}

export function filterFields(items, query, group) {
  const search = clean(query).toLowerCase();
  const numeric = /^-?\d+$/.test(search);
  return items.filter(it => {
    if (group === 'known' ? !it.identified : group !== 'all' && group !== it.group) return false;
    if (numeric) return it.value === Number(search) || it.id === 'n' + search;
    // Written on the first search: opening the list does not need it.
    return !search || (it.search ??= (it.title + ' ' + it.detail + ' ' + it.id.slice(1)).toLowerCase()).includes(search);
  });
}
