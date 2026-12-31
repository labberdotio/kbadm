import React from 'react';

import Box from '@mui/material/Box';
import Typography from '@mui/material/Typography';

/*
 * StatusBar
 *
 * The thin purple status strip along the bottom of the view, in the same
 * shape as the esgdashboard one: a status message on the left and the
 * record count plus the app/view breadcrumb on the right.
 */
const StatusBar = ({ status = 'Ready', details = [] }) => {
	return (
		<Box
			sx={{
				height: 24,
				flexShrink: 0,
				display: 'flex',
				alignItems: 'center',
				px: 1.5,
				gap: 2,
				bgcolor: 'primary.main',
				color: '#fff'
			}}
		>
			<Typography variant="caption" sx={{ fontWeight: 600 }}>
				{status}
			</Typography>
			<Box sx={{ ml: 'auto', display: 'flex', gap: 2.5 }}>
				{details.filter(Boolean).map((detail) => (
					<Typography key={detail} variant="caption">
						{detail}
					</Typography>
				))}
			</Box>
		</Box>
	);
};

export default StatusBar;