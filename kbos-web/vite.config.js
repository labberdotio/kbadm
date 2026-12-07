import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// KBOS is served by the Spring Boot app under its context path
// (/llm/kbos/), so the production build lands in the app's static
// resources. In dev, the API paths are proxied to a local backend.
export default defineConfig({
	plugins: [react()],
	base: '/llm/kbos/',
	build: {
		outDir: '../kbadmapp/src/main/resources/static/kbos',
		emptyOutDir: true,
	},
	server: {
		proxy: Object.fromEntries(
			['/llm/api', '/llm/ask', '/llm/load', '/llm/refs'].map((prefix) => [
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