import React from 'react';

import Card from '@mui/material/Card';
import CardContent from '@mui/material/CardContent';
import CardHeader from '@mui/material/CardHeader';
import Divider from '@mui/material/Divider';

/*
 * MainCard
 *
 * The bordered content card used across the views: a title/subheader
 * header with a divider and the card content, in the same shape as the
 * esgdashboard MainCard.
 */
export default function MainCard({
	border = true,
	children,
	content = true,
	contentSX = {},
	divider = true,
	elevation,
	secondary,
	subheader,
	sx = {},
	title,
	...others
}) {
	return (
		<Card
			elevation={elevation || 0}
			sx={(theme) => ({
				position: 'relative',
				...(border && { border: `1px solid ${theme.vars.palette.divider}` }),
				borderRadius: 1,
				boxShadow: 'inherit',
				...(typeof sx === 'function' ? sx(theme) : sx || {})
			})}
			{...others}
		>
			{/* card header and action */}
			{title && (
				<CardHeader
					sx={{ p: 2.5 }}
					slotProps={{
						title: { variant: 'subtitle1' },
						action: { sx: { m: '0px auto', alignSelf: 'center' } }
					}}
					title={title}
					subheader={subheader}
					action={secondary}
				/>
			)}

			{/* content & header divider */}
			{title && divider && <Divider />}

			{/* card content */}
			{content && <CardContent sx={contentSX}>{children}</CardContent>}
		</Card>
	);
}