//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect, useState } from 'react';
import {
	Folder as FolderIcon,
	Storage as StorageIcon,
	ArrowDropDown as CaretIcon,
	Search as SearchIcon,
} from '@mui/icons-material';
import { useOS, focusedWindow } from '../store/os';
import { APPS, APP_ORDER, WALLPAPERS } from '../apps/registry';
import IconTile from './IconTile';
import Clock from './Clock';
import ContextMenu from './ContextMenu';

/**
 * The desktop surface: menu bar on top, app + knowledge base icons in
 * a column on the left, the dock at the bottom centre, and a
 * right-click context menu.
 */
export default function Desktop() {

	const windows = useOS((s) => s.windows);
	const kbs = useOS((s) => s.kbs);
	const settings = useOS((s) => s.settings);
	const openWindow = useOS((s) => s.openWindow);
	const focusWindow = useOS((s) => s.focusWindow);
	const toggleMinimize = useOS((s) => s.toggleMinimize);
	const closeAppWindows = useOS((s) => s.closeAppWindows);
	const saveSettings = useOS((s) => s.saveSettings);
	const setLauncherOpen = useOS((s) => s.setLauncherOpen);

	const [menu, setMenu] = useState(null);
	const [iconMenu, setIconMenu] = useState(null);

	const focused = focusedWindow(windows);
	const activeApp = focused ? APPS[focused.appId] : null;

	const openApp = (appId) => openWindow(appId);

	// A fresh identity so "New Window" always stacks another window
	// instead of refocusing the one that already exists.
	const newWindowKey = (prefix) => `${prefix}-${Date.now()}`;

	// The viewport clamping lives in ContextMenu, which measures the
	// rendered menu before placing it next to the icon.
	const showIconMenu = (e, target) => {
		e.preventDefault();
		e.stopPropagation();
		setIconMenu({
			...target,
			x: e.clientX,
			y: e.clientY,
		});
	};

	const closeIconMenu = () => setIconMenu(null);

	/** The menu entries that make sense for the right-clicked icon. */
	const iconMenuItems = () => {

		if( !iconMenu ) {
			return [];
		}

		if( iconMenu.kind === 'kb' ) {
			return [
				{
					label: 'Open',
					action: () =>
						openWindow('files', { kb: iconMenu.id, key: iconMenu.id }),
				},
				{
					label: 'New Window',
					action: () =>
						openWindow('files', {
							kb: iconMenu.id,
							key: newWindowKey(`files:${iconMenu.id}`),
						}),
				},
				{
					label: `Ask ${iconMenu.id}`,
					action: () =>
						openWindow('terminal', {
							kb: iconMenu.id,
							key: `chat:${iconMenu.id}`,
						}),
				},
			];
		}

		// an application icon
		const open = windows.filter((w) => w.appId === iconMenu.id);
		const items = [];
		if( open.length === 0 ) {
			items.push({
				label: 'Open',
				action: () => openWindow(iconMenu.id),
			});
		} else {
			items.push({
				label: 'New Window',
				action: () =>
					openWindow(iconMenu.id, {
						key: newWindowKey(iconMenu.id),
					}),
			});
			items.push({
				label: 'Close All',
				action: () => closeAppWindows(iconMenu.id),
			});
		}
		return items;

	};

	const nextWallpaper = () => {
		const index = WALLPAPERS.findIndex((w) => w.id === settings.wallpaper);
		const next = WALLPAPERS[(index + 1) % WALLPAPERS.length];
		saveSettings({ wallpaper: next.id });
	};

	const onDesktopContextMenu = (e) => {
		e.preventDefault();
		setMenu({ x: e.clientX, y: e.clientY });
	};

	const desktopMenuItems = [
		{
			label: 'Next wallpaper',
			action: nextWallpaper,
		},
		{
			label: 'Open launcher',
			shortcut: 'Ctrl+Space',
			action: () => setLauncherOpen(true),
		},
		{
			label: 'Settings',
			action: () => openApp('settings'),
		},
		{
			label: 'Guide',
			action: () => openApp('guide'),
		},
	];

	return (
		<div className="desktop-layer" onContextMenu={onDesktopContextMenu}>

			<div className="menubar">
				<span className="menubar-logo">◈</span>
				<span className="menubar-os">KBOS</span>
				<span className="menubar-app">{activeApp?.label ?? 'Desktop'}</span>
				<span className="menubar-spacer" />
				<button
					className="menubar-search"
					title="Launcher (Ctrl+Space)"
					onClick={() => setLauncherOpen(true)}
				>
					<SearchIcon fontSize="small" />
				</button>
				<span className="menubar-pill">
					✦ {settings.defaultKb || 'kbos'}
				</span>
				<Clock format="menu" />
			</div>

			<div className="desktop-icons">
				{APP_ORDER.map((appId) => (
					<div
						key={appId}
						className="desktop-icon"
						onDoubleClick={() => openApp(appId)}
						onContextMenu={(e) =>
							showIconMenu(e, { kind: 'app', id: appId })
						}
					>
						<IconTile icon={APPS[appId].icon} size="desktop" />
						<span className="desktop-icon-label">{APPS[appId].label}</span>
					</div>
				))}
				<div className="desktop-divider" />
				{kbs.map((kb) => (
					<div
						key={kb.name}
						className="desktop-icon"
						title={`Open the ${kb.name} knowledge base`}
						onDoubleClick={() => openWindow('files', { kb: kb.name, key: kb.name })}
						onContextMenu={(e) =>
							showIconMenu(e, { kind: 'kb', id: kb.name })
						}
					>
						<IconTile icon={{ glyph: <StorageIcon fontSize="inherit" />, tone: 'drive' }} size="desktop" />
						<span className="desktop-icon-label">{kb.name}</span>
					</div>
				))}
			</div>

			<div className="dock">
				{APP_ORDER.map((appId) => {
					const running = windows.some((w) => w.appId === appId);
					return (
						<button
							key={appId}
							className={`dock-item ${running ? 'running' : ''}`}
							title={APPS[appId].label}
							onContextMenu={(e) =>
								showIconMenu(e, { kind: 'app', id: appId })
							}
							onClick={() => {
								const open = windows.filter((w) => w.appId === appId);
								if( open.length === 1 && !open[0].minimized ) {
									toggleMinimize(open[0].id);
								} else if( open.length > 0 ) {
									focusWindow(open[0].id);
								} else {
									openApp(appId);
								}
							}}
						>
							<IconTile icon={APPS[appId].icon} size="dock" />
							{running && <span className="dock-dot" />}
						</button>
					);
				})}
			</div>

			{menu && (
				<ContextMenu
					x={menu.x}
					y={menu.y}
					items={desktopMenuItems}
					onClose={() => setMenu(null)}
				/>
			)}

			{iconMenu && (
				<ContextMenu
					x={iconMenu.x}
					y={iconMenu.y}
					items={iconMenuItems()}
					onClose={closeIconMenu}
				/>
			)}

		</div>
	);

}
