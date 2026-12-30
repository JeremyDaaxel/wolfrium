import { useEffect, useMemo, useRef, useState } from 'react';
import { motion } from 'motion/react';
import { Button } from '@/components/base/buttons/button';
import { Input } from '@/components/base/input/input';
import Icon from './Icon.jsx';
import { cheatFields, filterFields } from './cheatFields.js';
import { pictureUrl } from './wolf.jsx';
import './cheats.css';
import { lang, t } from './i18n.js';

const searchIcon = ({ className }) => <Icon className={className} name="search" size={18} />;
const valid = text => /^-?\d+$/.test(text) && Number(text) >= -2147483648 && Number(text) <= 2147483647;
const sourceName = s => s.system ? t('Sistema · ', 'System · ') + s.name : s.name;

function ValueEditor({ item, value, onSave, onCancel }) {
  const [input, setInput] = useState(String(value));
  const field = useRef(null);
  const ok = valid(input.trim());
  const submit = () => { if (ok) onSave(Number(input)); };
  useEffect(() => { field.current?.focus(); field.current?.select(); }, []);
  return (
    <div className="cheat-page">
      <h2 className="font-semibold">{item.title}</h2>
      <p className="mb-3 text-sm text-ink-2">{item.detail} · {t('Actual', 'Current')} {item.value}</p>
      <div className="flex items-center gap-2">
        <Input ref={field} aria-label={t('Nuevo valor', 'New value')} value={input} onChange={setInput} inputMode="numeric"
          autoComplete="off" onKeyDown={e => { if (e.key === 'Enter') submit(); }}
          className="min-w-0 flex-1" fieldClassName="h-12 rounded-xl" />
        <Button variant="secondary" className="min-h-12 min-w-12" aria-label={t('Cambiar signo', 'Change sign')}
          onClick={() => setInput(input.startsWith('-') ? input.slice(1) : '-' + input)}>±</Button>
      </div>
      {!ok && <p role="alert" className="mt-2 text-sm text-danger">{t('Introduce un entero entre −2147483648 y 2147483647.', 'Enter a whole number between −2147483648 and 2147483647.')}</p>}
      <div className="cheat-buttons">
        <Button variant="secondary" onClick={onCancel}>{t('Cancelar', 'Cancel')}</Button>
        <Button variant="primary" disabled={!ok} onClick={submit}>{t('Aceptar', 'OK')}</Button>
      </div>
    </div>
  );
}

export default function Cheats({ spec, open, close, reply }) {
  const [view, setView] = useState('list');
  const [field, setField] = useState(null);
  const [query, setQuery] = useState('');
  const [limit, setLimit] = useState(36);
  const [changes, setChanges] = useState({});
  const [exit, setExit] = useState('');
  const scroller = useRef(null);
  const drawer = useRef(null);
  const applying = useRef(false);
  const handle = useRef(null);
  const source = spec.sources[spec.selected];
  const live = spec.selected === 0;
  const fields = useMemo(() => cheatFields(spec), [spec]);
  const filtered = useMemo(() => filterFields(fields,query,'all'), [fields,query]);
  const count = Object.keys(changes).length;

  const send = answer => {
    if (applying.current) return;
    applying.current = true;
    reply(answer);
  };
  const leave = action => {
    if (count) { setExit(action); setView('discard'); }
    else close({ id: action });
  };
  const back = () => {
    if (view !== 'list' && view !== 'sources') setView('list');
    else leave('__dismiss'); // opened from the pad's Trucos button: back returns to the game
  };
  useEffect(() => {
    const handle = e => { e.preventDefault(); back(); };
    window.addEventListener('cheats-back', handle);
    return () => window.removeEventListener('cheats-back', handle);
  });
  useEffect(() => {
    const viewport = window.visualViewport;
    const resize = () => {
      if (drawer.current && viewport) {
        drawer.current.style.height = viewport.height + 'px';
        drawer.current.style.top = viewport.offsetTop + 'px';
      }
    };
    resize();
    viewport?.addEventListener('resize',resize);
    viewport?.addEventListener('scroll',resize);
    return () => {
      viewport?.removeEventListener('resize',resize);
      viewport?.removeEventListener('scroll',resize);
    };
  }, []);
  useEffect(() => {
    setLimit(36);
    scroller.current?.scrollTo(0,0);
  }, [query]);

  const list = view === 'list';
  // The same buttons as the game's options: the values, and which save they come from.
  const TABS = [['list', t('Valores', 'Values')], ['sources', t('Partidas', 'Saves')]];
  const tabbed = list || view === 'sources';
  const moveTab = e => {
    if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return;
    e.preventDefault();
    const next = list ? 1 : 0;
    setView(TABS[next][0]);
    e.currentTarget.children[next].focus();
  };
  const confirm = {
    restore: [t('Restaurar copia', 'Restore backup'), t('El archivo volverá al estado anterior a la última edición. Su versión actual quedará como copia.',
      'The file goes back to how it was before the last edit. Its current version is kept as the backup.'), t('Restaurar', 'Restore')],
    discard: [t('Descartar cambios', 'Discard changes'), t('Quedan cambios sin aplicar.', 'There are changes not applied yet.'), t('Descartar', 'Discard')],
    apply: [live ? t('Aplicar a la partida', 'Apply to the game') : t('Guardar cambios', 'Save changes'),
      live ? t('Los cambios entrarán en vigor al volver al juego. Guarda desde el juego para conservarlos.', 'The changes take effect when you return to the game. Save in the game to keep them.')
      : (source.system ? t('Este archivo puede afectar a todas las ranuras. ', 'This file can affect every slot. ') : '')
        + t('Se guardará una copia del archivo anterior. Carga la partida editada antes de volver a guardar desde el juego.', 'A backup of the previous file is kept. Load the edited save before saving again in the game.'),
      live ? t('Aplicar', 'Apply') : t('Guardar', 'Save')],
  }[view];
  const duration = open ? 0.22 : 0.15; // as the game's options
  return (
    <div className="fixed inset-0 z-20 flex justify-start" onKeyDown={e => { if (e.key === 'Escape') back(); }}>
      <motion.div aria-hidden="true" className="absolute inset-0 bg-black/40" onClick={back}
        initial={{ opacity: 0 }} animate={{ opacity: open ? 1 : 0 }} transition={{ duration }} />
      <motion.aside ref={drawer} role="dialog" aria-modal="true" aria-label="Cheats"
        className="game-drawer cheat-drawer relative flex min-h-0 flex-col bg-surface text-ink"
        initial={{ x: '-100%' }} animate={{ x: open ? '0%' : '-100%' }} transition={{ duration, ease: [0.2, 0.8, 0.2, 1] }}>
        <header className="flex shrink-0 items-center gap-3" onPointerDown={e => {
          if (e.isPrimary) handle.current = [e.clientX, e.clientY];
        }} onPointerCancel={() => { handle.current = null; }} onPointerUp={e => {
          const start = handle.current;
          handle.current = null;
          if (start && start[0] - e.clientX > 64 && Math.abs(e.clientY - start[1]) < 36) leave('__dismiss');
        }}>
          {tabbed
            ? <img src={pictureUrl(spec.image || 'wolf')} alt="" className="size-8 shrink-0 rounded-lg object-cover" />
            : <button aria-label={t('Volver', 'Back')} className="grid size-8 shrink-0 place-items-center rounded-lg active:bg-raised" onClick={back}>
                <Icon name="back" size={20} />
              </button>}
          <div className="min-w-0 flex-1">
            <div className="flex items-baseline gap-x-2">
              <h1 className="shrink-0 text-[15px] font-bold leading-tight">{t('Cheats', 'Cheats')}</h1>
              <span className="min-w-0 truncate text-xs font-medium text-ink-2">{spec.game}</span>
            </div>
            <p className="truncate text-[11.5px] text-ink-2">{sourceName(source)}</p>
          </div>
        </header>
        {tabbed && <div className="game-tabs" role="tablist" onKeyDown={moveTab}>
          {TABS.map(([id, label]) => (
            <button key={id} role="tab" id={'cheat-tab-' + id} aria-selected={view === id} tabIndex={view === id ? 0 : -1} onClick={() => setView(id)}>{label}</button>
          ))}
        </div>}
        <div className="cheat-body" hidden={!list}>
          <Input value={query} onChange={setQuery} placeholder={t('Buscar dinero, HP, nivel o valor', 'Search money, HP, level or value')} aria-label={t('Buscar variable', 'Search variable')}
            leadingIcon={searchIcon} fieldClassName="h-11 rounded-xl" />
          <div className="cheat-results" ref={scroller}>
            {spec.status && <p role="status" className="mb-2 text-sm font-medium text-ink">{spec.status}</p>}
            {spec.loading ? <p role="status" className="cheat-count">{t('Cargando…', 'Loading…')}</p> : spec.error ? <p role="alert">{spec.error}</p> : <>
              <p className="cheat-count">{filtered.length} {t('resultados', 'results')}</p>
              {filtered.slice(0,limit).map(it => (
                <button className="game-setting game-setting-label" key={it.id} onClick={() => { setField(it); setView('edit'); }}>
                  <RowText title={it.title} detail={it.detail} />
                  <Value it={it} changes={changes} />
                  <Icon name="chevron" size={15} className="text-ink-muted" />
                </button>
              ))}
              {!filtered.length && <p className="pt-3 text-sm text-ink-2">{t('Prueba con otro nombre o con el valor actual en el juego.', 'Try another name or the current value in the game.')}</p>}
              {filtered.length > limit && <Button variant="secondary" className="min-h-11 w-full"
                onClick={() => setLimit(n => n + 60)}>{t('Ver más', 'Show more')}</Button>}
            </>}
          </div>
        </div>
        {list && (count > 0 || spec.canRestore) && <div className="cheat-footer">
          {count > 0 ? <Button variant="primary" className="min-h-11 w-full" onClick={() => setView('apply')}>
            {t('Revisar cambios', 'Review changes')} ({count})
          </Button> : <Button variant="secondary" className="min-h-11 w-full" onClick={() => setView('restore')}>{t('Restaurar copia', 'Restore backup')}</Button>}
        </div>}
        {view === 'sources' && <div className="game-settings" role="tabpanel" aria-labelledby="cheat-tab-sources">
          {spec.sources.map((s,i) => (
            <button key={i} className="game-setting game-setting-label" aria-current={i === spec.selected || undefined} onClick={() => {
              if (i === spec.selected) setView('list');
              else if (count) { setExit(i); setView('discard'); }
              else send({id:'source',index:i});
            }}>
              <Icon name={s.system ? 'settings' : i === 0 ? 'gamepad' : 'folder'} size={18} />
              <span className="min-w-0 flex-1">
                <span className="block break-all text-base">{sourceName(s)}</span>
                <span className="block text-sm">{i === 0 ? t('Cambios en vivo', 'Live changes') :
                  new Date(s.modified).toLocaleString(lang() === 'es' ? 'es-PE' : lang() === 'en' ? 'en-US' : lang(), { dateStyle:'medium', timeStyle:'short' })}</span>
              </span>
              {i === spec.selected && <Icon name="check" className="text-accent" />}
            </button>
          ))}
          {spec.sources.length === 1 && <p className="mt-2 text-sm text-ink-2">{t('Este juego todavía no tiene archivos .sav en Wolfrium.', 'This game has no .sav files in Wolfrium yet.')}</p>}
        </div>}
        {view === 'edit' && <ValueEditor item={field} value={changes[field.id] ?? field.value}
          onCancel={back} onSave={value => {
            const next = { ...changes };
            if (value === field.value) delete next[field.id]; else next[field.id] = value;
            setChanges(next);
            setView('list');
          }} />}
        {confirm && <div className="cheat-page">
          <h2 className="font-semibold">{confirm[0]}</h2>
          <p className="mt-1 text-sm text-ink-2">{confirm[1]}</p>
          {view === 'apply' && fields.filter(it => changes[it.id] != null).map(it => (
            <div className="game-setting game-setting-label" key={it.id}>
              <RowText title={it.title} detail={it.detail} />
              <Value it={it} changes={changes} />
            </div>
          ))}
          <div className="cheat-buttons">
            <Button variant="secondary" onClick={back}>{t('Cancelar', 'Cancel')}</Button>
            <Button variant={view === 'discard' ? 'danger' : 'primary'} onClick={() => {
              if (view === 'apply') send({ id:'apply', changes });
              else if (view === 'restore') send({ id:'restore' });
              else if (typeof exit === 'number') send({ id:'source',index:exit });
              else close({id:exit});
            }}>{confirm[2]}</Button>
          </div>
        </div>}
      </motion.aside>
    </div>
  );
}

function RowText({ title, detail }) {
  return (
    <span className="min-w-0 flex-1">
      <span className="block truncate text-base">{title}</span>
      <span className="block truncate text-sm">{detail}</span>
    </span>
  );
}

function Value({ it, changes }) {
  const next = changes[it.id];
  return next == null ? <span className="game-count cheat-value">{it.value}</span>
    : <span className="game-count cheat-value cheat-changed">{it.value} → {next}</span>;
}
