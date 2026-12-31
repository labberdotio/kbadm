import React from 'react';

import Chip from '@mui/material/Chip';
import IconButton from '@mui/material/IconButton';
import Table from '@mui/material/Table';
import TableBody from '@mui/material/TableBody';
import TableCell from '@mui/material/TableCell';
import TableContainer from '@mui/material/TableContainer';
import TableHead from '@mui/material/TableHead';
import TableRow from '@mui/material/TableRow';
import Tooltip from '@mui/material/Tooltip';
import Typography from '@mui/material/Typography';

import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';

/*
 * DocumentTable
 *
 * List view of the documents registered in a knowledge base, newest
 * first: the name, the validator verdict as a status chip (with the
 * verdict reason on hover), the chunk count, and the created/modified
 * dates. Each row carries a delete action that removes the document
 * and its chunks through the API.
 */

// chip color per validator status (document_store.status)
const STATUS_COLORS = {
	Complete: 'success',
	Initial: 'default',
	Incomplete: 'warning',
	Inconsistent: 'warning',
	Failed: 'error'
};

function formatDate(value) {
	if (!value) return '\u2013';
	// the API sends java.sql.Date as "yyyy-MM-dd"
	return String(value).slice(0, 10);
}

const DocumentTable = ({ documents = [], onDelete, deletingId }) => {
	if (!documents || documents.length === 0) {
		return (
			<Typography variant="body2" color="text.secondary" sx={{ py: 1.5 }}>
				No documents registered in this knowledge base yet.
			</Typography>
		);
	}

	return (
		<TableContainer>
			<Table size="small">
				<TableHead>
					<TableRow>
						<TableCell>Name</TableCell>
						<TableCell>Status</TableCell>
						<TableCell align="right">Chunks</TableCell>
						<TableCell>Created</TableCell>
						<TableCell>Modified</TableCell>
						<TableCell align="right" />
					</TableRow>
				</TableHead>
				<TableBody>
					{documents.map((document) => {
						const status = document.status || 'Initial';
						const deleting = deletingId === document.id;
						return (
							<TableRow key={document.id} hover>
								<TableCell sx={{ maxWidth: 320 }}>
									<Typography variant="body2" noWrap title={document.description || document.name}>
										{document.name}
									</Typography>
								</TableCell>
								<TableCell>
									<Tooltip title={document.reason || status}>
										<Chip
											label={status}
											size="small"
											variant="outlined"
											color={STATUS_COLORS[status] || 'default'}
										/>
									</Tooltip>
								</TableCell>
								<TableCell align="right">
									<Typography variant="body2" color="text.secondary">
										{document.chunks ?? 0}
										{document.total ? ` / ${document.total}` : ''}
									</Typography>
								</TableCell>
								<TableCell>
									<Typography variant="body2" color="text.secondary">
										{formatDate(document.created)}
									</Typography>
								</TableCell>
								<TableCell>
									<Typography variant="body2" color="text.secondary">
										{formatDate(document.modified)}
									</Typography>
								</TableCell>
								<TableCell align="right">
									<IconButton
										size="small"
										aria-label={`Delete ${document.name}`}
										disabled={deleting}
										onClick={() => onDelete(document)}
									>
										<DeleteOutlineIcon fontSize="small" />
									</IconButton>
								</TableCell>
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
		</TableContainer>
	);
};

export default DocumentTable;