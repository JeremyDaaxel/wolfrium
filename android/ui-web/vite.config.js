import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import { viteSingleFile } from 'vite-plugin-singlefile';
import tailwindcss from '@tailwindcss/vite';
import { fileURLToPath } from 'node:url';

// The app opens the page as file:///android_asset/ui/sheet.html. Module scripts fetched from file:// are blocked,
// so everything (JS and CSS) is inlined into that one HTML file.
export default defineConfig({
  base: './',
  plugins: [react(), tailwindcss(), viteSingleFile()],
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
