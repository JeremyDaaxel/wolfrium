import { useEffect, useMemo, useRef, useState } from 'react';
import { motion } from 'motion/react';
import { Button } from '@/components/base/buttons/button';
import { Input } from '@/components/base/input/input';
import Icon from './Icon.jsx';
import { cheatFields, filterFields } from './cheatFields.js';
import { pictureUrl } from './wolf.jsx';
import './cheats.css';

const searchIcon = ({ className }) => <Icon className={className} name="search" size={18} />;
const valid = text => /^-?\d+$/.test(text) && Number(text) >= -2147483648 && Number(text) <= 2147483647;
const sourceName = s => s.system ? 'Sistema · ' + s.name : s.name;

function ValueEditor({ item, value, onSave, onCancel }) {
  const [input, setInput] = useState(String(value));
  const field = useRef(null);
  const ok = valid(input.trim());
  const submit = () => { if (ok) onSave(Number(input)); };
  useEffect(() => { field.current?.focus(); field.current?.select(); }, []);
  return (
    <div className="cheat-page">
      <h2 className="font-semibold">{item.title}</h2>
      <p className="mb-3 text-sm text-ink-2">{item.detail} · Actual {item.value}</p>
      <div className="flex items-center gap-2">
        <Input ref={field} aria-label="Nuevo valor" value={input} onChange={setInput} inputMode="numeric"
          autoComplete="off" onKeyDown={e => { if (e.key === 'Enter') submit(); }}
          className="min-w-0 flex-1" fieldClassName="h-12 rounded-xl" />
        <Button variant="secondary" className="min-h-12 min-w-12" aria-label="Cambiar signo"
          onClick={() => setInput(input.startsWith('-') ? input.slice(1) : '-' + input)}>±</Button>
      </div>
      {!ok && <p role="alert" className="mt-2 text-sm text-danger">Introduce un entero entre −2147483648 y 2147483647.</p>}
      <div className="cheat-buttons">
        <Button variant="secondary" onClick={onCancel}>Cancelar</Button>
        <Button variant="primary" disabled={!ok} onClick={submit}>Aceptar</Button>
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
    if (view !== 'list') setView('list');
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
  const confirm = {
    restore: ['Restaurar copia', 'El archivo volverá al estado anterior a la última edición. Su versión actual quedará como copia.', 'Restaurar'],
    discard: ['Descartar cambios', 'Quedan cambios sin aplicar.', 'Descartar'],
    apply: [live ? 'Aplicar a la partida' : 'Guardar cambios', live ? 'Los cambios entrarán en vigor al volver al juego. Guarda desde el juego para conservarlos.'
      : (source.system ? 'Este archivo puede afectar a todas las ranuras. ' : '') + 'Se guardará una copia del archivo anterior. Carga la partida editada antes de volver a guardar desde el juego.', live ? 'Aplicar' : 'Guardar'],
  }[view];
  return (
    <div className="fixed inset-0 z-20 flex justify-start bg-black/40" onKeyDown={e => { if (e.key === 'Escape') back(); }}
      onClick={e => { if (e.target === e.currentTarget) list ? leave('__dismiss') : back(); }}>
      <motion.aside ref={drawer} role="dialog" aria-modal="true" aria-label="Cheats"
        className="game-drawer cheat-drawer relative flex min-h-0 flex-col bg-surface text-ink"
        initial={{ x: '-100%' }} animate={{ x: open ? '0%' : '-100%' }} transition={{ duration: open ? .2 : .15 }}>
        <header className="flex shrink-0 items-center gap-3">
          {view === 'list'
            ? <img src={pictureUrl(spec.image || 'wolf')} alt="" className="size-10 shrink-0 rounded-xl object-cover" />
            : <button aria-label="Volver" className="-ml-2 grid size-10 shrink-0 place-items-center rounded-xl active:bg-raised" onClick={back}>
                <Icon name="back" size={20} />
              </button>}
          <div className="min-w-0 flex-1">
            <div className="flex flex-wrap items-baseline gap-x-2">
              <h1 className="text-lg font-bold leading-tight">Cheats</h1>
              <span className="truncate text-xs font-medium text-ink-2">{spec.game}</span>
            </div>
            <button className="cheat-source" onClick={() => setView('sources')} disabled={!list}
              aria-label={'Elegir partida, ' + source.name}>
              <span className="truncate">{sourceName(source)}</span>
              {list && <Icon name="chevron" size={14} className="rotate-90" />}
            </button>
          </div>
          <button aria-label="Cerrar trucos" className="game-close" onClick={() => leave('__dismiss')}><Icon name="x" size={18} /></button>
        </header>
        <div className="cheat-body" hidden={!list}>
          <Input value={query} onChange={setQuery} placeholder="Buscar dinero, HP, nivel o valor" aria-label="Buscar variable"
            leadingIcon={searchIcon} fieldClassName="h-11 rounded-xl" />
          <div className="cheat-results" ref={scroller}>
            {spec.status && <p role="status" className="mb-2 text-sm font-medium text-ink">{spec.status}</p>}
            {spec.error ? <p role="alert">{spec.error}</p> : <>
              <p className="pt-2 text-xs text-ink-2">{filtered.length} resultados</p>
              {filtered.slice(0,limit).map(it => (
                <button className="cheat-row" key={it.id} onClick={() => { setField(it); setView('edit'); }}>
                  <span className="min-w-0 flex-1">
                    <span className="block truncate font-medium">{it.title}</span>
                    <span className="block truncate text-xs text-ink-2">{it.detail}</span>
                  </span>
                  <span className="cheat-value">{changes[it.id] != null ? itemChange(it,changes) : it.value}</span>
                </button>
              ))}
              {!filtered.length && <p className="pt-3 text-sm text-ink-2">Prueba con otro nombre o con el valor actual en el juego.</p>}
              {filtered.length > limit && <Button variant="secondary" className="min-h-11 w-full"
                onClick={() => setLimit(n => n + 60)}>Ver más</Button>}
            </>}
          </div>
        </div>
        {list && (count > 0 || spec.canRestore) && <div className="cheat-footer">
          {count > 0 ? <Button variant="primary" className="min-h-11 w-full" onClick={() => setView('apply')}>
            Revisar cambios ({count})
          </Button> : <Button variant="secondary" className="min-h-11 w-full" onClick={() => setView('restore')}>Restaurar copia</Button>}
        </div>}
        {view === 'sources' && <div className="cheat-page">
          <h2 className="font-semibold">Elegir partida</h2>
          {spec.sources.map((s,i) => (
            <button key={i} className="cheat-row" onClick={() => {
              if (i === spec.selected) setView('list');
              else if (count) { setExit(i); setView('discard'); }
              else send({id:'source',index:i});
            }}>
              <Icon name={s.system ? 'settings' : i === 0 ? 'gamepad' : 'folder'} size={20} />
              <span className="min-w-0 flex-1">
                <span className="block break-all font-medium">{sourceName(s)}</span>
                <span className="block text-xs text-ink-2">{i === 0 ? 'Cambios en vivo' :
                  new Date(s.modified).toLocaleString('es-PE', { dateStyle:'medium', timeStyle:'short' })}</span>
              </span>
              {i === spec.selected && <Icon name="check" className="text-accent" />}
            </button>
          ))}
          {spec.sources.length === 1 && <p className="mt-2 text-sm text-ink-2">Este juego todavía no tiene archivos .sav en Wolfrium.</p>}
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
            <div className="cheat-row" key={it.id}>
              <span className="min-w-0 flex-1">{it.title}<span className="block text-xs text-ink-2">{it.detail}</span></span>
              <span className="cheat-value">{itemChange(it,changes)}</span>
            </div>
          ))}
          <div className="cheat-buttons">
            <Button variant="secondary" onClick={back}>Cancelar</Button>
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

function itemChange(it,changes) {
  return <><span className="text-ink-2">{it.value} → </span>{changes[it.id]}</>;
}
