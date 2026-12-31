import React, { useCallback, useEffect, useMemo, useState } from 'react';

import { useNavigate, useParams } from 'react-router-dom';

import Alert from '@mui/material/Alert';
import Box from '@mui/material/Box';
import CircularProgress from '@mui/material/CircularProgress';
import Divider from '@mui/material/Divider';
import IconButton from '@mui/material/IconButton';
import Snackbar from '@mui/material/Snackbar';
import Stack from '@mui/material/Stack';
import Typography from '@mui/material/Typography';

import RefreshIcon from '@mui/icons-material/Refresh';

import Shell from './Shell';
import StatusBar from './StatusBar';
import MainCard from './MainCard';
import DocumentTable from './DocumentTable';
import LoadDocumentsForm from './LoadDocumentsForm';

import { KbContext } from '../kbContext';
import { kbUrl, fetchJson } from '../api';
import { resolveKbBaseUrl } from '../config';

/*
 * KnowledgeBasesView
 *
 * The admin workbench: the knowledge bases configured in the kbadm
 * service, listed in the navigation sidebar; the selected kb's
 * registration (endpoint / vectorstore / textsplitter bindings), its
 * documents and the load form in the main area.
 *
 * Data sources (kbadm REST API, base URL from src/config.js):
 *   GET  /api/kbs                          configured knowledge bases
 *   GET  /api/kbs/{kb}/documents           documents in a knowledge base
 *   DELETE /api/kbs/{kb}/documents/{id}    remove a document
 *   POST /load/{kb}                        load server-side file paths
 */

function KbSummary({ knowledgebase }) {
	if (!knowledgebase) return null;
	const rows = [
		['Endpoint', knowledgebase.endpoint],
		['Vectorstore', knowledgebase.vectorstore],
		['Textsplitter', knowledgebase.textsplitter]
	];
	return (
		<Stack spacing={0.75}>
			{rows.map(([label, value]) => (
				<Box key={label} sx={{ display: 'flex', gap: 1.5, alignItems: 'baseline' }}>
					<Typography variant="caption" sx={{ width: 96, flexShrink: 0, color: 'text.secondary', fontWeight: 600 }}>
						{label}
					</Typography>
					<Typography variant="body2" sx={{ fontFamily: 'monospace', wordBreak: 'break-all' }}>
						{value || '\u2013'}
					</Typography>
				</Box>
			))}
		</Stack>
	);
}

function KnowledgeBasesView() {
	const navigate = useNavigate();
	const { kbName } = useParams();

	const [knowledgebases, setKnowledgebases] = useState([]);
	const [documents, setDocuments] = useState([]);
	const [loadingKbs, setLoadingKbs] = useState(true);
	const [loadingDocs, setLoadingDocs] = useState(false);
	const [deletingId, setDeletingId] = useState(null);
	const [error, setError] = useState(null);
	const [notice, setNotice] = useState(null);

	const selected = useMemo(
		() => knowledgebases.find((kb) => kb.name === kbName) || null,
		[knowledgebases, kbName]
	);

	// the sidebar section: one item per configured knowledge base
	const sections = useMemo(
		() => [
			{
				title: 'Configured knowledge bases',
				items: knowledgebases.map((kb) => ({
					id: kb.name,
					name: kb.name,
					caption: kb.vectorstore || kb.endpoint || '',
					path: `/kb/${encodeURIComponent(kb.name)}`
				}))
			}
		],
		[knowledgebases]
	);

	const loadKnowledgebases = useCallback(async () => {
		setLoadingKbs(true);
		setError(null);
		try {
			const list = await fetchJson(kbUrl('/api/kbs'));
			setKnowledgebases(Array.isArray(list) ? list : []);
		} catch (loadError) {
			setError(`Could not load knowledge bases from ${resolveKbBaseUrl()} \u2013 ${loadError.message}`);
		} finally {
			setLoadingKbs(false);
		}
	}, []);

	const loadDocuments = useCallback(
		async (kb) => {
			if (!kb) {
				setDocuments([]);
				return;
			}
			setLoadingDocs(true);
			try {
				const list = await fetchJson(kbUrl(`/api/kbs/${encodeURIComponent(kb)}/documents`));
				setDocuments(Array.isArray(list) ? list : []);
			} catch (loadError) {
				setDocuments([]);
				setNotice(`Could not load documents for ${kb} \u2013 ${loadError.message}`);
			} finally {
				setLoadingDocs(false);
			}
		},
		[]
	);

	useEffect(() => {
		loadKnowledgebases();
	}, [loadKnowledgebases]);

	useEffect(() => {
		loadDocuments(kbName);
	}, [kbName, loadDocuments]);

	async function handleDelete(document) {
		// eslint-disable-next-line no-alert
		if (!window.confirm(`Delete document "${document.name}" and its chunks from ${kbName}?`)) return;
		setDeletingId(document.id);
		try {
			await fetchJson(kbUrl(`/api/kbs/${encodeURIComponent(kbName)}/documents/${encodeURIComponent(document.id)}`), {
				method: 'DELETE'
			});
			setNotice(`Deleted ${document.name}.`);
			loadDocuments(kbName);
		} catch (deleteError) {
			setNotice(`Delete failed \u2013 ${deleteError.message}`);
		} finally {
			setDeletingId(null);
		}
	}

	const kbContext = useMemo(
		() => ({
			kbNames: knowledgebases.map((kb) => kb.name),
			selectedKb: kbName || null
		}),
		[knowledgebases, kbName]
	);

	const complete = documents.filter((document) => document.status === 'Complete').length;

	return (
		<KbContext.Provider value={kbContext}>
			<Box sx={{ display: 'flex', flexDirection: 'column', height: '100vh' }}>
				<Box sx={{ display: 'flex', flex: 1, minHeight: 0 }}>
					<Shell sections={sections} selectedItemId={kbName} />

					{/* main content */}
					<Box sx={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column', bgcolor: 'background.default' }}>
						{/* top bar */}
						<Box
							sx={{
								height: 48,
								flexShrink: 0,
								display: 'flex',
								alignItems: 'center',
								gap: 1.5,
								px: 2,
								borderBottom: '1px solid',
								borderColor: 'divider',
								bgcolor: 'background.paper'
							}}
						>
							<Typography variant="subtitle1" sx={{ fontWeight: 600 }} noWrap>
								{kbName ? kbName : 'Knowledge Bases'}
							</Typography>
							{selected && (
								<Typography variant="caption" color="text.secondary" noWrap>
									{[selected.endpoint, selected.vectorstore].filter(Boolean).join(' \u00b7 ')}
								</Typography>
							)}
							<Box sx={{ ml: 'auto', display: 'flex', alignItems: 'center', gap: 0.5 }}>
								<IconButton
									size="small"
									aria-label="Reload"
									onClick={() => {
										loadKnowledgebases();
										loadDocuments(kbName);
									}}
								>
									<RefreshIcon fontSize="small" />
								</IconButton>
							</Box>
						</Box>

						{/* body */}
						<Box sx={{ flex: 1, overflowY: 'auto', p: 2.5 }}>
							{error && (
								<Alert severity="error" sx={{ mb: 2 }}>
									{error}
								</Alert>
							)}

							{loadingKbs ? (
								<Box sx={{ display: 'flex', justifyContent: 'center', py: 6 }}>
									<CircularProgress size={28} />
								</Box>
							) : !kbName ? (
								<MainCard title="Knowledge Bases" subheader="Select a knowledge base in the sidebar">
									{knowledgebases.length === 0 && !error ? (
										<Typography variant="body2" color="text.secondary">
											No knowledge bases are configured. Add one to config.json in kbadmapp and reload.
										</Typography>
									) : (
										<Stack spacing={1}>
											{knowledgebases.map((kb) => (
												<Box
													key={kb.name}
													onClick={() => navigate(`/kb/${encodeURIComponent(kb.name)}`)}
													sx={{
														p: 1.5,
														border: '1px solid',
														borderColor: 'divider',
														borderRadius: 1,
														cursor: 'pointer',
														'&:hover': { bgcolor: 'action.hover' }
													}}
												>
													<Typography variant="body2" sx={{ fontWeight: 600 }}>
														{kb.name}
													</Typography>
													<Typography variant="caption" color="text.secondary">
														{[kb.endpoint, kb.vectorstore, kb.textsplitter].filter(Boolean).join(' \u00b7 ')}
													</Typography>
												</Box>
											))}
										</Stack>
									)}
								</MainCard>
							) : (
								<Stack spacing={2.5}>
									<MainCard title={`${kbName} \u2013 configuration`}>
										<KbSummary knowledgebase={selected} />
									</MainCard>

									<MainCard
										title="Documents"
										subheader={
											loadingDocs
												? 'Loading\u2026'
												: `${documents.length} document${documents.length === 1 ? '' : 's'}, ${complete} complete`
										}
									>
										{loadingDocs ? (
											<Box sx={{ display: 'flex', justifyContent: 'center', py: 3 }}>
												<CircularProgress size={24} />
											</Box>
										) : (
											<DocumentTable documents={documents} onDelete={handleDelete} deletingId={deletingId} />
										)}
									</MainCard>

									<MainCard title={`Load documents into ${kbName}`}>
										<LoadDocumentsForm kb={kbName} onLoaded={() => loadDocuments(kbName)} />
									</MainCard>
								</Stack>
							)}
						</Box>

						<Divider />
						<StatusBar
							status={kbName ? `Knowledge base: ${kbName}` : 'Knowledge Bases'}
							details={[
								`${knowledgebases.length} configured`,
								kbName ? `${documents.length} documents` : null,
								`API: ${resolveKbBaseUrl()}`
							]}
						/>
					</Box>
				</Box>
			</Box>

			<Snackbar
				open={notice !== null}
				autoHideDuration={6000}
				onClose={() => setNotice(null)}
				anchorOrigin={{ vertical: 'bottom', horizontal: 'center' }}
				message={notice || ''}
			/>
		</KbContext.Provider>
	);
}

export default KnowledgeBasesView;