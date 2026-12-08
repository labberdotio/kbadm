//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useCallback, useEffect, useRef, useState } from 'react';
import { useOS } from '../store/os';
import { api } from '../api/client';
import TitlebarPortal from '../components/TitlebarPortal';

/**
 * Vmax: a vi/vim clone. It is the Monaco editor from VS Code with
 * vim keybindings on top (the monaco-vim plugin), on one knowledge
 * base's documents: modal editing with the mode shown in the status
 * line, the cmdline for :commands, and the same document lifecycle
 * as Notes and the Editor app — :w and Ctrl/Cmd+S both save through
 * the backend. A window is bound to a single document - Files opens
 * a document into it - and the KB picker, the status and the Save
 * button ride in the window's title bar. Opened with no document it
 * composes a new one: the window title is an editable field naming
 * it, the KB picker chooses where it lands, and saving creates it
 * through the document lifecycle.
 */
export default function VmaxApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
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

	// a save re-registers the document under a fresh UUID; the id is
	// tracked separately so the next save does not hit a stale one
	const [docId, setDocId] = useState(propId ?? '');
	// no document yet: the window composes a new one - its title is
	// the editable window title and the KB picker chooses where the
	// save creates it
	const composing = !docId;
	const [kb, setKb] = useState(
		propKb || settings.defaultKb || kbs[0]?.name || ''
	);
	const [status, setStatus] = useState(composing ? 'Draft' : null);
	const [dirty, setDirty] = useState(composing);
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

<<<<<<< HEAD
	// the KB's document list for the picker
	useEffect(() => {
		let live = true;
		setDocs(null);
		if( !kb ) {
			setDocs([]);
			return () => { live = false; };
		}
		const request = api.listDocuments(kb);
		request
			.then((list) => { if( live ) setDocs(list ?? []); })
			.catch((e) => { if( live ) setError(e.message); });
		return () => { live = false; };
	}, [kb, win.id]);

=======
>>>>>>> ac4d6ff (One document per window, composed in place)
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
		// the same canvas in daylight: white paper, the same magenta
		// caret and selection tint
		monaco.editor.defineTheme('kbos-light', {
			base: 'vs',
			inherit: true,
			rules: [],
			colors: {
				'editor.background': '#ffffff',
				'editor.foreground': '#1d1d1f',
				'editorLineNumber.foreground': '#b6b6be',
				'editorLineNumber.activeForeground': '#b300b3',
				'editorCursor.foreground': '#b300b3',
				'editor.selectionBackground': '#b300b326',
				'editor.lineHighlightBackground': '#0000000a',
				'editorWidget.background': '#f6f6f8',
				'editorWidget.border': '#d9d9de',
				'editorSuggestWidget.background': '#f6f6f8',
				'editorSuggestWidget.selectedBackground': '#b300b31f',
			},
		});
		const editor = monaco.editor.create(hostRef.current, {
			theme: settings.theme === 'light' ? 'kbos-light' : 'kbos-dark',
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
		// composing: a blank document to type into, named by the
		// (editable) window title on the first save
		if( composing ) {
			const uri = monaco.Uri
				.file('new-document.txt')
				.with({ fragment: `win-${win.id}` });
			const model = monaco.editor.createModel('', undefined, uri);
			editor.setModel(model);
			modelRef.current = model;
			patchWindow(win.id, { title: '', titleEditable: true });
		}
		editorRef.current = editor;
		// the window's props do not change under an open window
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [monaco, vim]);

	// the editor's palette follows the OS light/dark switch live
	useEffect(() => {
		if( monaco && editorRef.current ) {
			monaco.editor.setTheme(
				settings.theme === 'light' ? 'kbos-light' : 'kbos-dark'
			);
		}
	}, [monaco, settings.theme]);

	// open the prop-bound document into the editor: a fresh model,
	// with the document name as its URI so Monaco picks the language
	// from the extension like it does for files on disk
	useEffect(() => {
		if( !monaco || !propId || !editorRef.current ) {
			return;
		}
		let live = true;
		setError(null);
		const request = api.getDocument(kb, propId);
		request
			.then((res) => {
				if( !live ) return;
				const text = res.text ?? '';
				// the model registry is keyed by URI, and another
				// window can have the same document open; give a
				// duplicate a unique fragment, keeping the
				// extension so Monaco still picks the language
				// from the file name
				let uri = monaco.Uri.file(propName ?? 'document.txt');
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
				setStatus(res.status ?? 'Complete');
				patchWindow(win.id, {
					title: propName ?? 'document',
					titleEditable: false,
				});
			})
<<<<<<< HEAD
			.catch((e) => setError(e.message));
	}, [kb, monaco, patchWindow, win.id]);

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
=======
			.catch((e) => { if( live ) setError(e.message); });
		return () => { live = false; };
		// the KB is fixed for a bound document; it must not
		// re-open the document on every render
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, [monaco, propId]);
>>>>>>> ac4d6ff (One document per window, composed in place)

	const save = useCallback(async () => {
		if( saving || !modelRef.current ) {
			return;
		}
		// while composing the title - the editable window title -
		// names the document the save creates
		const title = (win.title ?? '').trim();
		if( composing && !title ) {
			notify('Save failed', 'The document needs a title.');
			return;
		}
		if( !composing && !dirtyRef.current ) {
			return;
		}
		setSaving(true);
		const text = modelRef.current.getValue();
		try {
			let res = null;
			if( composing ) {
				// composing: the save creates the document through
				// the lifecycle in the picked KB
				res = await api.createDocument(kb, { name: title, text });
			} else {
				res = await api.saveDocument(kb, docId, text);
			}
			if( res?.id ) {
				// follow the fresh UUID and the title it names
				setDocId(res.id);
				patchWindow(win.id, {
					title: res.name ?? title,
					titleEditable: false,
				});
			}
			dirtyRef.current = false;
			setDirty(false);
			setStatus('Complete');
			notify(
				composing ? 'Document created' : 'Document saved',
				`${title || propName} was ${composing ? 'created' : 're-ingested'} through the document lifecycle.`
			);
		} catch( e ) {
			notify('Save failed', e.message);
		} finally {
			setSaving(false);
		}
	}, [kb, docId, composing, win.title, win.id, propName, patchWindow, notify, saving]);

	// the save closure the keybindings call
	saveRef.current = save;

	// the close guard: the window asks before closing when there are
	// changes to lose - an untouched or empty compose window closes
	// silently. The dirty flag flips on every keystroke, so the model
	// is read fresh here.
	useEffect(() => {
		patchWindow(win.id, {
			unsaved: dirty && (
				(modelRef.current?.getValue() ?? '').trim() !== '' ||
				(win.title ?? '').trim() !== ''
			),
		});
	}, [dirty, win.title, win.id, patchWindow]);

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

	// The KB picker, the status and the Save button ride in the
	// window's title bar. The title bar is draggable, so the controls
	// swallow pointer and double-click.
	const stop = (e) => e.stopPropagation();

	return (
		<div className="app vmax">
			<TitlebarPortal winId={win.id}>
				<div className="titlebar-controls" onPointerDown={stop} onDoubleClick={stop}>
					{/* the KB picker says where the document lives;
					    while composing it picks the KB the save
					    creates the document in */}
					<select
						className="editor-kb"
						value={kb}
						disabled={!composing}
						title={
							composing
								? 'The knowledge base this document will be created in'
								: 'The knowledge base this document lives in'
						}
						onChange={(e) => setKb(e.target.value)}
					>
						{kbs.map((k) => (
							<option key={k.name} value={k.name}>{k.name}</option>
						))}
					</select>
					<span className={`titlebar-status ${status === 'Complete' ? 'ok' : 'warn'}`}>
						{status ?? '…'}
					</span>
					<button
						disabled={
							saving || (composing ? !(win.title ?? '').trim() : !dirty)
						}
						title={
							composing
								? 'Create the document in the selected knowledge base'
								: 'Save the edited text through the document lifecycle'
						}
						onClick={save}
					>
						{saving ? 'Saving…' : 'Save'}
					</button>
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
				{composing
					? 'New document — type the title into the title bar, pick the knowledge base and write; :w or Save creates the document.'
					: `${words} words · ${text.length} characters · ${
							saving ? 'saving…' : dirty ? 'unsaved changes' : 'saved'
						} · :w or Ctrl/Cmd+S saves${''}`}
			</div>
		</div>
	);

}