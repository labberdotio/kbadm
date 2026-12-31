import React, { useState } from 'react';

import Alert from '@mui/material/Alert';
import Box from '@mui/material/Box';
import Button from '@mui/material/Button';
import Chip from '@mui/material/Chip';
import Stack from '@mui/material/Stack';
import TextField from '@mui/material/TextField';

import { kbUrl } from '../api';

/*
 * LoadDocumentsForm
 *
 * Form for loading documents into a knowledge base through the full
 * document lifecycle (extract, split, embed, validate, register). The
 * kbadm load endpoint takes server-side file paths, not uploads, so
 * the form collects one path per line and posts them as the JSON list
 * POST /load/<kb> expects. The validator verdict per document is
 * reported after the load.
 */
const LoadDocumentsForm = ({ kb, onLoaded }) => {
	const [draft, setDraft] = useState('');
	const [paths, setPaths] = useState([]);
	const [loading, setLoading] = useState(false);
	const [result, setResult] = useState(null);
	const [error, setError] = useState(null);

	function handleAdd() {
		const added = draft
			.split('\n')
			.map((line) => line.trim())
			.filter(Boolean)
			.filter((path) => !paths.includes(path));
		if (added.length > 0) {
			setPaths((current) => [...current, ...added]);
		}
		setDraft('');
	}

	function handleRemove(path) {
		setPaths((current) => current.filter((candidate) => candidate !== path));
	}

	async function handleLoad() {
		setLoading(true);
		setError(null);
		setResult(null);
		try {
			const response = await fetch(kbUrl(`/load/${encodeURIComponent(kb)}`), {
				method: 'POST',
				headers: { 'content-type': 'application/json' },
				body: JSON.stringify(paths)
			});
			if (!response.ok) {
				const body = await response.text().catch(() => '');
				throw new Error(`${response.status} ${response.statusText}${body ? ` \u2013 ${body.slice(0, 200)}` : ''}`);
			}
			const documents = await response.json();
			setResult(Array.isArray(documents) ? documents : []);
			setPaths([]);
			if (onLoaded) onLoaded();
		} catch (loadError) {
			setError(loadError.message);
		} finally {
			setLoading(false);
		}
	}

	return (
		<Stack spacing={1.5}>
			{error && <Alert severity="error">Load failed: {error}</Alert>}
			{result && (
				<Alert severity="success">
					Loaded {result.length} document{result.length === 1 ? '' : 's'}:{' '}
					{result.map((document) => `${document.name} (${document.status || 'Initial'})`).join(', ')}
				</Alert>
			)}

			<TextField
				label="Document file paths on the server"
				placeholder="/path/to/document.pdf"
				multiline
				minRows={3}
				fullWidth
				value={draft}
				onChange={(event) => setDraft(event.target.value)}
				onKeyDown={(event) => {
					if (event.key === 'Enter' && !event.shiftKey) {
						event.preventDefault();
						handleAdd();
					}
				}}
				helperText="One path per line, then Add. The server reads the files, so they must exist where kbadm runs."
			/>

			{paths.length > 0 && (
				<Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.75 }}>
					{paths.map((path) => (
						<Chip
							key={path}
							label={path}
							size="small"
							variant="outlined"
							onDelete={() => handleRemove(path)}
						/>
					))}
				</Box>
			)}

			<Stack direction="row" spacing={1}>
				<Button size="small" variant="outlined" onClick={handleAdd} disabled={!draft.trim()}>
					Add
				</Button>
				<Button
					size="small"
					variant="contained"
					onClick={handleLoad}
					disabled={loading || paths.length === 0}
				>
					{loading ? 'Loading\u2026' : `Load into ${kb}`}
				</Button>
			</Stack>
		</Stack>
	);
};

export default LoadDocumentsForm;