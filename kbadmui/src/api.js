/*
 * Small fetch helper for the kbadm REST API: prefixes the configured
 * knowledge-base service base URL and turns non-2xx responses into
 * errors with the server's message when there is one.
 */

import { resolveKbBaseUrl } from './config';

export function kbUrl(path) {
	const base = resolveKbBaseUrl().replace(/\/+$/, '');
	return `${base}${path}`;
}

export async function fetchJson(url, options) {
	let response;
	try {
		response = await fetch(url, options);
	} catch (error) {
		if (error.name === 'AbortError') throw error;
		throw new Error(`network error (${error.message})`);
	}
	if (!response.ok) {
		const body = await response.text().catch(() => '');
		let detail = '';
		try {
			const parsed = JSON.parse(body);
			detail = parsed && (parsed.error || parsed.message) ? ` \u2013 ${parsed.error || parsed.message}` : '';
		} catch {
			if (body) detail = ` \u2013 ${body.slice(0, 200)}`;
		}
		throw new Error(`${response.status} ${response.statusText}${detail}`);
	}
	if (response.status === 204) return null;
	return response.json();
}