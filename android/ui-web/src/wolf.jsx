// Wolfrium's fox head, traced from launcher/res/drawable-nodpi/wolficon.png (792×821, the logo of 2026-12-13) into two paths:
// the front ear and the head with the back ear. spec.image === 'wolf' means "use this" (a game without a cover).
import { motion } from 'motion/react';

// The logo is cut by its right edge: the head path runs on past x=792 (traced from a solid column, so the cut
// has no rounded corner or dent) and the viewBox cuts it back.
export const WOLF_PATHS = [
  'M95 63C95 63 124.3 113 133 129C141.7 145 135 136.3 147 159C159 181.7 188.7 237.7 205 265C221.3 292.3 236 313.5 245 323C254 332.5 250.8 325.5 259 322C267.2 318.5 284.7 309 294 302C303.3 295 310.3 287 315 280C319.7 273 319.5 278.3 322 260C324.5 241.7 331.2 187.7 330 170C328.8 152.3 322.3 159.2 315 154C307.7 148.8 322.7 154.2 286 139C249.3 123.8 95 63 95 63Z',
  'M250 0C250 0 257.2 15.7 269 33C280.8 50.3 309.7 86 321 104C332.3 122 333.7 131.7 337 141C340.3 150.3 340.2 151.2 341 160C341.8 168.8 343.2 176.2 342 194C340.8 211.8 336.2 251.7 334 267C331.8 282.3 332 280 329 286C326 292 321.3 297.8 316 303C310.7 308.2 303.8 312.7 297 317C290.2 321.3 293 321.3 275 329C257 336.7 206.8 355.2 189 363C171.2 370.8 174.7 370.7 168 376C161.3 381.3 154.7 387.8 149 395C143.3 402.2 139.2 407.5 134 419C128.8 430.5 121.2 451.5 118 464C114.8 476.5 115.8 475 115 494C114.2 513 119.5 559 113 578C106.5 597 84.7 599.8 76 608C67.3 616.2 69.5 621.2 61 627C52.5 632.8 33 639 25 643C17 647 16.8 645.7 13 651C9.2 656.3 3.7 667.5 2 675C0.3 682.5 1.5 690.2 3 696C4.5 701.8 4.5 702.3 11 710C17.5 717.7 31.8 732.8 42 742C52.2 751.2 57.7 757.5 72 765C86.3 772.5 113.8 782 128 787C142.2 792 146.5 793.3 157 795C167.5 796.7 183.2 797.2 191 797C198.8 796.8 196.7 797.5 204 794C211.3 790.5 217.8 782.7 235 776C252.2 769.3 290.7 759.5 307 754C323.3 748.5 320.2 745.7 333 743C345.8 740.3 369.2 739 384 738C398.8 737 410.2 735.3 422 737C433.8 738.7 441.5 742 455 748C468.5 754 488.8 763.2 503 773C517.2 782.8 530.3 799.2 540 807C549.7 814.8 548.2 822.3 561 820C573.8 817.7 598.8 800.3 617 793C635.2 785.7 658.5 779.2 670 776C681.5 772.8 657.7 774.5 686 774C714.3 773.5 840 773 840 773C840 773 840 287 840 287C840 287 797 292.7 780 287C763 281.3 759.3 268.2 738 253C716.7 237.8 673.5 209.2 652 196C630.5 182.8 631.3 186.8 609 174C586.7 161.2 561.2 142 518 119C474.8 96 387.3 53.7 350 36C312.7 18.3 310.7 19 294 13C277.3 7 250 0 250 0Z'
];
// The logo's colours: orange on the left turning red, then pink towards the lower right.
const GRADIENT = '<linearGradient id="wolf-g" gradientUnits="userSpaceOnUse" x1="120" y1="80" x2="792" y2="821">'
  + '<stop offset="0" stop-color="#ff5f00"/><stop offset=".3" stop-color="#ff7800"/><stop offset=".55" stop-color="#ff4a26"/>'
  + '<stop offset=".8" stop-color="#ff4d5a"/><stop offset="1" stop-color="#ff6a90"/></linearGradient>';

/** The fox as an SVG data URL (for <img> and for sampling into a canvas). */
export const WOLF_URL = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(
  '<svg xmlns="http://www.w3.org/2000/svg" width="792" height="821" viewBox="0 0 792 821"><defs>' + GRADIENT + '</defs>'
  + WOLF_PATHS.map(d => '<path fill="url(#wolf-g)" d="' + d + '"/>').join('') + '</svg>');

/** The picture of a spec: the fox for 'wolf', else the URL as given. */
export const pictureUrl = src => (src === 'wolf' ? WOLF_URL : src);

/**
 * The fox drawing itself: a white outline traces the shape, then the orange fill comes in under it and the
 * outline fades. With `still` it is just the filled fox.
 */
export function WolfMark({ className, still }) {
  if (still) return <img src={WOLF_URL} alt="" className={className} />;
  return (
    <svg viewBox="-8 -8 800 837" className={className} aria-hidden="true">
      <defs dangerouslySetInnerHTML={{ __html: GRADIENT }} />
      {WOLF_PATHS.map((d, i) => (
        <g key={i}>
          <motion.path d={d} fill="url(#wolf-g)" initial={{ opacity: 0 }} animate={{ opacity: 1 }}
            transition={{ delay: 0.45, duration: 0.45, ease: 'easeOut' }} />
          <motion.path d={d} fill="none" stroke="#fff" strokeWidth="7" strokeLinejoin="round" strokeLinecap="round"
            initial={{ pathLength: 0, opacity: 1 }} animate={{ pathLength: 1, opacity: [1, 1, 0] }}
            transition={{ pathLength: { duration: 0.7, ease: 'easeInOut' }, opacity: { duration: 1.1, times: [0, 0.7, 1] } }} />
        </g>
      ))}
    </svg>
  );
}
