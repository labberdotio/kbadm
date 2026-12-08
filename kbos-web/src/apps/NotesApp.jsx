//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useCallback, useEffect, useRef, useState } from 'react';
import { Label as TagIcon } from '@mui/icons-material';

import { useOS } from '../store/os';
import { api } from '../api/client';
import { demoDocumentText, demoDocumentTags } from '../api/demo';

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
	const [text, setText] = useState(draft ? draft.text : null);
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
				setStatus(doc.status ?? null);
				setTags(doc.tags ?? []);
				setDirty(false);
				patchWindow(win.id, { title: `Notes — ${doc.name ?? name}` });
			})
			.catch((e) => setError(e.message));
	}, [demo, kb, id, name, win.id, patchWindow]);

	useEffect(load, [load]);

	const save = useCallback(async () => {
		if( saving || !dirty || text === null ) {
			return;
		}
		setSaving(true);
		try {
			let res = null;
			if( demo ) {
				await new Promise((r) => setTimeout(r, 300));
				res = docId ? null : { id: `demo-${Date.now()}` };
			} else if( docId ) {
				res = await api.saveDocument(kb, docId, text);
			} else {
				// a draft: saving creates the document through the
				// lifecycle, carrying its provenance and tags
				res = await api.createDocument(kb, {
					name: draft.title,
					description: draft.description,
					text,
					tags: draft.tags,
				});
			}
			if( res?.id ) {
				// follow the fresh UUID (a draft's new document, or
				// the re-registration's) and the title it names
				setDocId(res.id);
				patchWindow(win.id, { title: `Notes — ${res.name ?? draft?.title ?? name}` });
			}
			setDirty(false);
			setStatus('Complete');
			notify(
				docId || !draft ? 'Document saved' : 'Document created',
				`${draft?.title ?? name} was ${docId ? 're-ingested' : 'created through the document lifecycle'}.`
			);
		} catch( e ) {
			notify('Save failed', e.message);
		} finally {
			setSaving(false);
		}
	}, [demo, kb, docId, draft, text, dirty, saving, name, win.id, patchWindow, notify]);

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
				<button
					className="primary"
					disabled={!dirty || saving}
					onClick={save}
				>
					{saving ? 'Saving…' : dirty ? 'Save' : 'Saved'}
				</button>
			</div>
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
			<div className="notes-footer">
				{words} words · {text.length} characters ·{' '}
				{saving ? 'saving…' : dirty ? 'unsaved changes' : 'saved'}
				{demo ? ' · demo mode' : ''}
			</div>
		</div>
	);

}