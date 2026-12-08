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
 * Editor: the Monaco editor from VS Code on a knowledge base's
 * documents. The KB and document pickers live in the window's title
 * bar (through a portal), so the body is all editor; Files can open
 * a document straight into the app. Saving goes through the same
 * document lifecycle as Notes, so an edit never leaves the document
 * and its vectors out of sync.
 */
export default function EditorApp(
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

	// monaco is only loaded on demand; the editor and its model live
	// in refs because Monaco keeps its own state outside React
	const [monaco, setMonaco] = useState(null);
	const [loadError, setLoadError] = useState(null);
	const hostRef = useRef(null);
	const editorRef = useRef(null);
	const modelRef = useRef(null);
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

	// load Monaco the first time the app opens
	useEffect(() => {
		let live = true;
		import('./editorSetup')
			.then((m) => { if( live ) setMonaco(m.monaco); })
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

	// create the editor once Monaco and the host div are both ready
	useEffect(() => {
		if( !monaco || !hostRef.current || editorRef.current ) {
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
		});
		// Cmd/Ctrl+S saves, like every other editor in this OS
		editor.addCommand(
			monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS,
			() => saveRef.current?.()
		);
		editorRef.current = editor;
	}, [monaco]);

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
				patchWindow(win.id, { title: `Editor — ${name ?? doc.name ?? doc.id}` });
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

	// the save closure the Monaco keybinding calls
	saveRef.current = save;

	// tear the editor and its model down when the window closes
	useEffect(() => {
		return () => {
			modelRef.current?.dispose();
			editorRef.current?.dispose();
		};
	}, []);

	const text = modelRef.current?.getValue() ?? '';
	const words = (text.trim().match(/\S+/g) ?? []).length;

	// The KB and document pickers ride in the window's title bar; the
	// Save button only appears while there is something to save, since
	// the footer already reports the saved state. The title bar is
	// draggable, so the controls swallow pointer and double-click.
	const stop = (e) => e.stopPropagation();

	return (
		<div className="app editor">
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
				<div className="notes-error">Editor failed to load: {loadError}</div>
			) : error ? (
				<div className="notes-error">{error}</div>
			) : (
				<div className="editor-host" ref={hostRef} />
			)}
			<div className="editor-footer">
				{docId
					? `${words} words · ${text.length} characters · ${
							saving ? 'saving…' : dirty ? 'unsaved changes' : 'saved'
						}${demo ? ' · demo mode' : ''}`
					: 'Pick a document to edit it here.'}
			</div>
		</div>
	);

}