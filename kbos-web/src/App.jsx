//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect } from 'react';
import { useOS } from './store/os';
import { api } from './api/client';
import { demoKbs } from './api/demo';
import { APPS, WALLPAPERS } from './apps/registry';
import BootScreen from './components/BootScreen';
import Desktop from './components/Desktop';
import WindowFrame from './components/Window';
import Notifications from './components/Notifications';
import Launcher from './components/Launcher';
import ConfirmDialog from './components/ConfirmDialog';

export default function App() {

	const booted = useOS((s) => s.booted);
	const setBooted = useOS((s) => s.setBooted);
	const windows = useOS((s) => s.windows);
	const settings = useOS((s) => s.settings);
	const setKbs = useOS((s) => s.setKbs);
	const setDemo = useOS((s) => s.setDemo);
	const notify = useOS((s) => s.notify);

	// Look for the backend once at boot; fall back to the demo world
	// when it is not reachable so the desktop is always explorable.
	useEffect(() => {
		api.listKbs()
			.then((kbs) => {
				setDemo(false);
				setKbs(kbs ?? []);
			})
			.catch(() => {
				setDemo(true);
				setKbs(demoKbs);
				notify(
					'Running in demo mode',
					'The kbadm backend is not reachable, so KBOS grew its own little world. Knowledge bases, documents and the chat are simulated.'
				);
			});
	}, [setKbs, setDemo, notify]);

	// Wallpaper, accent, light/dark and the dock side follow the
	// session settings. The wallpaper itself is a bundled SVG scene,
	// handed to the CSS as an image; the theme and the dock are data
	// attributes the stylesheet swaps its layout and palette on.
	useEffect(() => {
		const w = WALLPAPERS.find((x) => x.id === settings.wallpaper) ?? WALLPAPERS[0];
		document.body.dataset.wallpaper = settings.wallpaper;
		document.body.dataset.accent = settings.accent;
		document.body.dataset.theme = settings.theme === 'light' ? 'light' : 'dark';
		document.body.dataset.dock = ['left', 'right'].includes(settings.dock)
			? settings.dock
			: 'bottom';
		document.body.style.setProperty('--wallpaper-url', `url("${w.url}")`);
	}, [settings]);

	// Global shortcuts: Ctrl+Space toggles the launcher, Escape
	// closes it, and any key leaves the boot screen. The ?booted query
	// parameter skips the boot screen (for testing/deep links).
	useEffect(() => {
		if( new URLSearchParams(location.search).has('booted') ) {
			setBooted();
		}

		const onKey = (e) => {
			if( !booted ) {
				setBooted();
				return;
			}
			if( e.ctrlKey && e.code === 'Space' ) {
				e.preventDefault();
				const s = useOS.getState();
				s.setLauncherOpen(!s.launcherOpen);
			} else if( e.key === 'Escape' ) {
				useOS.getState().setLauncherOpen(false);
			}
		};

		window.addEventListener('keydown', onKey);
		return () => window.removeEventListener('keydown', onKey);

	}, [booted, setBooted]);

	if( !booted ) {
		return <BootScreen />;
	}

	return (
		<div className="desktop" onContextMenu={(e) => e.preventDefault()}>
			<Desktop />
			{windows.map((win) => {
				const def = APPS[win.appId];
				if( !def || win.minimized ) {
					return null;
				}
				const View = def.component;
				return (
					<WindowFrame key={win.id} win={win} def={def}>
						<View win={win} />
					</WindowFrame>
				);
			})}
			<Notifications />
			<Launcher />
			<ConfirmDialog />
		</div>
	);

}