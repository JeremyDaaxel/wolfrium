/**
 * Wolfrium palette: three colors only — neutral greys, the brand orange and a red for danger — each with a light
 * and a dark value (CSS variables in src/index.css; the "dark" class on <html> switches them).
 * Loaded into Tailwind 4 through `@config` in src/index.css, beside BoardUI's theme (src/styles). The sans font is
 * BoardUI's: Inter (Inter Display at large sizes, through the optical-size axis).
 */
const v = name => `rgb(var(--${name}) / <alpha-value>)`;
export default {
  darkMode: 'class',
  content: ['./sheet.html', './src/**/*.{js,jsx}'],
  theme: {
    extend: {
      screens: { cols: '720px' },
      colors: {
        page: v('page'), surface: v('surface'), raised: v('raised'),
        ink: { DEFAULT: v('ink'), 2: v('ink-2'), muted: v('muted') },
        accent: v('accent'), danger: v('danger'),
      },
      fontFamily: {
        mono: ['ui-monospace', '"Cascadia Mono"', '"Roboto Mono"', 'Consolas', 'monospace'],
      },
      keyframes: {
        slide: { '0%': { transform: 'translateX(-100%)' }, '100%': { transform: 'translateX(260%)' } },
      },
      animation: { slide: 'slide 1.2s ease-in-out infinite' },
    },
  },
  plugins: [],
};
