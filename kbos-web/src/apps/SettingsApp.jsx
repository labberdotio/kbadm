//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useOS } from '../store/os';
import { WALLPAPERS } from './registry';

const ACCENTS = [
	{ id: 'ubuntu', label: 'Ubuntu' },
	{ id: 'magenta', label: 'Magenta' },
	{ id: 'violet', label: 'Violet' },
	{ id: 'teal', label: 'Teal' },
	{ id: 'amber', label: 'Amber' },
	{ id: 'rose', label: 'Rose' },
];

const THEMES = [
	{ id: 'light', label: 'Light' },
	{ id: 'dark', label: 'Dark' },
];

const DOCKS = [
	{ id: 'bottom', label: 'Bottom' },
	{ id: 'left', label: 'Left' },
	{ id: 'right', label: 'Right' },
];

/**
 * Settings: the session (default knowledge base for the chat), the
 * look and feel (wallpaper, accent) and a read-only view of the
 * configured knowledge bases. Everything here is stored in this
 * browser only.
 */
export default function SettingsApp() {

	const kbs = useOS((s) => s.kbs);
	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const saveSettings = useOS((s) => s.saveSettings);

	return (
		<div className="app settings">
			<h2>Settings</h2>
			<p className="settings-note">
				Everything is stored in this browser only.
				{demo && ' KBOS is running in demo mode.'}
			</p>

			<h3>Session</h3>
			<div className="settings-row">
				<label htmlFor="default-kb">Default knowledge base</label>
				<select
					id="default-kb"
					value={settings.defaultKb}
					onChange={(e) => saveSettings({ defaultKb: e.target.value })}
				>
					<option value="">(server default)</option>
					{kbs.map((k) => (
						<option key={k.name} value={k.name}>{k.name}</option>
					))}
				</select>
				<span className="settings-hint">
					Used by new terminals and the chat pill in the menu bar.
				</span>
			</div>

			<h3>Theme</h3>
			<div className="settings-themes">
				{THEMES.map((t) => (
					<button
						key={t.id}
						className={`settings-theme ${
							(settings.theme ?? 'dark') === t.id ? 'active' : ''
						}`}
						onClick={() => saveSettings({ theme: t.id })}
					>
						{t.label}
					</button>
				))}
			</div>

			<h3>Dock</h3>
			<div className="settings-themes">
				{DOCKS.map((d) => (
					<button
						key={d.id}
						className={`settings-theme ${
							(settings.dock ?? 'bottom') === d.id ? 'active' : ''
						}`}
						onClick={() => saveSettings({ dock: d.id })}
					>
						{d.label}
					</button>
				))}
			</div>
			<p className="settings-hint">
				Desktop icons keep the opposite edge when the dock
				is on a side.
			</p>

			<h3>Wallpaper</h3>
			<div className="settings-wallpapers">
				{WALLPAPERS.map((w) => (
					<button
						key={w.id}
						className={`settings-wallpaper ${settings.wallpaper === w.id ? 'active' : ''}`}
						style={{ backgroundImage: `url("${w.url}")` }}
						onClick={() => saveSettings({ wallpaper: w.id })}
					>
						{w.label}
					</button>
				))}
			</div>

			<h3>Accent</h3>
			<div className="settings-accents">
				{ACCENTS.map((a) => (
					<button
						key={a.id}
						className={`settings-accent accent-dot-${a.id} ${settings.accent === a.id ? 'active' : ''}`}
						title={a.label}
						onClick={() => saveSettings({ accent: a.id })}
					/>
				))}
			</div>

			<h3>Knowledge bases</h3>
			{demo && (
				<p className="settings-hint">
					Demo knowledge bases — the backend list appears when the
					kbadm app is reachable.
				</p>
			)}
			<table className="settings-kbs">
				<thead>
					<tr>
						<th>Name</th>
						<th>Endpoint</th>
						<th>Vector store</th>
						<th>Splitter</th>
					</tr>
				</thead>
				<tbody>
					{kbs.map((k) => (
						<tr key={k.name}>
							<td>{k.name}</td>
							<td>{k.endpoint ?? ''}</td>
							<td>{k.vectorstore ?? ''}</td>
							<td>{k.textsplitter ?? ''}</td>
						</tr>
					))}
				</tbody>
			</table>
		</div>
	);

}