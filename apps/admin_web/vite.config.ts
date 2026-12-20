/// <reference types="vitest/config" />
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { defineConfig, type Plugin } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

/**
 * MapLibre 6 resuelve su worker como `new URL('./maplibre-gl-worker.mjs', import.meta.url)`
 * en tiempo de ejecución, así que Vite no lo copia a la build. Se emite junto a los chunks
 * (`assets/`) para que el mapa base cargue también en producción.
 */
function maplibreWorker(): Plugin {
  return {
    name: 'maplibre-worker',
    apply: 'build',
    generateBundle() {
      const file = createRequire(import.meta.url).resolve('maplibre-gl/dist/maplibre-gl-worker.mjs')
      this.emitFile({ type: 'asset', fileName: 'assets/maplibre-gl-worker.mjs', source: readFileSync(file) })
    },
  }
}

export default defineConfig({
  plugins: [react(), tailwindcss(), maplibreWorker()],
  server: { port: 5173 },
  // MapLibre 6 carga su worker con `new URL('./maplibre-gl-worker.mjs', import.meta.url)`;
  // si Vite lo preempaqueta, el worker queda fuera de la ruta y el mapa base no se dibuja (404).
  optimizeDeps: { exclude: ['maplibre-gl'] },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    css: false,
    globals: true,
    env: {
      VITE_SUPABASE_URL: 'http://localhost:54321',
      VITE_SUPABASE_PUBLISHABLE_KEY: 'test-key',
      VITE_API_BASE_URL: 'http://localhost:8080/api/v1',
    },
  },
})
