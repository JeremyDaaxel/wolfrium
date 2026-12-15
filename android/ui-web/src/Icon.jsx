// An icon by name (see icons.js). Plain SVG on a 14x14 grid, drawn in the current text color.
import { ICONS } from './icons.js';

export default function Icon({ name, size = 20, className = '' }) {
  return (
    <svg width={size} height={size} viewBox="0 0 14 14" aria-hidden="true" className={`block shrink-0 ${className}`}
      dangerouslySetInnerHTML={{ __html: ICONS[name] || ICONS.info }} />
  );
}
