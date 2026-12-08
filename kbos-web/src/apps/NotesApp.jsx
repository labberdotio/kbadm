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

	// a save re-registers the document under a fresh UUID; the current
	// id is tracked separately so the next save does not hit a stale one
	const [docId, setDocId] = useState(id);
	const [text, setText] = useState(null);
	const [status, setStatus] = useState(null);
	const [tags, setTags] = useState([]);
	const [error, setError] = useState(null);
	const [saving, setSaving] = useState(false);
	const [dirty, setDirty] = useState(false);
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
			} else {
				res = await api.saveDocument(kb, docId, text);
			}
			// follow the fresh UUID the re-registration hands back
			if( res?.id && res.id !== docId ) {
				setDocId(res.id);
			}
			setDirty(false);
			setStatus('Complete');
			notify('Document saved', `${name} was re-ingested through the document lifecycle.`);
		} catch( e ) {
			notify('Save failed', e.message);
		} finally {
			setSaving(false);
		}
	}, [demo, kb, docId, text, dirty, saving, name, notify]);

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

	if( !id ) {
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