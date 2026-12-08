//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useCallback, useEffect, useRef, useState } from 'react';
import { useOS } from '../store/os';
import { api } from '../api/client';
import { demoDocumentText, demoDocuments } from '../api/demo';
import TitlebarPortal from '../components/TitlebarPortal';

/**
 * Vmax: a vi/vim clone. It is the Monaco editor from VS Code with
 * vim keybindings on top (the monaco-vim plugin), on a knowledge
 * base's documents: modal editing with the mode shown in the status
 * line, the cmdline for :commands, and the same document lifecycle
 * as Notes and the Editor app — :w and Ctrl/Cmd+S both save through
 * the backend, so an edit never leaves the document and its vectors
 * out of sync. The KB and document pickers live in the window's
 * title bar (through a portal), so the body is all editor.
 */
export default function VmaxApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const notify = useOS((s) => s.notify);
	const patchWindow = useOS((s) => s.patchWindow);

	const { kb: propKb, id: propId, name: propName } = win.props;

	// monaco and monaco-vim are only loaded on demand; the editor,
	// its model and the vim adapter live in refs because Monaco and
	// vim keep their state outside React
	const [monaco, setMonaco] = useState(null);
	const [vim, setVim] = useState(null);
	const [loadError, setLoadError] = useState(null);
	const hostRef = useRef(null);
	const statusRef = useRef(null);
	const editorRef = useRef(null);
	const modelRef = useRef(null);
	const vimModeRef = useRef(null);
	const saveCmdRef = useRef(null);
	const dirtyRef = useRef(false);
	const saveRef = useRef(null);

	const [kb, setKb] = useState(
		propKb || settings.defaultKb || kbs[0]?.name || ''
	);
	const [docId, setDocId] = useState(propId ?? '');
	// a save re-registers the document under a fresh UUID; this flag
	// keeps the picker's change from reopening the document that was
	// just saved (the content is already in the editor)
	const skipOpenRef = useRef(false);
	const [docs, setDocs] = useState(null);
	const [docName, setDocName] = useState(propName ?? '');
	const [dirty, setDirty] = useState(false);
	const [saving, setSaving] = useState(false);
	const [error, setError] = useState(null);
	// bumped on every content change so the footer's word and
	// character counts stay live; the dirty flag alone only changes
	// once per edit session
	const [, setTick] = useState(0);

	// load Monaco and its vim keybindings the first time the app
	// opens, both through the same dynamic import as the Editor app
	// so the desktop stays light until Vmax is actually used
	useEffect(() => {
		let live = true;
		Promise.all([
			import('./editorSetup'),
			import('monaco-vim'),
		])
			.then((setup) => {
				if( live ) {
					setMonaco(setup[0].monaco);
					setVim(setup[1]);
				}
			})
			.catch((e) => setLoadError(e.message));
		return () => { live = false; };
	}, []);

	// the KB's document list for the picker
	useEffect(() => {
		let live = true;
		setDocs(null);
		if( !kb ) {
			setDocs([]);
			return () => { live = false; };
		}
		const request = demo
			? Promise.resolve(demoDocuments[kb] ?? [])
			: api.listDocuments(kb);
		request
			.then((list) => { if( live ) setDocs(list ?? []); })
			.catch((e) => { if( live ) setError(e.message); });
		return () => { live = false; };
	}, [kb, demo, win.id]);

	// create the editor once Monaco, its vim bindings and the host
	// div are all ready
	useEffect(() => {
		if( !monaco || !vim || !hostRef.current || editorRef.current ) {
			return;
		}
		monaco.editor.defineTheme('kbos-dark', {
			base: 'vs-dark',
			inherit: true,
			rules: [],
			colors: {
				'editor.background': '#232425',
				'editor.foreground': '#e8e8e8',
				'editorLineNumber.foreground': '#63666b',
				'editorLineNumber.activeForeground': '#b300b3',
				'editorCursor.foreground': '#d24fd2',
				'editor.selectionBackground': '#b300b344',
				'editor.lineHighlightBackground': '#ffffff08',
				'editorWidget.background': '#2a2b2d',
				'editorWidget.border': '#3a3b3d',
				'editorSuggestWidget.background': '#2a2b2d',
				'editorSuggestWidget.selectedBackground': '#b300b333',
			},
		});
		const editor = monaco.editor.create(hostRef.current, {
			theme: 'kbos-dark',
			fontFamily: '"Ubuntu Mono", ui-monospace, Menlo, Consolas, monospace',
			fontSize: 16,
			lineNumbers: 'on',
			minimap: { enabled: false },
			wordWrap: 'on',
			renderWhitespace: 'none',
			automaticLayout: true,
			scrollBeyondLastLine: false,
		});
		editor.onDidChangeModelContent(() => {
			dirtyRef.current = true;
			setDirty(true);
			setTick((t) => t + 1);
		});
		// Cmd/Ctrl+S saves in every mode. This handler is registered
		// before the vim adapter attaches and preventDefaults the
		// event, which is exactly how monaco-vim lets an app keep a
		// keybinding of its own.
		editor.onKeyDown((e) => {
			if( (e.ctrlKey || e.metaKey) && e.keyCode === monaco.KeyCode.KeyS ) {
				e.preventDefault();
				saveRef.current?.();
			}
		});
		vimModeRef.current = vim.initVimMode(editor, statusRef.current);
		// the vim cmdline's :write/:w runs the save command when one
		// is defined on the adapter, so :w saves through the KB
		// lifecycle like every other editor in this OS. The command
		// slot is global to the adapter, so it is only claimed when
		// free and only released by the window that claimed it.
		saveCmdRef.current = () => saveRef.current?.();
		if( vim.VimMode.commands.save == null ) {
			vim.VimMode.commands.save = saveCmdRef.current;
		}
		editorRef.current = editor;
	}, [monaco, vim]);

	// open a document into the editor: a fresh model per document,
	// with the file name as its URI so Monaco picks the language from
	// the extension like it does for files on disk
	const openDoc = useCallback((doc, name) => {
		const m = editorRef.current?.getModel();
		if( m ) m.dispose();
		setError(null);
		const request = demo
			? Promise.resolve({ text: demoDocumentText(doc.id), status: 'Complete' })
			: api.getDocument(kb, doc.id);
		request
			.then((res) => {
				const text = res.text ?? '';
				// the model registry is keyed by URI, and another
				// window (Editor and Vmax share the registry) can
				// have the same document open; give a duplicate a
				// unique fragment, keeping the extension so Monaco
				// still picks the language from the file name
				let uri = monaco.Uri.file(name ?? doc.name ?? 'document.txt');
				if( monaco.editor.getModel(uri) ) {
					uri = uri.with({ fragment: `win-${win.id}` });
				}
				const model = monaco.editor.createModel(
					text,
					undefined,
					uri
				);
				editorRef.current.setModel(model);
				modelRef.current = model;
				dirtyRef.current = false;
				setDirty(false);
				patchWindow(win.id, { title: `Vmax — ${name ?? doc.name ?? doc.id}` });
			})
			.catch((e) => setError(e.message));
	}, [demo, kb, monaco, patchWindow, win.id]);

	// open the document from the picker, or the prop-opened one
	useEffect(() => {
		if( !monaco || !docs ) {
			return;
		}
		if( skipOpenRef.current ) {
			skipOpenRef.current = false;
			return;
		}
		const doc = docs.find((d) => d.id === docId);
		if( doc ) {
			openDoc(doc);
		}
	}, [monaco, docs, docId, openDoc]);

	const save = useCallback(async () => {
		if( saving || !dirtyRef.current || !modelRef.current || !docId ) {
			return;
		}
		setSaving(true);
		const text = modelRef.current.getValue();
		try {
			let res = null;
			if( demo ) {
				await new Promise((r) => setTimeout(r, 300));
			} else {
				res = await api.saveDocument(kb, docId, text);
			}
			// the save re-registers the document under a fresh UUID;
			// follow it so the next save does not hit a stale id
			if( res?.id && res.id !== docId ) {
				skipOpenRef.current = true;
				setDocId(res.id);
				setDocs((list) => (list ?? []).map((d) => (
					d.id === docId ? { ...d, id: res.id } : d
				)));
			}
			dirtyRef.current = false;
			setDirty(false);
			notify('Document saved', `${docName} was re-ingested through the document lifecycle.`);
		} catch( e ) {
			notify('Save failed', e.message);
		} finally {
			setSaving(false);
		}
	}, [demo, kb, docId, docName, saving, notify]);

	// the save closure the keybindings call
	saveRef.current = save;

	// tear the editor, the vim adapter and its model down when the
	// window closes; the adapter's save hook goes with it so it does
	// not outlive this window
	useEffect(() => {
		return () => {
			if( vim && vim.VimMode.commands.save === saveCmdRef.current ) {
				vim.VimMode.commands.save = undefined;
			}
			vimModeRef.current?.dispose();
			modelRef.current?.dispose();
			editorRef.current?.dispose();
		};
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [vim]);

	const text = modelRef.current?.getValue() ?? '';
	const words = (text.trim().match(/\S+/g) ?? []).length;

	// The KB and document pickers ride in the window's title bar; the
	// Save button only appears while there is something to save, since
	// the status line already reports the vim mode and the footer the
	// saved state. The title bar is draggable, so the controls swallow
	// pointer and double-click.
	const stop = (e) => e.stopPropagation();

	return (
		<div className="app vmax">
			<TitlebarPortal winId={win.id}>
				<div className="titlebar-controls" onPointerDown={stop} onDoubleClick={stop}>
					<select
						className="editor-kb"
						value={kb}
						onChange={(e) => {
							setKb(e.target.value);
							setDocId('');
							setDocName('');
						}}
					>
						{kbs.map((k) => (
							<option key={k.name} value={k.name}>{k.name}</option>
						))}
					</select>
					<select
						className="editor-doc"
						value={docId}
						onChange={(e) => setDocId(e.target.value)}
						disabled={!docs}
					>
						<option value="">
							{docs ? `${docs.length} documents` : 'loading…'}
						</option>
						{(docs ?? []).map((d) => (
							<option key={d.id} value={d.id}>{d.name}</option>
						))}
					</select>
					{(dirty || saving) && (
						<button
							disabled={saving || !dirty}
							onClick={save}
						>
							{saving ? 'Saving…' : 'Save'}
						</button>
					)}
				</div>
			</TitlebarPortal>
			{loadError ? (
				<div className="notes-error">Vmax failed to load: {loadError}</div>
			) : error ? (
				<div className="notes-error">{error}</div>
			) : (
				<div className="editor-host" ref={hostRef} />
			)}
			{/* monaco-vim renders the mode and the cmdline into this */}
			<div className="vim-statusbar" ref={statusRef} />
			<div className="editor-footer">
				{docId
					? `${words} words · ${text.length} characters · ${
							saving ? 'saving…' : dirty ? 'unsaved changes' : 'saved'
						} · :w or Ctrl/Cmd+S saves${demo ? ' · demo mode' : ''}`
					: 'Pick a document to edit it here.'}
			</div>
		</div>
	);

}