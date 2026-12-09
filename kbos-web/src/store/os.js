//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

// The OS state: open windows, notifications, session settings and the
// knowledge base list. Everything the shell and the apps share lives
// here; the apps themselves keep their own local state.

import { create } from 'zustand';
import { api } from '../api/client';

const SETTINGS_KEY = 'kbos.settings.v1';
const CHAT_IDS_KEY = 'kbos.chatIds.v1';

function loadChatIds() {
	try {
		return JSON.parse(localStorage.getItem(CHAT_IDS_KEY)) || {};
	} catch( e ) {
		return {};
	}
}

const DEFAULT_SETTINGS = {
	wallpaper: 'aurora',
	accent: 'magenta',
	defaultKb: '',
	// 'dark' or 'light'; the theme lives on the body as a data
	// attribute so the stylesheet can swap its variable palette
	theme: 'dark',
	// where the dock lives: 'bottom', 'left' or 'right'; also on the
	// body as a data attribute, so the stylesheet can place the
	// dock and keep the desktop icons on the opposite side
	dock: 'bottom',
};

function loadSettings() {
	try {
		return {
			...DEFAULT_SETTINGS,
			...JSON.parse(localStorage.getItem(SETTINGS_KEY)),
		};
	} catch( e ) {
		return { ...DEFAULT_SETTINGS };
	}
}

let zTop = 20;
let winSeq = 1;

export const useOS = create((set, get) => ({

	booted: false,
	setBooted: () => set({ booted: true }),

	// true when the backend was unreachable and the demo world is live
	demo: false,
	setDemo: (demo) => set({ demo }),

	kbs: [],
	setKbs: (kbs) => set({ kbs }),

	/**
	 * Re-fetch the knowledge base list from the backend. Anything
	 * that changes the KB set at runtime (the KB Manager creating a
	 * new one) calls this, so every KB picker - the desktop icons,
	 * the launcher, the apps' KB selectors - picks the change up
	 * without a page reload. Demo mode has no backend; keep the
	 * canned list.
	 */
	refreshKbs: async () => {
		if( get().demo ) {
			return;
		}
		try {
			const kbs = await api.listKbs();
			set({ kbs: kbs ?? [] });
		} catch( e ) {
			// keep the list at hand; the caller can surface the error
		}
	},

	settings: loadSettings(),
	saveSettings: (patch) => {
		const settings = { ...get().settings, ...patch };
		try {
			localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings));
		} catch( e ) {
			// private browsing; keep the session-only settings
		}
		set({ settings });
	},

	// ---- chat ids ---------------------------------------------------

	/**
	 * The chat UUIDs the backend reported, one per knowledge base
	 * name. Persisted in localStorage like the settings, so closing
	 * an app window - or reloading the page - does not lose the
	 * conversation: reopening the Agent resumes the same server-side
	 * chat memory instead of starting a fresh one.
	 */
	chatIds: loadChatIds(),

	setChatId: (kb, uuid) => {
		if( !kb || !uuid ) return;
		const chatIds = { ...get().chatIds, [kb]: uuid };
		try {
			localStorage.setItem(CHAT_IDS_KEY, JSON.stringify(chatIds));
		} catch( e ) {
			// private browsing; keep the session-only ids
		}
		set({ chatIds });
	},

	// forget the kb's current chat, so the next question starts a
	// fresh server-side conversation
	clearChatId: (kb) => {
		if( !kb ) return;
		const chatIds = { ...get().chatIds };
		delete chatIds[kb];
		try {
			localStorage.setItem(CHAT_IDS_KEY, JSON.stringify(chatIds));
		} catch( e ) {
			// private browsing; keep the session-only ids
		}
		set({ chatIds });
	},

	// ---- windows ----------------------------------------------------

	windows: [],

	/**
	 * Open an app window. Windows carry an identity key (props.key):
	 * opening the same app+key again refocuses the existing window
	 * instead of stacking duplicates - one Files window per KB, one
	 * Notes window per document, and so on.
	 */
	openWindow: (
		appId,
		props = {}
	) => {

		const { windows } = get();
		const key = props.key ?? '';
		const existing = windows.find(
			(w) => w.appId === appId && w.key === key
		);

		if( existing ) {
			set({
				windows: windows.map((w) =>
					w.id === existing.id
						? { ...w, minimized: false, z: ++zTop, props: { ...w.props, ...props } }
						: w
				),
			});
			return existing.id;
		}

		const n = windows.length;
		const win = {
			id: `win-${winSeq++}`,
			appId,
			key,
			props,
			title: props.title ?? '',
			x: 140 + (n % 7) * 34,
			y: 80 + (n % 7) * 28,
			w: props.w ?? 760,
			h: props.h ?? 500,
			minimized: false,
			maximized: false,
			z: ++zTop,
		};

		set({ windows: [...windows, win] });
		return win.id;

	},

	closeWindow: (id) => set((s) => ({
		windows: s.windows.filter((w) => w.id !== id),
	})),

	// Close every window of one app (the "Close All" icon menu item).
	closeAppWindows: (appId) => set((s) => ({
		windows: s.windows.filter((w) => w.appId !== appId),
	})),

	// ---- the unsaved-changes guard --------------------------------
	//
	// Apps patch their window's `unsaved` flag while there are changes
	// that closing would lose; the close paths go through
	// requestClose/requestCloseApp, which raise the confirmation
	// dialog (the `confirm` record ConfirmDialog renders) instead of
	// closing straight away.

	// The pending confirmation: { title, body, confirmLabel,
	// cancelLabel, onConfirm }, or null when none is showing.
	confirm: null,

	requestConfirm: (opts) => set({ confirm: opts }),

	// Resolve the pending confirmation; the dialog renders it.
	resolveConfirm: (accepted) => {
		const { confirm } = get();
		set({ confirm: null });
		if( accepted ) {
			confirm?.onConfirm?.();
		}
	},

	// Close one window, asking first when it carries unsaved changes.
	requestClose: (id) => {
		const win = get().windows.find((w) => w.id === id);
		if( win?.unsaved ) {
			get().requestConfirm({
				title: 'Unsaved changes',
				body: `"${(win.title ?? '').trim() || 'Untitled'}" has unsaved changes. Close it anyway?`,
				confirmLabel: 'Close',
				onConfirm: () => get().closeWindow(id),
			});
			return;
		}
		get().closeWindow(id);
	},

	// Close every window of one app, asking first when any of them
	// carries unsaved changes.
	requestCloseApp: (appId) => {
		const { windows } = get();
		const unsaved = windows.filter(
			(w) => w.appId === appId && w.unsaved
		);
		if( unsaved.length > 0 ) {
			const n = unsaved.length;
			get().requestConfirm({
				title: 'Unsaved changes',
				body: `${n} ${appId} window${n === 1 ? '' : 's'} ${n === 1 ? 'has' : 'have'} unsaved changes. Close ${n === 1 ? 'it' : 'them'} anyway?`,
				confirmLabel: n === 1 ? 'Close' : 'Close all',
				onConfirm: () => get().closeAppWindows(appId),
			});
			return;
		}
		get().closeAppWindows(appId);
	},

	focusWindow: (id) => set((s) => ({
		windows: s.windows.map((w) =>
			w.id === id ? { ...w, z: ++zTop, minimized: false } : w
		),
	})),

	toggleMinimize: (id) => set((s) => ({
		windows: s.windows.map((w) =>
			w.id === id ? { ...w, minimized: !w.minimized } : w
		),
	})),

	toggleMaximize: (id) => set((s) => ({
		windows: s.windows.map((w) =>
			w.id === id ? { ...w, maximized: !w.maximized, z: ++zTop } : w
		),
	})),

	patchWindow: (id, patch) => set((s) => ({
		windows: s.windows.map((w) =>
			w.id === id ? { ...w, ...patch } : w
		),
	})),

	// ---- notifications ----------------------------------------------

	notifications: [],

	notify: (title, body) => {
		const id = `ntf-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
		set((s) => ({
			notifications: [...s.notifications, { id, title, body }],
		}));
		setTimeout(() => get().dismissNotification(id), 6000);
	},

	dismissNotification: (id) => set((s) => ({
		notifications: s.notifications.filter((n) => n.id !== id),
	})),

	// ---- launcher -----------------------------------------------------

	launcherOpen: false,
	setLauncherOpen: (launcherOpen) => set({ launcherOpen }),

}));

/** The window that owns the keyboard focus right now (highest z). */
export function focusedWindow(
	windows
) {
	let best = null;
	for( const w of windows ) {
		if( w.minimized ) {
			continue;
		}
		if( !best || w.z > best.z ) {
			best = w;
		}
	}
	return best;
}