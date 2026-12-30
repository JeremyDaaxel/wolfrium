// PC preview only (no Android bridge): a stand-in game screen and a strip (bottom right) to switch sample screens
// and the theme.
import { useEffect, useState } from 'react';
import { SAMPLES } from './samples.js';
import { applyTheme, PALETTES } from './main.jsx';

export default function Preview() {
  const [on, setOn] = useState(null);
  const [theme, setTheme] = useState(document.documentElement.classList.contains('dark') ? 'dark' : 'light');
  const pick = name => { setOn(name); window.WolfUI.show({ ...SAMPLES[name], theme }); };
  useEffect(() => {
    window.previewReply = a => {
      if (a.id === 'screenshot') window.WolfUI.toast('Captura guardada');
      if (a.id === 'theme') setTheme(a.value);
    };
    const t = setTimeout(() => pick(Object.keys(SAMPLES)[0]), 50);
    return () => clearTimeout(t);
  }, []);
  const THEMES = ['light', 'dark', ...PALETTES]; // here, not above: main.jsx imports this file first
  const next = THEMES[(THEMES.indexOf(theme) + 1) % THEMES.length];
  const flip = () => { applyTheme(next); setTheme(next); };
  return (
    <>
      <div className="fixed inset-0 grid place-items-center bg-[#2b2d3a] text-[28px] font-bold tracking-[.2em] text-white/40">
        PANTALLA DEL JUEGO
      </div>
      <div className="fixed bottom-2.5 right-2.5 z-30 flex gap-1 rounded-lg bg-black/80 p-1">
        {Object.keys(SAMPLES).map(name => (
          <button key={name} onClick={() => pick(name)}
            className={`rounded-lg px-2.5 py-1.5 text-xs font-semibold text-white ${on === name ? 'bg-accent' : ''}`}>
            {name}
          </button>
        ))}
        <button onClick={flip} className="rounded-lg px-2.5 py-1.5 text-xs font-semibold text-white">{next}</button>
      </div>
    </>
  );
}
