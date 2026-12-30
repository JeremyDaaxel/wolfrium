// Wolfrium's language, set by WebSheet.java on <html lang>. Texts are written here in Spanish and English; the other
// languages come from engine-assets/wolfrium/lang/<code>.json ({English: translation}, the same files Java reads).
const files = import.meta.glob('../../engine-assets/wolfrium/lang/*.json', { eager: true, query: '?raw', import: 'default' });
const RAW = Object.fromEntries(Object.entries(files).map(([path, text]) => [path.match(/(\w+)\.json$/)[1], text]));
const parsed = {};

export const lang = () => document.documentElement.lang || 'en';
export const t = (spanish, english) => {
  const code = lang();
  if (code === 'es') return spanish;
  if (!RAW[code]) return english;
  return (parsed[code] ||= JSON.parse(RAW[code]))[english] || english;
};
