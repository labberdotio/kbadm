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
import TitlebarPortal from '../components/TitlebarPortal';

/**
 * Notes: view and edit one document of a knowledge base. Saving goes
 * through the document lifecycle on the backend - the stored chunks
 * are reconciled against the new text - so an edit never leaves the
 * document and its vectors out of sync.
 *
 * Opened with a draft (derived content from a chat, say), or with no
 * document at all, it is a compose window: the text is editable from
 * the start, the window title is an editable field naming the
 * document, and saving creates it through the lifecycle.
 */
export default function NotesApp(
	{
		win,
	}
) {

	const kbs = useOS((s) => s.kbs);
	const demo = useOS((s) => s.demo);
	const settings = useOS((s) => s.settings);
	const notify = useOS((s) => s.notify);
	const patchWindow = useOS((s) => s.patchWindow);

	const { id, name } = win.props;
	// the unsaved draft: { title, text, description, tags }
	const draft = win.props.draft ?? null;

	// a save re-registers the document under a fresh UUID; the current
	// id is tracked separately so the next save does not hit a stale one
	const [docId, setDocId] = useState(id ?? null);
	// while composing there is no document yet: the title rides in the
	// (editable) window title and the KB the save lands in is picked
	// here - a prop-opened window knows both already.
	// ||, not ??: an unset defaultKb is an empty string, which ??
	// would happily keep, leaving the save without a knowledge base.
	const composing = !docId;
	const [kb, setKb] = useState(
		win.props.kb || settings.defaultKb || kbs[0]?.name || ''
	);
	// null while an opened document loads ("Opening…"), '' when
	// composing an empty one
	const [text, setText] = useState(draft ? draft.text : (id ? null : ''));
	// the rendered preview: null follows the auto-detection on the
	// text, true/false force the view until the text changes again.
	// A draft is model-generated markdown by construction, so it
	// opens rendered.
	const [preview, setPreview] = useState(draft ? true : null);
	const [status, setStatus] = useState(composing ? 'Draft' : null);
	const [tags, setTags] = useState(draft?.tags ?? []);
	const [error, setError] = useState(null);
	const [saving, setSaving] = useState(false);
	const [dirty, setDirty] = useState(composing);
	const textareaRef = useRef(null);

	// the window title is the document's while composing: seed the
	// editable field from the draft (or leave it for the user to
	// type into)
	useEffect(() => {
		if( composing ) {
			patchWindow(win.id, {
				title: draft?.title ?? '',
				titleEditable: true,
			});
		}
		// the window's props do not change under an open window
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, []);

	const load = useCallback(() => {
		// a compose window has nothing to load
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
				setDirty(false);
				patchWindow(win.id, {
					title: doc.name ?? name ?? '',
					titleEditable: false,
				});
			})
			.catch((e) => setError(e.message));
	}, [demo, kb, id, name, win.id, patchWindow]);

	useEffect(load, [load]);

	const save = useCallback(async () => {
		if( saving || !dirty || (text === null) ) {
			return;
		}
		// while composing the title - the editable window title -
		// names the document the save creates
		const title = (win.title ?? '').trim();
		if( composing && !title ) {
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
				// composing: the save creates the document through
				// the lifecycle under its title, carrying the
				// draft's provenance and tags when it has them
				res = await api.createDocument(kb, {
					name: title,
					description: draft?.description ?? null,
					text,
					tags: draft?.tags ?? [],
				});
			}
			if( res?.id ) {
				// follow the fresh UUID (a new document's, or the
				// re-registration's) and the title it names
				setDocId(res.id);
				patchWindow(win.id, {
					title: res.name ?? title,
					titleEditable: false,
				});
			}
			setDirty(false);
			setStatus('Complete');
			notify(
				docId ? 'Document saved' : 'Document created',
				`${title || name} was ${docId ? 're-ingested' : 'created through the document lifecycle'}.`
			);
		} catch( e ) {
			notify('Save failed', e.message);
		} finally {
			setSaving(false);
		}
	}, [demo, kb, docId, draft, win.title, composing, text, dirty, saving, name, win.id, patchWindow, notify]);

	// Cmd/Ctrl+S saves from inside the textarea.
	const onKeyDown = (e) => {
		if( (e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 's' ) {
			e.preventDefault();
			save();
		}
	};

	// the close guard: the window asks before closing when there are
	// changes to lose - an untouched or empty compose window closes
	// silently
	useEffect(() => {
		patchWindow(win.id, {
			unsaved: dirty && (
				(text ?? '').trim() !== '' ||
				(win.title ?? '').trim() !== ''
			),
		});
	}, [dirty, text, win.title, win.id, patchWindow]);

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
			{/* the KB picker (while composing), the status and the
			    Save button ride in the window's title bar, like the
			    other editors. The title bar is draggable, so the
			    controls swallow pointer and double-click. */}
			<TitlebarPortal winId={win.id}>
				<div
					className="titlebar-controls"
					onPointerDown={(e) => e.stopPropagation()}
					onDoubleClick={(e) => e.stopPropagation()}
				>
					{composing && (
						<select
							className="editor-kb"
							value={kb}
							title="The knowledge base this document will be created in"
							onChange={(e) => setKb(e.target.value)}
						>
							{kbs.map((k) => (
								<option key={k.name} value={k.name}>{k.name}</option>
							))}
						</select>
					)}
					<span className={`titlebar-status ${status === 'Complete' ? 'ok' : 'warn'}`}>
						{status ?? '…'}
					</span>
					<button
						disabled={
							!dirty || saving || (composing && !(win.title ?? '').trim())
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
			<div className="notes-toolbar">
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