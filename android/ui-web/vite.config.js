import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { viteSingleFile } from 'vite-plugin-singlefile';
import tailwindcss from '@tailwindcss/vite';
import { fileURLToPath } from 'node:url';

// The app opens the page as file:///android_asset/ui/sheet.html. Module scripts fetched from file:// are blocked,
// so everything (JS and CSS) is inlined into that one HTML file.
// The waves library ships its shaders as template strings, which the minifier keeps word for word: drop their comments.
const stripShaderComments = {
  name: 'strip-shader-comments',
  apply: 'build',
  transform(code, id) {
    if (!id.includes('distortion-waves')) return null;
    return code.replace(/`[^`]*`/g, str => str
      .replace(/\/\*[\s\S]*?\*\//g, '')
      .replace(/(^|[;{}\s])\/\/[^\n]*/g, '$1')
      .replace(/\n\s*\n+/g, '\n'));
  },
};

export default defineConfig({
  base: './',
  plugins: [stripShaderComments, react(), tailwindcss(), viteSingleFile()],
  // BoardUI's components import through '@/' (src).
  resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
  build: {
    outDir: '../engine-assets/ui',
    emptyOutDir: true,
    target: ['es2020', 'chrome111'], // Tailwind 4 needs Chrome 111+ (oklch, color-mix); the phone's WebView is 158
    assetsInlineLimit: 1e9,
    rollupOptions: { input: 'sheet.html' },
  },
  server: { port: 5178, strictPort: true },
});
