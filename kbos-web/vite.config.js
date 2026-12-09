import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// KBOS is served by the Spring Boot app under its context path
// (/llm/kbos/), so the production build lands in the app's static
// resources. In dev, the API paths are proxied to a local backend.
export default defineConfig({
	plugins: [react()],
	resolve: {
		// monaco-vim's package exports point its "browser" condition at
		// a UMD bundle whose require() of monaco-editor does not
		// resolve through the exports map, so the import is pinned to
		// the package's ESM build. That build's deep monaco-editor
		// imports double-prefix through monaco's own exports map
		// ("./*" -> "./esm/vs/*.js"), which the dev resolver rejects,
		// so they are pinned to their files as well.
		alias: [
			{
				find: /^monaco-vim$/,
				replacement: fileURLToPath(
					new URL('./node_modules/monaco-vim/dist/index.mjs', import.meta.url)
				),
			},
			{
				find: /^monaco-editor\/esm\/vs\/(.*)$/,
				replacement: fileURLToPath(
					new URL('./node_modules/monaco-editor/esm/vs/', import.meta.url)
				) + '$1.js',
			},
		],
	},
	optimizeDeps: {
		// ...and it is kept out of esbuild's pre-bundling as well: it
		// is a single ESM file, and Vite's own resolver handles its
		// monaco-editor imports the same way the production build does
		exclude: ['monaco-vim'],
	},
	base: '/llm/kbos/',
	build: {
		outDir: '../kbadmapp/src/main/resources/static/kbos',
		emptyOutDir: true,
	},
	server: {
		proxy: Object.fromEntries(
			[
				'/llm/api',
				'/llm/ask',
				'/llm/load',
				'/llm/refs',
				// the Import app's upload endpoint
				'/llm/import',
				// the Scan app's image upload endpoint
				'/llm/scan',
			].map((prefix) => [
				prefix,
				{
					target: 'http://localhost:8080',
					changeOrigin: true,
					// Fail fast with a clean 502 when the backend is down
					// instead of hanging, so KBOS can fall back to demo
					// mode immediately.
					configure: (proxy) => {
						proxy.on('error', (err, req, res) => {
							if( res && !res.headersSent && res.writeHead ) {
								res.writeHead(502, {
									'Content-Type': 'application/json',
								});
							}
							res?.end(
								JSON.stringify({
									message: `backend unreachable: ${err.code ?? err.message}`,
								})
							);
						});
					},
				},
			])
		),
	},
});