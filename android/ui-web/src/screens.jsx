// The screen types Java can show (WebSheet.java builds them). Menus and the map list are full pages; notices,
// text input and progress are dialogs. Each answers through `reply` (stays open) or `close` (answers and goes away).
// Built with BoardUI components (src/components, MIT) on Wolfrium's layout and palette (orange accent, our neutrals);
// Inter / Inter Display through BoardUI's theme.
import { Fragment, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { motion } from 'motion/react';
import Icon from './Icon.jsx';
import { Button } from '@/components/base/buttons/button';
import { SwitchTrack } from '@/components/base/switch/switch';
import { RadioDot } from '@/components/base/radio/radio';
import { Input as BoardInput } from '@/components/base/input/input';
import { TextareaBase } from '@/components/base/textarea/textarea';
import { Spinner } from '@/components/base/spinner/spinner';
import { ProgressBar } from '@/components/base/progress/progress';
import { Modal, ModalFooter } from '@/components/base/modal/modal';
import { WOLF_URL, pictureUrl } from './wolf.jsx';
import { MENU_ITEMS_CONTAINER } from '@/components/base/dropdown/menu-styles';
import { RiHistoryLine, RiCalendarLine, RiSortAlphabetAsc } from '@remixicon/react';
import MASCOT_PEEK from './assets/mascota-borde.png';
import MASCOT_LYING from './assets/mascota-tumbada.png';
import MASCOT_TEACHER from './assets/mascota-profesora.webp';
import { t } from './i18n.js';
import { FLAGS } from './flags.js';
// The in-game menu's last section ('Herramientas' / 'Tools') shows as a short «More» tab.
const tools = title => title === 'Herramientas' || title === 'Tools';

const cx = (...c) => c.filter(Boolean).join(' ');
const EASE = [0.2, 0.8, 0.2, 1];
const TAP = { scale: 0.97 };

// ---------------------------------------------------------------- page (menus, lists)

/**
 * A full-screen page in the style of Android settings screens: a top bar (back arrow, the game's picture when
 * spec.image is set, the title, and the subtitle on the right) that stays while the content scrolls under it.
 */
function Page({ spec, open, onBack, children }) {
  return (
    <motion.div
      className="page no-scrollbar safe-bottom fixed inset-0 z-10 overflow-y-auto bg-page text-ink"
      // Replacing a page already up (open at mount): no fade-in from transparent, which showed the library for a frame.
      initial={open ? false : { opacity: 0, x: 24 }} animate={open ? { opacity: 1, x: 0 } : { opacity: 0, x: 24 }}
      transition={{ duration: open ? 0.22 : 0.16, ease: EASE }}
    >
      <header className="safe-top safe-x sticky top-0 z-10 bg-page">
        <div className="mx-auto flex min-h-16 max-w-4xl items-center gap-3 py-2 short:min-h-14">
          <motion.button aria-label={t('Volver', 'Back')} onClick={onBack} whileTap={TAP}
            className="-ml-2.5 grid h-11 w-11 shrink-0 place-items-center rounded-xl text-ink active:bg-raised">
            <Icon name="back" size={22} />
          </motion.button>
          {spec.image && <img src={pictureUrl(spec.image)} alt="" className="h-11 w-11 shrink-0 rounded-lg object-cover" />}
          {/* The whole title, on two lines if needed; the subtitle takes what is left on the right. */}
          <h1 className={cx('line-clamp-2 min-w-0 text-xl font-bold leading-tight', spec.subtitle ? 'max-w-[60%] shrink-0' : 'flex-1')}>{spec.title}</h1>
          {spec.subtitle && <p className="min-w-0 flex-1 truncate text-right text-[13px] text-ink-muted">{spec.subtitle}</p>}
        </div>
      </header>
      <div className="safe-x mx-auto max-w-4xl pb-4">{children}</div>
    </motion.div>
  );
}

// ---------------------------------------------------------------- dropdown (BoardUI compact menu)

/**
 * A small menu under the button that opened it (spec.anchor: the button's box in CSS px, `right` measured from
 * the right edge). One option is checked (spec.value); tapping an option closes with its id, tapping outside
 * closes with __dismiss. BoardUI's dropdown panel (menu-styles.ts) with larger rows (48 px, 16 px text) for touch, and a motion fade instead of the
 * react-aria data attributes.
 */
const sortIcons = { played: RiHistoryLine, added: RiCalendarLine, name: RiSortAlphabetAsc };
export function Dropdown({ spec, open, close }) {
  const a = spec.anchor || { bottom: 64, right: 16 };
  const top = Math.max(8, Math.min(a.bottom + 6, window.innerHeight - 232));
  const right = Math.max(8, Math.min(a.right, window.innerWidth - 228));
  return (
    <div className="fixed inset-0 z-100" onClick={() => close({ id: '__dismiss' })}>
      <motion.div role="menu" aria-label={spec.title} onClick={e => e.stopPropagation()}
        style={{ top, right, maxHeight: `calc(100% - ${top + 8}px)`, transformOrigin: 'top right' }}
        initial={{ opacity: 0, scale: 0.95, filter: 'blur(2px)' }}
        animate={open ? { opacity: 1, scale: 1, filter: 'blur(0px)' } : { opacity: 0, scale: 0.95, filter: 'blur(2px)' }}
        transition={{ duration: 0.15, ease: 'easeOut' }}
        className="fixed w-[220px] max-w-[calc(100vw-16px)] overflow-y-auto rounded-2xl border border-border-button-default bg-background-primary-default p-1.5 shadow-dropdown">
        {spec.title && <p className="px-2.5 pb-1 pt-1 text-xs font-semibold text-text-tertiary">{spec.title}</p>}
        <div className={MENU_ITEMS_CONTAINER}>
          {spec.options.map(o => {
            const on = o.id === spec.value;
            const Glyph = sortIcons[o.id];
            return (
              <button key={o.id} role="menuitemradio" aria-checked={on} onClick={() => close({ id: o.id })}
                className={cx('flex min-h-[40px] w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-start text-sm transition-colors active:bg-dropdown-item-hover-background',
                  on ? 'bg-accent/10 font-semibold text-accent' : 'text-text-primary')}>
                {Glyph && <Glyph aria-hidden="true" size={16} className="shrink-0" />}
                <span className="min-w-0 flex-1">{o.label}</span>
                <span className={cx('text-accent', !on && 'invisible')}><Icon name="check" size={16} /></span>
              </button>
            );
          })}
        </div>
      </motion.div>
    </div>
  );
}

// ---------------------------------------------------------------- dialog (notice, input, progress)

/**
 * Dims what is behind (the game or the library) and centers a flat panel. `leaving` fades both out slowly while
 * a wave crosses the panel, then calls onLeft.
 */
export function Dialog({ open, onScrim, leaving, onLeft, panel, scrim, origin, children }) {
  const out = { duration: 0.85, delay: 0.3, ease: 'easeIn' };
  // origin {x, y}: the panel grows out of that point (the button that opened it) and shrinks back into it.
  // Scaling around a point outside the panel carries it there; offsetLeft/Top ignore the scale.
  const panelRef = useRef(null);
  const [pivot, setPivot] = useState(null);
  useLayoutEffect(() => {
    const el = panelRef.current;
    if (!origin || !el) { setPivot(null); return; }
    setPivot(`${origin.x - el.offsetLeft}px ${origin.y - el.offsetTop}px`);
  }, [origin?.x, origin?.y]);
  if (origin) {
    return (
      <motion.div className={cx('safe-dialog fixed inset-0 z-10 flex items-center justify-center', scrim || 'bg-black/50')}
        initial={{ opacity: 0 }} animate={{ opacity: open ? 1 : 0 }} transition={{ duration: open ? 0.2 : 0.26 }}
        onClick={e => { if (e.target === e.currentTarget) onScrim(); }}>
        <motion.div ref={panelRef} role="dialog" aria-modal="true" style={{ transformOrigin: pivot || 'center' }}
          initial={{ opacity: 0, scale: 0.08 }}
          animate={open ? { opacity: 1, scale: 1 } : { opacity: 0, scale: 0.08 }}
          transition={open ? { duration: 0.3, ease: [0.2, 0.9, 0.3, 1] } : { duration: 0.26, ease: [0.5, 0, 0.9, 0.4] }}
          className={panel || 'flex max-h-full w-full max-w-[400px] flex-col overflow-hidden rounded-xl bg-surface text-ink'}>
          {children}
        </motion.div>
      </motion.div>
    );
  }
  return (
    <motion.div className={cx('safe-dialog fixed inset-0 z-10 flex items-center justify-center', scrim || 'bg-black/50')}
      initial={{ opacity: 0 }} animate={{ opacity: open && !leaving ? 1 : 0 }}
      transition={leaving ? out : { duration: open ? 0.18 : 0.3, ease: 'easeOut' }}
      onAnimationComplete={() => { if (leaving) onLeft?.(); }}
      onClick={e => { if (e.target === e.currentTarget && !leaving) onScrim(); }}>
      <motion.div role="dialog" aria-modal="true"
        initial={{ opacity: 0, y: 16 }}
        animate={leaving ? { opacity: 0, y: -12, scale: 0.98 } : open ? { opacity: 1, y: 0, scale: 1 } : { opacity: 0, y: 8, scale: 0.97 }}
        transition={leaving ? out : { duration: open ? 0.22 : 0.3, ease: open ? EASE : 'easeOut' }}
        className={panel || 'flex max-h-full w-full max-w-[400px] flex-col overflow-hidden rounded-xl bg-surface text-ink'}>
        {children}
      </motion.div>
    </motion.div>
  );
}

// Our button styles on BoardUI's Button variants.
const VARIANT = { primary: 'primary', ghost: 'secondary', danger: 'danger' };
// BoardUI's Button takes an icon component; ours are by name.
const iconCache = {};
const named = name => iconCache[name] ||= ({ className }) => <Icon name={name} size={17} className={className} />;

function Buttons({ buttons, stack, onPress }) {
  return (
    <div className={cx('flex flex-wrap gap-2 px-5 pb-4 pt-1 short:px-4 short:pb-3', stack && 'flex-col')}>
      {buttons.map(b => (
        <Button key={b.id} onClick={() => onPress(b.id)} variant={VARIANT[b.style] || 'secondary'}
          leadingIcon={b.icon ? named(b.icon) : undefined}
          className="min-h-11 flex-auto whitespace-nowrap rounded-xl px-4 text-[15px]">
          {b.label}
        </Button>
      ))}
    </div>
  );
}

// ---------------------------------------------------------------- menu rows
// Plain rows on the page (no cards): icon, label with a grey line under it, and the control on the right.

// BoardUI's switch drawing; the whole row is the control.
const Switch = ({ on }) => <SwitchTrack state={{ isSelected: on, isDisabled: false, isFocusVisible: false }} size="md" />;

function RowText({ it, second }) {
  const line = second ?? it.detail;
  return (
    <span className="min-w-0 flex-1">
      <span className={cx('block text-base leading-snug', it.style === 'danger' && 'text-danger')}>{it.label}</span>
      {line && <span className="mt-0.5 block text-sm leading-snug text-ink-muted">{line}</span>}
    </span>
  );
}

const RowIcon = ({ it }) => it.icon
  ? <Icon name={it.icon} size={22} className={it.style === 'danger' ? 'text-danger' : 'text-ink-2'} />
  : null;

// The pressed highlight reaches a little past the text on both sides.
const ROW = '-mx-3 flex w-[calc(100%+1.5rem)] min-h-[64px] items-center gap-4 rounded-xl px-3 py-3 text-left active:bg-surface short:min-h-[54px] short:py-2';

/** The options of a choice row, in a dialog: tapping one picks it and closes. */
/** A language's round flag (the languages setting). */
const Flag = ({ code }) => FLAGS[code]
  ? <svg width="22" height="22" viewBox="0 0 512 512" aria-hidden="true" className="block shrink-0 rounded-full" dangerouslySetInnerHTML={{ __html: FLAGS[code] }} />
  : null;

function Picker({ it, value, pick, cancel }) {
  // The page behind stays still: Android's WebView makes a full-screen scrolling page its root scroller, and a finger on
  // this window scrolled it. Back closes this window, not the page (main.jsx back()).
  const leave = useRef(cancel);
  leave.current = cancel;
  useEffect(() => {
    const back = e => { e.preventDefault(); leave.current(); };
    document.documentElement.classList.add('window-open');
    window.addEventListener('window-back', back);
    return () => {
      document.documentElement.classList.remove('window-open');
      window.removeEventListener('window-back', back);
    };
  }, []);
  return createPortal(
    <Dialog open onScrim={cancel}>
      <h1 className="px-5 pb-2 pt-5 text-lg font-bold">{it.label}</h1>
      <div className="no-scrollbar overflow-y-auto overscroll-contain px-2 pb-3">
        {it.options.map(o => {
          const on = o.id === value;
          return (
            <button key={o.id} onClick={() => pick(o.id)}
              className={cx('flex min-h-[52px] w-full items-center gap-3 rounded-xl px-3 text-left text-base active:bg-raised',
                on && 'font-semibold text-accent')}>
              <RadioDot selected={on} size="md" />
              {it.id === 'language' && <Flag code={o.id} />}
              <span className="flex-1">{o.label}</span>
            </button>
          );
        })}
      </div>
    </Dialog>, document.body);
}

function Row({ it, reply, close }) {
  const [value, setValue] = useState(it.value);
  const [picking, setPicking] = useState(false);

  if (it.kind === 'toggle') {
    return (
      <button role="switch" aria-checked={!!value} className={ROW}
        onClick={() => { const on = !value; setValue(on); reply({ id: it.id, value: on }); }}>
        <RowIcon it={it} /><RowText it={it} /><Switch on={!!value} />
      </button>
    );
  }

  if (it.kind === 'choice') {
    const current = it.options.find(o => o.id === value);
    return (
      <>
        <button className={ROW} onClick={() => setPicking(true)}>
          <RowIcon it={it} /><RowText it={it} />
          {it.id === 'language' && <Flag code={value} />}
          <span className="max-w-[40%] shrink-0 truncate text-sm font-semibold text-accent">{current?.label}</span>
        </button>
        {picking && <Picker it={it} value={value} cancel={() => setPicking(false)}
          pick={id => { setPicking(false); setValue(id); reply({ id: it.id, value: id }); }} />}
      </>
    );
  }

  const tail = it.count != null
    ? <span className={cx('grid h-6 min-w-6 shrink-0 place-items-center rounded-xl px-2 text-xs font-bold',
        it.count ? 'bg-accent text-white' : 'bg-raised text-ink-2')}>{it.count}</span>
    : it.value != null
      ? <span className="shrink-0 text-sm font-semibold text-accent">{it.value}</span>
      : null;
  return (
    <button className={ROW} onClick={() => (it.keepOpen ? reply({ id: it.id }) : close({ id: it.id }))}>
      <RowIcon it={it} /><RowText it={it} />{tail}
    </button>
  );
}

const SECTION = { hidden: { opacity: 0, y: 8 }, shown: { opacity: 1, y: 0, transition: { duration: 0.2, ease: EASE } } };

/** Holding calls `held` (and the tap that ends it does nothing); moving the finger is a scroll. */
function useHold(held) {
  const at = useRef(null), fired = useRef(false);
  const stop = () => { if (at.current) clearTimeout(at.current.timer); at.current = null; };
  useEffect(() => stop, []);
  return {
    onPointerDown: e => { stop(); fired.current = false; if (held) at.current = { x: e.clientX, y: e.clientY, timer: setTimeout(() => { at.current = null; fired.current = true; held(); }, 450) }; },
    onPointerMove: e => { if (at.current && Math.hypot(e.clientX - at.current.x, e.clientY - at.current.y) > 10) stop(); },
    onPointerUp: stop, onPointerCancel: stop, onPointerLeave: stop,
    onContextMenu: e => e.preventDefault(),
    onClickCapture: e => { if (fired.current) { fired.current = false; e.preventDefault(); e.stopPropagation(); } },
  };
}

/** A row that holding selects (sec.select). While selecting, a tap marks it or takes the mark off. */
function SelectRow({ it, on, selecting, toggle, close }) {
  const hold = useHold(selecting ? null : toggle);
  return (
    <button {...hold} role={selecting ? 'checkbox' : undefined} aria-checked={selecting ? on : undefined}
      className={cx(ROW, on && 'bg-accent/10')} onClick={() => (selecting ? toggle() : close({ id: it.id }))}>
      <RowIcon it={it} /><RowText it={it} />
      {selecting && <span className={cx('grid h-6 w-6 shrink-0 place-items-center rounded-full', on ? 'bg-accent text-white' : 'border-2 border-ink-muted/50')}>
        {on && <Icon name="check" size={14} />}</span>}
    </button>
  );
}

/** The bar of a selection, like the library's: leave, how many, all, delete. */
function SelectBar({ text, count, all, remove, leave }) {
  return createPortal(
    <div className="safe-x safe-bottom pointer-events-none fixed inset-x-0 bottom-0 z-20">
      <motion.div initial={{ y: 96, opacity: 0 }} animate={{ y: 0, opacity: 1 }} transition={{ duration: 0.28, ease: EASE }}
        className="pointer-events-auto mx-auto mb-4 flex h-14 max-w-xl items-center rounded-2xl bg-surface pl-1.5 pr-2 text-ink shadow-lg short:mb-2">
        <button aria-label={text.cancel} onClick={leave} className="grid h-11 w-11 shrink-0 place-items-center rounded-xl active:bg-raised"><Icon name="x" size={18} /></button>
        <span aria-live="polite" className="min-w-0 flex-1 truncate text-[15px] font-semibold">{text.count.replace('%1$d', count)}</span>
        <button onClick={all} className="h-11 shrink-0 rounded-xl px-3 text-sm font-semibold active:bg-raised">{text.all}</button>
        <button onClick={remove} className="ml-1 h-10 shrink-0 rounded-xl bg-[#dc2626] px-4 text-sm font-semibold text-white active:opacity-80">{text.delete}</button>
      </motion.div>
    </div>, document.body);
}

export function Menu({ spec, open, reply, close }) {
  const select = spec.sections.find(s => s.select)?.select;
  const rows = select ? spec.sections.flatMap(s => (s.select ? s.items : [])).map(i => i.id).filter(id => id.startsWith(select.prefix)) : [];
  const [marked, setMarked] = useState(() => (select?.marked || []).filter(id => rows.includes(id)));
  const selecting = marked.length > 0;
  const toggle = id => {
    if (!selecting) reply({ id: '__held' }); // the phone's short buzz
    setMarked(m => (m.includes(id) ? m.filter(x => x !== id) : [...m, id]));
  };
  // Back leaves the selection first (main.jsx back()).
  useEffect(() => {
    if (!selecting) return undefined;
    const back = e => { e.preventDefault(); setMarked([]); };
    window.addEventListener('window-back', back);
    return () => window.removeEventListener('window-back', back);
  }, [selecting]);
  const row = (sec, it) => (sec.select && it.id.startsWith(sec.select.prefix)
    ? <SelectRow key={it.id} it={it} on={marked.includes(it.id)} selecting={selecting} toggle={() => toggle(it.id)} close={close} />
    : selecting ? <div key={it.id} inert className="pointer-events-none opacity-40"><Row it={it} reply={reply} close={close} /></div>
    : <Row key={it.id} it={it} reply={reply} close={close} />);
  return (
    <Page spec={spec} open={open} onBack={() => (selecting ? setMarked([]) : close({ id: '__dismiss' }))}>
      <motion.div initial="hidden" animate="shown" transition={{ staggerChildren: 0.04, delayChildren: 0.04 }}
        className={cx(spec.columns ? 'grid items-start gap-x-10 cols:grid-cols-2' : '')}>
        {spec.sections.map((sec, i) => (
          <motion.section key={i} variants={SECTION} className="pb-2">
            {sec.title && <h2 className="pb-1 pt-4 text-[13px] font-semibold text-accent">{sec.title}</h2>}
            {sec.items.map(it => row(sec, it))}
            {/* sec.text: a long text as it is (a licence), selectable. */}
            {sec.text && <pre className="select-text whitespace-pre-wrap break-words pt-2 text-xs leading-relaxed text-ink-2">{sec.text}</pre>}
          </motion.section>
        ))}
      </motion.div>
      {selecting && <div className="h-20" />}
      {selecting && open && <SelectBar text={select} count={marked.length} leave={() => setMarked([])}
        all={() => setMarked(marked.length === rows.length ? [] : rows)} remove={() => close({ id: select.answer, ids: marked })} />}
    </Page>
  );
}

// In-game options only. Reply immediately, but keep each selection when switching tabs.
function DrawerItem({ it, value, change, close }) {
  if (it.kind === 'choice') {
    return (
      <div className="game-setting" role="group" aria-label={it.label} data-setting={it.id}>
        <div className="game-setting-label"><RowIcon it={it} /><RowText it={it} /></div>
        <div className="game-switches">
          {it.options.map(o => (
            <button key={o.id} aria-pressed={o.id === value}
              onClick={() => { if (o.id !== value) change(o.id); }}>
              {o.label}
            </button>
          ))}
        </div>
      </div>
    );
  }
  const toggle = it.kind === 'toggle';
  return (
    <button className="game-setting game-setting-label" data-setting={it.id} role={toggle ? 'switch' : undefined}
      aria-checked={toggle ? !!value : undefined}
      onClick={() => toggle ? change(!value) : close({ id: it.id })}>
      <RowIcon it={it} /><RowText it={it} />
      {toggle ? <Switch on={!!value} /> : <>
        {it.count != null && <span className="game-count">{it.count}</span>}
        <Icon name="chevron" size={15} className="text-ink-muted" />
      </>}
    </button>
  );
}

// Folder names often have no spaces: let them go on to the next line after each _ - or dot.
const breakable = text => String(text ?? '').split(/(?<=[_.-])/).map((part, i) => <Fragment key={i}>{i > 0 && <wbr />}{part}</Fragment>);

export function GameDrawer({ spec, open, reply, close }) {
  const [tab, setTab] = useState(spec.initialTab ?? 0);
  const [values, setValues] = useState({});
  const dismiss = () => close({ id: '__dismiss' });
  const handle = useRef(null);
  const panel = useRef(null);
  useEffect(() => { if (open) panel.current?.focus({ preventScroll: true }); }, [open]);
  const section = spec.sections[tab];
  const tabs = spec.sections.length > 1;
  const moveTab = e => {
    const count = spec.sections.length;
    const next = { ArrowRight: (tab + 1) % count, ArrowLeft: (tab + count - 1) % count,
      Home: 0, End: count - 1 }[e.key];
    if (next == null) return;
    e.preventDefault();
    setTab(next);
    e.currentTarget.children[next].focus();
  };
  const duration = open ? 0.22 : 0.15;
  return (
    <div className="fixed inset-0 z-20 flex justify-end" onKeyDown={e => {
      if (e.key === 'Escape') dismiss();
    }}>
      <motion.div aria-hidden="true" className="absolute inset-0 bg-black/40" onClick={dismiss}
        initial={{ opacity: 0 }} animate={{ opacity: open ? 1 : 0 }} transition={{ duration }} />
      <motion.aside ref={panel} tabIndex={-1} role="dialog" aria-modal="true" aria-labelledby="game-options-title"
        className="game-drawer relative flex min-h-0 flex-col bg-surface text-ink outline-none"
        initial={{ x: '100%' }} animate={{ x: open ? '0%' : '100%' }}
        transition={{ duration, ease: EASE }}>
        <header className="flex shrink-0 items-center gap-3" onPointerDown={e => {
          if (e.isPrimary) handle.current = [e.clientX, e.clientY];
        }} onPointerCancel={() => { handle.current = null; }} onPointerUp={e => {
          const start = handle.current;
          handle.current = null;
          if (start && e.clientX - start[0] > 64 && Math.abs(e.clientY - start[1]) < 36) dismiss();
        }}>
          <img src={pictureUrl(spec.image || 'wolf')} alt="" className="size-8 shrink-0 rounded-lg object-cover" />
          <div className="min-w-0 flex-1">
            <div className="flex flex-wrap items-baseline gap-x-2">
              <h1 id="game-options-title" className="game-title line-clamp-2 min-w-0 text-[15px] font-bold leading-tight">{breakable(spec.title)}</h1>
              {spec.version && <span className="text-xs font-medium text-ink-2">{spec.version}</span>}
            </div>
            <p className="truncate text-[11.5px] text-ink-2">{spec.subtitle}</p>
          </div>
        </header>
        {/* One section (a Kirikiri game without its own menu): nothing to choose, no tabs. */}
        {tabs && <div className="game-tabs" role="tablist" aria-label="Secciones" onKeyDown={moveTab}>
          {spec.sections.map((sec, i) => (
            <button key={i} id={'game-tab-' + i} role="tab" aria-controls="game-settings"
              aria-label={tools(sec.title) ? t('Más herramientas', 'More tools') : sec.title} aria-selected={tab === i} tabIndex={tab === i ? 0 : -1}
              onClick={() => setTab(i)}>
              {tools(sec.title) ? t('Más', 'More') : sec.title}
            </button>
          ))}
        </div>}
        <div key={tab} className="game-settings" id="game-settings" {...(tabs && { role: 'tabpanel', 'aria-labelledby': 'game-tab-' + tab })}>
          {section.items.map(it => (
            <DrawerItem key={it.id} it={it} close={close} value={values[it.id] ?? it.value}
              change={value => {
                setValues(prev => ({ ...prev, [it.id]: value }));
                reply({ id: it.id, value });
              }} />
          ))}
        </div>
      </motion.aside>
    </div>
  );
}

// ---------------------------------------------------------------- list (map explorer)

export function List({ spec, open, close }) {
  const [query, setQuery] = useState('');
  const items = useMemo(() => {
    const q = query.trim().toLowerCase();
    return spec.items.filter(it => !q || String(it.label).toLowerCase().includes(q) || String(it.num ?? '').startsWith(q));
  }, [spec.items, query]);
  return (
    <Page spec={spec} open={open} onBack={() => close({ id: '__dismiss' })}>
      {spec.search && (
        <BoardInput value={query} onChange={setQuery} placeholder={spec.searchHint || t('Buscar', 'Search')} aria-label={spec.searchHint || t('Buscar', 'Search')}
          leadingIcon={named('search')} className="mb-3" fieldClassName="h-12 rounded-xl" />
      )}
      <div className="grid grid-cols-[repeat(auto-fill,minmax(200px,1fr))] gap-1.5">
        {items.map(it => (
          <motion.button key={it.id} onClick={() => close({ id: it.id })} whileTap={TAP}
            className="flex items-center gap-3 rounded-xl bg-surface px-4 py-3 text-left active:bg-raised">
            <span className="w-8 shrink-0 text-sm font-bold tabular-nums text-accent">{it.num ?? ''}</span>
            <span className="line-clamp-2 break-all text-[14px] font-semibold leading-tight">{it.label}</span>
          </motion.button>
        ))}
      </div>
      {items.length === 0 && <div className="py-10 text-center text-sm text-ink-muted">{spec.emptyText || t('Sin resultados', 'No results')}</div>}
    </Page>
  );
}

// ---------------------------------------------------------------- notice

const TONES = {
  error: { icon: 'stop', color: 'text-danger' },
  warning: { icon: 'alert', color: 'text-accent' },
  info: { icon: 'info', color: 'text-accent' },
  success: { icon: 'success', color: 'text-accent tone-success' },
};

/** Centre of spec.origin (a Java anchor in CSS px), or the last tap if it was under 2 s ago (a row in a page). */
function originOf(spec) {
  const a = spec.origin;
  if (a) return { x: (a.left + (window.innerWidth - a.right)) / 2, y: (a.top + a.bottom) / 2 };
  const t = window.__wolfTap;
  return t && performance.now() - t.at < 2000 ? { x: t.x, y: t.y } : null;
}

/** spec.teacher: the fox girl as a teacher (design/mascota, profesora_s3) stands at the right of the panel, pointing at the text. */
function Lesson({ spec, open, close }) {
  return (
    <Dialog open={open} onScrim={() => {}} panel="relative w-full max-w-[400px] rounded-xl bg-surface text-ink sm:max-w-[600px]">
      <img src={MASCOT_TEACHER} alt="" aria-hidden="true"
        className="pointer-events-none mx-auto -mt-16 h-[min(300px,42vh)] select-none sm:absolute sm:bottom-2 sm:right-3 sm:mt-0 sm:h-[min(300px,78vh)]" />
      <div className="flex flex-col justify-center sm:min-h-[min(236px,62vh)] sm:pr-[min(262px,70vh)]">
        <div className="px-5 pb-3 pt-5">
          <h1 className="text-xl font-bold leading-snug">{spec.title}</h1>
          <p className="mt-2 text-[15px] leading-normal text-ink-2">{spec.message}</p>
        </div>
        <Buttons buttons={spec.buttons} onPress={id => close({ id })} />
      </div>
    </Dialog>
  );
}

export function Notice(props) { return props.spec.teacher ? <Lesson {...props} /> : <PlainNotice {...props} />; }

function PlainNotice({ spec, open, close }) {
  const [origin] = useState(() => (spec.wave ? originOf(spec) : null));
  const tone = TONES[spec.tone] || TONES.info;
  const buttons = spec.buttons || [{ id: 'ok', label: t('Aceptar', 'OK'), style: 'primary' }];
  // spec.comment: a box to write in under that title, beside spec.trace. What is written goes with the answer.
  const [comment, setComment] = useState('');
  // A button answers at once; the notice closes with the short fade every dialog uses (no motion effect:
  // the colour wave it used to dissolve into could trigger motion sickness).
  const press = id => close(spec.comment ? { id, comment } : { id });
  const body = (
    <div className="relative flex min-h-0 flex-col overflow-hidden rounded-xl">
      {/* spec.logo: Wolfrium's fox, large in the top right corner of the panel, fading out towards the text. */}
      {spec.logo && (
        <img src={WOLF_URL} alt="" aria-hidden="true"
          className="pointer-events-none absolute -right-3 -top-3 w-40 select-none opacity-30 short:w-28"
          style={{ maskImage: 'linear-gradient(to bottom left, #000 35%, transparent 85%)', WebkitMaskImage: 'linear-gradient(to bottom left, #000 35%, transparent 85%)' }} />
      )}
      <div className="no-scrollbar relative overflow-y-auto px-5 pb-3 pt-5 short:pt-4">
        {/* A picture goes above the title; the tone's icon, beside it (level with its first line). */}
        {spec.image
          && <img src={pictureUrl(spec.image)} alt="" className={cx('mb-3 h-14 w-14 short:mb-2 short:h-11 short:w-11', spec.image === 'wolf' ? 'object-contain' : 'rounded-xl object-cover')} />}
        <div className={cx('mb-2 flex items-start gap-2.5', spec.comment && 'typing:hidden')}>
          {!spec.image && <Icon name={spec.icon || tone.icon} size={24} className={cx('mt-0.5 shrink-0', tone.color)} />}
          <h1 className="min-w-0 text-lg font-bold">{spec.title}</h1>
        </div>
        {spec.message && <p className={cx('whitespace-pre-wrap text-sm leading-normal text-ink-2 [overflow-wrap:anywhere]', spec.comment && 'typing:hidden')}>{spec.message}</p>}
        {spec.mascot && <img src={MASCOT_LYING} alt="" aria-hidden="true" className="pointer-events-none mx-auto mt-3 w-[170px] select-none short:hidden" />}
        {/* What the player writes and what goes with it, side by side (one above the other in portrait), both in full view. */}
        {spec.comment && (
          <div className="mt-3.5 grid gap-x-4 gap-y-3.5 sm:grid-cols-2 typing:mt-0 typing:grid-cols-1">
            <section className="min-w-0">
              <h2 className="mb-1.5 text-[13px] font-semibold text-ink-2">{spec.comment}</h2>
              <TextareaBase value={comment} onChange={e => setComment(e.target.value)} aria-label={spec.comment} maxLength={1000}
                resize="none" className="h-full" fieldClassName="h-[18vh] min-h-24 rounded-xl sm:h-[36vh] sm:max-h-80 typing:h-[calc(100vh-150px)] typing:min-h-11" />
            </section>
            <section className="min-w-0 typing:hidden">
              <h2 className="mb-1.5 text-[13px] font-semibold text-ink-2">{spec.traceLabel}</h2>
              <pre tabIndex={0} aria-label={spec.traceLabel}
                className="h-[30vh] select-text overflow-auto whitespace-pre-wrap break-words rounded-xl bg-raised px-3 py-2.5 text-xs tabular-nums leading-relaxed text-ink-2 sm:h-[36vh] sm:max-h-80">
                {spec.trace}
              </pre>
            </section>
          </div>
        )}
        {spec.trace && !spec.comment && (
          <details open={!!spec.traceOpen} className="mt-4 overflow-hidden rounded-xl bg-raised">
            <summary className="flex items-center gap-2 px-3.5 py-3 text-[13px] font-semibold text-ink-2">
              <Icon name="code" size={15} />{spec.traceLabel || t('Detalles técnicos', 'Technical details')}
            </summary>
            <pre className="max-h-[32vh] select-text overflow-auto whitespace-pre-wrap break-words px-3.5 pb-3 text-xs tabular-nums leading-relaxed text-ink-2">
              {spec.trace}
            </pre>
          </details>
        )}
      </div>
      <div className="relative"><Buttons buttons={buttons} stack={spec.stack} onPress={press} /></div>
    </div>
  );
  return (
    <Dialog open={open} origin={origin} onScrim={() => spec.dismissible !== false && !comment.trim() && close({ id: '__dismiss' })}
      panel={spec.mascot ? 'relative mt-[112px] flex max-h-[calc(100%-112px)] w-full max-w-[400px] flex-col rounded-xl text-ink'
        : spec.comment ? 'flex max-h-full w-full max-w-[400px] flex-col overflow-hidden rounded-xl bg-surface text-ink sm:max-w-[720px]' : undefined}>
      {/* spec.mascot: Wolfrium's fox girl peeking over the top edge, her fingers on the panel (design/mascota, borde_s3). */}
      {spec.mascot && (
        <img src={MASCOT_PEEK} alt="" aria-hidden="true"
          className="pointer-events-none absolute left-1/2 z-10 w-[168px] max-w-none -translate-x-1/2 select-none"
          style={{ bottom: 'calc(100% - 11px)' }} />
      )}
      {spec.wave ? <div className="overflow-hidden rounded-xl bg-surface">{body}</div> : body}
    </Dialog>
  );
}

// ---------------------------------------------------------------- text input

// spec.bytes: the game counts bytes, 'utf8' or 'sjis' (one for Latin letters and half-width kana, two for the rest).
const byteSize = (ch, kind) => {
  const n = ch.codePointAt(0);
  if (kind === 'sjis') return n < 0x80 || (n >= 0xff61 && n <= 0xff9f) ? 1 : 2;
  return n < 0x80 ? 1 : n < 0x800 ? 2 : n < 0x10000 ? 3 : 4;
};
const used = (text, kind) => (kind ? [...text].reduce((n, ch) => n + byteSize(ch, kind), 0) : [...text].length);

export function Input({ spec, open, close, reply }) {
  const [text, setValue] = useState(spec.value ?? '');
  const setText = value => {
    let next = value;
    if (spec.bytes && spec.maxLength > 0) while (used(next, spec.bytes) > spec.maxLength) next = [...next].slice(0, -1).join('');
    setValue(next);
    if (spec.live) reply({ id: 'text', value: next });
  };
  const field = useRef(null);
  const max = spec.maxLength > 0 ? spec.maxLength : 0;
  useEffect(() => {
    const t = setTimeout(() => { field.current?.focus(); field.current?.select(); }, 220);
    return () => clearTimeout(t);
  }, []);
  const press = id => close(id === 'ok' ? { id, value: text } : { id });
  const buttons = [
    ...(spec.cancelable ? [{ id: 'cancel', label: spec.cancelLabel || t('Cancelar', 'Cancel'), style: 'ghost' }] : []),
    { id: 'ok', label: spec.okLabel || t('Aceptar', 'OK'), style: 'primary' },
  ];
  return (
    <Dialog open={open} onScrim={() => {}}>
      <div className="px-5 pb-4 pt-6 short:pt-4">
        <div className="mb-4 flex items-center gap-3">
          <Icon name={spec.icon || 'keyboard'} size={22} className="text-accent" />
          <h1 className="text-xl font-bold">{spec.title}</h1>
        </div>
        {spec.message && <p className="mb-3 text-sm text-ink-2">{spec.message}</p>}
        <BoardInput ref={field} value={text} onChange={setText} maxLength={max || undefined} aria-label={spec.title}
          autoComplete="off" spellCheck={false} onKeyDown={e => { if (e.key === 'Enter') press('ok'); }}
          fieldClassName="h-[52px] rounded-xl"
          trailingAddon={max > 0 ? <span className="pr-3 text-xs tabular-nums text-text-tertiary">{used(text, spec.bytes)}/{max}</span> : undefined} />
      </div>
      <Buttons buttons={buttons} onPress={press} />
    </Dialog>
  );
}

// ---------------------------------------------------------------- progress

// spec.image: the game's picture ('wolf' for Wolfrium's fox). The screen is BoardUI's Modal: the picture, the game's
// name (spec.name, or the name WolfUI.reveal() brings) and the current step over its progress bar, which sweeps while
// the work runs. When Java calls WolfUI.reveal() the bar fills in green, the step becomes «Importado» with a check, and
// an «Aceptar» button appears; it stays until that button, a tap outside or Android's back.
const GREEN_FILL = { '--color-accent-500': 'var(--color-green-500)' };

function DoneCheck() {
  return (
    <motion.span className="grid size-4 shrink-0 place-items-center rounded-full bg-green-500 text-white" aria-hidden="true"
      initial={{ scale: 0 }} animate={{ scale: 1 }} transition={{ type: 'spring', stiffness: 520, damping: 18 }}>
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="3.6" strokeLinecap="round" strokeLinejoin="round" className="size-2.5">
        <motion.path d="M5 12.5l4.5 4.5L19 7.5" initial={{ pathLength: 0 }} animate={{ pathLength: 1 }}
          transition={{ delay: 0.15, duration: 0.28, ease: 'easeOut' }} />
      </svg>
    </motion.span>
  );
}

export function Progress({ spec, open, message, revealed, revealTitle, close }) {
  const [fill, setFill] = useState(0);
  useEffect(() => {
    if (!revealed) return undefined;
    if (!spec.image) { close({ id: 'revealed' }); return undefined; }
    const raf = requestAnimationFrame(() => setFill(100)); // from empty, so the bar visibly fills
    return () => cancelAnimationFrame(raf);
  }, [revealed]);
  const leave = () => { if (revealed) close({ id: 'revealed' }); };
  if (spec.image) {
    const name = revealTitle || spec.name || spec.title;
    return (
      <Modal isOpen={open} onOpenChange={o => { if (!o) leave(); }} isDismissable={revealed} isKeyboardDismissDisabled
        size="sm" aria-label={name} overlayClassName="px-9" className="border-0">
        <div className="flex items-center gap-3 px-4">
          <img src={pictureUrl(spec.image)} alt=""
            className={cx('size-14 shrink-0', spec.image === 'wolf' ? 'object-contain' : 'rounded-xl object-cover')} />
          <div className="min-w-0 flex-1">
            <p className="line-clamp-2 text-title-3-semibold text-text-primary">{name}</p>
            <p className="mt-0.5 flex items-center gap-1.5 text-body-regular text-text-secondary">
              {revealed ? <DoneCheck /> : <Spinner size="xs" className="text-accent-500" aria-hidden />}
              <span className="truncate">{message}</span>
            </p>
          </div>
        </div>
        <div className="px-4 pt-2" style={revealed ? GREEN_FILL : undefined}>
          {revealed
            ? <ProgressBar value={fill} aria-label={message} />
            : <ProgressBar isIndeterminate aria-label={message} />}
        </div>
        {revealed && (
          <motion.div initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: 0.35, duration: 0.25, ease: EASE }}>
            <ModalFooter>
              <Button variant="primary" onClick={leave} className="h-11 w-full rounded-xl text-[15px]">{spec.okLabel || t('Aceptar', 'OK')}</Button>
            </ModalFooter>
          </motion.div>
        )}
      </Modal>
    );
  }
  return (
    <Dialog open={open} onScrim={() => spec.dismissible !== false && close({ id: '__dismiss' })}>
      <div className="px-5 py-5">
        <Spinner size="lg" className="mb-3 text-accent" aria-label={spec.title} />
        <h1 className="mb-1.5 text-lg font-bold">{spec.title}</h1>
        <p className="whitespace-pre-wrap text-sm leading-normal text-ink-2">{message}</p>
        <ProgressBar isIndeterminate aria-label={spec.title} className="mt-4" />
      </div>
    </Dialog>
  );
}

// ---------------------------------------------------------------- toast

export function Toast({ text, show }) {
  return (
    <motion.div initial={false} animate={show ? { opacity: 1, y: 0 } : { opacity: 0, y: 16 }}
      transition={{ duration: 0.18, ease: EASE }} style={{ x: '-50%' }}
      className="pointer-events-none fixed bottom-7 left-1/2 z-20 flex items-center gap-2.5 rounded-xl bg-ink px-4 py-3 text-sm font-semibold text-page">
      <Icon name="check" size={16} className="text-accent" />
      <span>{text}</span>
    </motion.div>
  );
}
