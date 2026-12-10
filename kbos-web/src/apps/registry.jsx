//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import {
	AutoStories as AutoStoriesIcon,
	CalendarMonth as CalendarMonthIcon,
	ChatBubble as ChatBubbleIcon,
	Code as CodeIcon,
	Dns as DnsIcon,
	EditNote as EditNoteIcon,
	CloudUpload as CloudUploadIcon,
	DocumentScanner as ScanIcon,
	Folder as FolderIcon,
	Keyboard as KeyboardIcon,
	LibraryAdd as LibraryAddIcon,
	PendingActions as PendingActionsIcon,
	Settings as SettingsIcon,
	SmartToy as SmartToyIcon,
	Terminal as TerminalIcon,
} from '@mui/icons-material';

import FilesApp from './FilesApp';
import NotesApp from './NotesApp';
import EditorApp from './EditorApp';
import VmaxApp from './VmaxApp';
import TerminalApp from './TerminalApp';
import AgentApp from './AgentApp';
import MessagesApp from './MessagesApp';
import CalendarApp from './CalendarApp';
import KbmgrApp from './KbmgrApp';
import NewKbApp from './NewKbApp';
import ImportApp from './ImportApp';
import ScanApp from './ScanApp';
import JobsApp from './JobsApp';
import SettingsApp from './SettingsApp';
import GuideApp from './GuideApp';
import aurora from '../assets/wallpapers/aurora.svg';
import horizon from '../assets/wallpapers/horizon.svg';
import kaleido from '../assets/wallpapers/kaleido.svg';
import cells from '../assets/wallpapers/cells.svg';
import drift from '../assets/wallpapers/drift.svg';
import dusk from '../assets/wallpapers/dusk.svg';
import duskHaze from '../assets/wallpapers/dusk-haze.svg';
import duskRidge from '../assets/wallpapers/dusk-ridge.svg';
import synth from '../assets/wallpapers/synth.svg';
import synthHaze from '../assets/wallpapers/synth-haze.svg';
import synthNight from '../assets/wallpapers/synth-night.svg';

// The installed applications, in dock order. Each app is a component
// receiving the window record as `win`; `props.key` is the window
// identity so opening the same thing twice refocuses instead of
// stacking.

export const APPS = {

	files: {
		label: 'Files',
		icon: { glyph: <FolderIcon fontSize="inherit" />, tone: 'charcoal' },
		component: FilesApp,
	},

	notes: {
		label: 'Notes',
		icon: { glyph: <EditNoteIcon fontSize="inherit" />, tone: 'charcoal' },
		component: NotesApp,
	},

	// Monaco is only fetched when the app first opens, so importing
	// it here stays cheap
	editor: {
		label: 'Editor',
		icon: { glyph: <CodeIcon fontSize="inherit" />, tone: 'charcoal' },
		component: EditorApp,
	},

	// Vmax is Monaco with vim keybindings on top; like the Editor
	// app, Monaco and the bindings are only fetched on first open
	vmax: {
		label: 'Vmax',
		icon: { glyph: <KeyboardIcon fontSize="inherit" />, tone: 'charcoal' },
		component: VmaxApp,
	},

	terminal: {
		label: 'Terminal',
		icon: { glyph: <TerminalIcon fontSize="inherit" />, tone: 'charcoal' },
		component: TerminalApp,
	},

	agent: {
		label: 'Agent',
		icon: { glyph: <SmartToyIcon fontSize="inherit" />, tone: 'charcoal' },
		component: AgentApp,
	},

	messages: {
		label: 'Messages',
		icon: { glyph: <ChatBubbleIcon fontSize="inherit" />, tone: 'charcoal' },
		component: MessagesApp,
	},

	calendar: {
		label: 'Calendar',
		icon: { glyph: <CalendarMonthIcon fontSize="inherit" />, tone: 'charcoal' },
		component: CalendarApp,
	},

	kbmgr: {
		label: 'KB Manager',
		icon: { glyph: <DnsIcon fontSize="inherit" />, tone: 'charcoal' },
		component: KbmgrApp,
	},

	import: {
		label: 'Import',
		icon: { glyph: <CloudUploadIcon fontSize="inherit" />, tone: 'charcoal' },
		component: ImportApp,
	},

	scan: {
		label: 'Scan',
		icon: { glyph: <ScanIcon fontSize="inherit" />, tone: 'charcoal' },
		component: ScanApp,
	},

	// The background-work monitor: scans (and other jobs) keep
	// running here while their windows are closed, and the history
	// is persisted in the browser's local store.
	jobs: {
		label: 'Jobs',
		icon: { glyph: <PendingActionsIcon fontSize="inherit" />, tone: 'charcoal' },
		component: JobsApp,
	},

	// Launch-only: the KB Manager's "New KB" opens it as a window;
	// it stays out of APP_ORDER so it keeps no dock or launcher slot.
	newkb: {
		label: 'New KB',
		icon: { glyph: <LibraryAddIcon fontSize="inherit" />, tone: 'charcoal' },
		component: NewKbApp,
	},

	settings: {
		label: 'Settings',
		icon: { glyph: <SettingsIcon fontSize="inherit" />, tone: 'charcoal' },
		component: SettingsApp,
	},

	guide: {
		label: 'Guide',
		icon: { glyph: <AutoStoriesIcon fontSize="inherit" />, tone: 'charcoal' },
		component: GuideApp,
	},

};

export const APP_ORDER = ['files', 'notes', 'editor', 'vmax', 'terminal', 'agent', 'messages', 'calendar', 'kbmgr', 'import', 'scan', 'jobs', 'settings', 'guide'];

export const WALLPAPERS = [
	{ id: 'aurora', label: 'Aurora', url: aurora },
	{ id: 'horizon', label: 'Horizon', url: horizon },
	{ id: 'kaleido', label: 'Kaleido', url: kaleido },
	{ id: 'cells', label: 'Cells', url: cells },
	{ id: 'drift', label: 'Drift', url: drift },
	{ id: 'dusk', label: 'Dusk', url: dusk },
	{ id: 'dusk-haze', label: 'Dusk Haze', url: duskHaze },
	{ id: 'dusk-ridge', label: 'Dusk Ridge', url: duskRidge },
	{ id: 'synth', label: 'Synthwave', url: synth },
	{ id: 'synth-haze', label: 'Synth Haze', url: synthHaze },
	{ id: 'synth-night', label: 'Synth Night', url: synthNight },
];