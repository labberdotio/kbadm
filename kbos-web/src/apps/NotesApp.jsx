//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Label as TagIcon } from '@mui/icons-material';

import { useOS } from '../store/os';
import { api } from '../api/client';
import { demoDocumentText, demoDocumentTags } from '../api/demo';
import { looksLikeMarkdown, renderMarkdown } from '../utils/markdown';

/**
 * Notes: view and edit one document of a knowledge base. Saving goes
 * through the document lifecycle on the backend - the stored chunks
 * are reconciled against the new text - so an edit never leaves the
 * document and its vectors out of sync.
 *
 * Opened with a draft (derived content from a chat, say) instead of
 * a document it is a compose window: the text is editable from the
 * start and saving creates the document through the lifecycle.
 */
export default function NotesApp(
	{
		win,
	}
) {

	const demo = useOS((s) => s.demo);
	const notify = useOS((s) => s.notify);
	const patchWindow = useOS((s) => s.patchWindow);

	const { kb, id, name } = win.props;
	// the unsaved draft: { title, text, description, tags }
	const draft = win.props.draft ?? null;

	// a save re-registers the document under a fresh UUID; the current
	// id is tracked separately so the next save does not hit a stale one
	const [docId, setDocId] = useState(id ?? null);
	// the document title: editable while composing (a draft's title
	// names the document its first save creates), read-only once the
	// document is registered - renaming one is not supported
	const [title, setTitle] = useState(draft?.title ?? name ?? '');
	const [text, setText] = useState(draft ? draft.text : null);
	// the rendered preview: null follows the auto-detection on the
	// text, true/false force the view until the text changes again.
	// A draft is model-generated markdown by construction, so it
	// opens rendered.
	const [preview, setPreview] = useState(draft ? true : null);
	const [status, setStatus] = useState(draft ? 'Draft' : null);
	const [tags, setTags] = useState(draft?.tags ?? []);
	const [error, setError] = useState(null);
	const [saving, setSaving] = useState(false);
	const [dirty, setDirty] = useState(!!draft);
	const textareaRef = useRef(null);

	const load = useCallback(() => {
		// A Notes window opened straight from the icon has no document
		// yet; Files is where documents get opened into Notes.
		if( !id ) {
			return;
		}
		setError(null);
		// one call hands back the whole document - verdict, tags,
		// timestamps and its text
		const request = demo
			? Promise.resolve({
					text: demoDocumentText(id),
					status: 'Complete',
					tags: demoDocumentTags(id),
				})
			: api.getDocument(kb, id);
		request
			.then((doc) => {
				setText(doc.text ?? '');
				// the freshly loaded document decides its own view
				// again unless the user has forced one
				setPreview(null);
				setStatus(doc.status ?? null);
				setTags(doc.tags ?? []);
				setTitle(doc.name ?? name ?? '');
				setDirty(false);
				patchWindow(win.id, { title: `Notes — ${doc.name ?? name}` });
			})
			.catch((e) => setError(e.message));
	}, [demo, kb, id, name, win.id, patchWindow]);

	useEffect(load, [load]);

	const save = useCallback(async () => {
		if( saving || !dirty || (text === null) ) {
			return;
		}
		if( !draft && !docId ) {
			return;
		}
		if( draft && !title.trim() ) {
			// the title names the document its first save creates
			notify('Save failed', 'The document needs a title.');
			return;
		}
		setSaving(true);
		try {
			let res = null;
			if( demo ) {
				await new Promise((r) => setTimeout(r, 300));
				res = docId ? null : { id: `demo-${Date.now()}`, name: title };
			} else if( docId ) {
				res = await api.saveDocument(kb, docId, text);
			} else {
				// a draft: saving creates the document through the
				// lifecycle under its (possibly edited) title,
				// carrying its provenance and tags
				res = await api.createDocument(kb, {
					name: title.trim(),
					description: draft.description,
					text,
					tags: draft.tags,
				});
			}
			if( res?.id ) {
				// follow the fresh UUID (a draft's new document, or
				// the re-registration's) and the title it names
				setDocId(res.id);
				setTitle(res.name ?? title);
				patchWindow(win.id, { title: `Notes — ${res.name ?? title}` });
			}
			setDirty(false);
			setStatus('Complete');
			notify(
				docId || !draft ? 'Document saved' : 'Document created',
				`${title} was ${docId ? 're-ingested' : 'created through the document lifecycle'}.`
			);
		} catch( e ) {
			notify('Save failed', e.message);
		} finally {
			setSaving(false);
		}
	}, [demo, kb, docId, draft, title, text, dirty, saving, win.id, patchWindow, notify]);

	// Cmd/Ctrl+S saves from inside the textarea.
	const onKeyDown = (e) => {
		if( (e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 's' ) {
			e.preventDefault();
			save();
		}
	};

	const words = text
		? (text.trim().match(/\S+/g) ?? []).length
		: 0;

	// the auto-detected view: markdown structure earns a rendered
	// preview, plain imported text stays raw
	const markdown = useMemo(() => looksLikeMarkdown(text), [text]);
	const rendered = preview ?? markdown;
	const html = useMemo(
		() => (rendered ? renderMarkdown(text) : ''),
		[rendered, text]
	);

	if( !id && !draft ) {
		return (
			<div className="app notes">
				<div className="notes-loading">
					Open a document from the Files app to edit it here.
				</div>
			</div>
		);
	}

	if( error ) {
		return (
			<div className="app notes">
				<div className="notes-error">{error}</div>
			</div>
		);
	}

	if( text === null ) {
		return (
			<div className="app notes">
				<div className="notes-loading">Opening {name}…</div>
			</div>
		);
	}

	return (
		<div className="app notes">
			<div className="notes-toolbar">
				<span className={`notes-status ${status === 'Complete' ? 'ok' : 'warn'}`}>
					{status ?? '…'}
				</span>
				{tags.length > 0 && (
					<span className="notes-tags">
						{tags.map((tag) => (
							<span
								key={tag}
								className="notes-tag"
								title={`Tagged ${tag}`}
							>
								<TagIcon className="notes-tag-icon" fontSize="small" />
								{tag}
							</span>
						))}
					</span>
				)}
				<span className="notes-toolbar-spacer" />
				{/* the view toggle is always there: the auto-detection
				    picks the default, either view can be forced */}
				<button
					className={rendered ? 'active' : ''}
					title={
						rendered
							? 'Show the raw text'
							: 'Render the markdown preview'
					}
					onClick={() =>
						setPreview(rendered ? false : true)
					}
				>
					{rendered ? 'Text' : 'Preview'}
				</button>
				<button
					className="primary"
					disabled={!dirty || saving || (draft && !title.trim())}
					onClick={save}
				>
					{saving ? 'Saving…' : dirty ? 'Save' : 'Saved'}
				</button>
			</div>
			<div className="notes-titlebar">
				{/* editable until the document exists: a draft's
				    title names its first save, a registered
				    document keeps it */}
				<input
					className="notes-title"
					value={title}
					placeholder="Title"
					disabled={!!docId}
					title={
						docId
							? 'A registered document keeps its title; delete and re-create it to change the name'
							: 'The document title'
					}
					onChange={(e) => {
						setTitle(e.target.value);
						if( draft ) {
							setDirty(true);
						}
					}}
					onKeyDown={onKeyDown}
					spellCheck={false}
				/>
			</div>
			{rendered ? (
				<div
					className="notes-preview"
					onDoubleClick={() => setPreview(false)}
					title="Double-click to edit the text"
				>
					{/* the renderer escapes its input up front, so
					    the markup it builds is safe to inject */}
					<div dangerouslySetInnerHTML={{ __html: html }} />
				</div>
			) : (
				<textarea
					ref={textareaRef}
					className="notes-editor"
					value={text}
					onChange={(e) => {
						setText(e.target.value);
						setDirty(true);
					}}
					onKeyDown={onKeyDown}
					spellCheck={false}
				/>
			)}
			<div className="notes-footer">
				{words} words · {text.length} characters ·{' '}
				{rendered && preview === null
					? 'markdown detected · '
					: ''}
				{saving ? 'saving…' : dirty ? 'unsaved changes' : 'saved'}
				{demo ? ' · demo mode' : ''}
			</div>
		</div>
	);

}