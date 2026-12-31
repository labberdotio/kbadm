import React, { useState } from 'react';

import { useLocation, useNavigate } from 'react-router-dom';

import Box from '@mui/material/Box';
import Avatar from '@mui/material/Avatar';
import Collapse from '@mui/material/Collapse';
import Divider from '@mui/material/Divider';
import IconButton from '@mui/material/IconButton';
import List from '@mui/material/List';
import ListItemButton from '@mui/material/ListItemButton';
import ListItemText from '@mui/material/ListItemText';
import Tooltip from '@mui/material/Tooltip';
import Typography from '@mui/material/Typography';

import AutoStoriesIcon from '@mui/icons-material/AutoStories';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import LibraryBooksIcon from '@mui/icons-material/LibraryBooks';
import PersonIcon from '@mui/icons-material/Person';
import SettingsIcon from '@mui/icons-material/Settings';

/*
 * Shell
 *
 * Navigation-only shell used by the Knowledge Bases view, in the same
 * shape as the esgdashboard shell:
 *   - icon activity bar on the far left, one icon per view
 *   - navigation sidebar next to it listing the knowledge bases
 *
 * The shell carries no data of its own. The parent view passes the
 * sidebar `sections` it wants displayed, built from the API results:
 *
 *   { id, name, caption, path? }
 *
 * An item with a `path` navigates with react-router when clicked, so the
 * URL bar reflects the selected knowledge base (/kb/<name>).
 */

const ACTIVITY_BAR_WIDTH = 56;
const NAV_SIDEBAR_WIDTH = 264;

export const ACTIVITIES = [
	{ key: 'knowledgebases', label: 'Knowledge Bases', icon: LibraryBooksIcon, path: '/' }
];

/*
 * The activity whose view owns the given route path. The longest matching
 * path wins so the root '/' does not shadow the other views; falls
 * back to the first activity when nothing matches.
 */
export function activityForPath(pathname) {
	let match = ACTIVITIES[0];
	for (const activity of ACTIVITIES) {
		if (pathname.startsWith(activity.path) && activity.path.length > match.path.length) match = activity;
	}
	return match;
}

/*
 * Far-left icon rail (Activity bar), one icon per view
 */
function ActivityBar({ activityKey, onSelect }) {
	return (
		<Box
			component="nav"
			aria-label="Activity bar"
			sx={{
				width: `${ACTIVITY_BAR_WIDTH}px`,
				flexShrink: 0,
				display: 'flex',
				flexDirection: 'column',
				alignItems: 'center',
				py: 1,
				bgcolor: '#2d2d30',
				borderRight: '1px solid rgba(255,255,255,0.08)'
			}}
		>
			<Box sx={{ width: 36, height: 36, mb: 1, borderRadius: 1.5, bgcolor: 'primary.main', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
				<AutoStoriesIcon sx={{ color: '#fff', fontSize: 22 }} />
			</Box>
			<Box sx={{ display: 'flex', flexDirection: 'column', gap: 0.25, flex: 1 }}>
				{ACTIVITIES.map((activity) => {
					const Icon = activity.icon;
					const active = activity.key === activityKey;
					return (
						<Tooltip key={activity.key} title={activity.label} placement="right">
							<IconButton
								onClick={() => onSelect(activity.key)}
								aria-label={activity.label}
								sx={{
									color: active ? '#fff' : 'rgba(255,255,255,0.55)',
									borderLeft: '3px solid transparent',
									borderRadius: 0,
									'&:hover': { color: '#fff', bgcolor: 'rgba(255,255,255,0.08)' },
									...(active && { borderLeftColor: 'primary.main', bgcolor: 'rgba(255,255,255,0.06)' })
								}}
							>
								<Icon fontSize="medium" />
							</IconButton>
						</Tooltip>
					);
				})}
			</Box>
			<Tooltip title="Settings" placement="right">
				<IconButton sx={{ color: 'rgba(255,255,255,0.55)', '&:hover': { color: '#fff', bgcolor: 'rgba(255,255,255,0.08)' } }}>
					<SettingsIcon />
				</IconButton>
			</Tooltip>
		</Box>
	);
}

/*
 * Second column: collapsible navigation sections (Explorer).
 * Content comes from the parent view via the sections prop, never from here.
 */
function NavSidebar({ activity, sections, collapsed, selectedItemId, onSelectItem }) {
	const hasItems = sections.some((section) => section.items && section.items.length > 0);
	return (
		<Box
			component="aside"
			sx={{
				width: `${NAV_SIDEBAR_WIDTH}px`,
				flexShrink: 0,
				display: { xs: 'none', sm: 'flex' },
				flexDirection: 'column',
				bgcolor: 'background.paper',
				borderRight: '1px solid',
				borderColor: 'divider'
			}}
		>
			<Box sx={{ px: 2, py: 1.5, display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
				<Typography variant="overline" sx={{ fontWeight: 700, letterSpacing: 1 }}>
					{activity.label}
				</Typography>
			</Box>
			<Divider />
			<Box sx={{ flex: 1, overflowY: 'auto', py: 0.5 }}>
				{!hasItems && (
					<Typography variant="body2" color="text.secondary" sx={{ px: 2, py: 1.5 }}>
						Nothing to show yet.
					</Typography>
				)}
				{sections.map((section) => {
					if (!section.items || section.items.length === 0) return null;
					const isCollapsed = !!collapsed[`${activity.key}:${section.title}`];
					return (
						<Box key={section.title}>
							<ListItemButton
								onClick={() => onSelectItem(section.title)}
								sx={{ py: 0.5, px: 1.5, borderRadius: 0 }}
							>
								<ExpandMoreIcon
									sx={{
										fontSize: 18,
										color: 'text.secondary',
										mr: 0.5,
										transition: 'transform 0.15s',
										transform: isCollapsed ? 'rotate(-90deg)' : 'none'
									}}
								/>
								<Typography variant="body2" sx={{ fontWeight: 600, color: 'text.primary' }}>
									{section.title}
								</Typography>
							</ListItemButton>
							<Collapse in={!isCollapsed} unmountOnExit>
								<List disablePadding>
									{section.items.map((item) => {
										const selected = item.id === selectedItemId;
										return (
											<ListItemButton
												key={item.id}
												selected={selected}
												onClick={() => onSelectItem(item)}
												sx={{
													py: 0.75,
													pl: 4,
													pr: 1.5,
													borderRadius: 0,
													borderLeft: '3px solid transparent',
													...(selected && {
														borderLeftColor: 'primary.main',
														bgcolor: 'action.selected'
													}),
													'&:hover': { bgcolor: 'action.hover' }
												}}
											>
												<ListItemText
													primary={item.name}
													secondary={item.caption}
													primaryTypographyProps={{ variant: 'body2', noWrap: true, fontWeight: selected ? 600 : 400 }}
													secondaryTypographyProps={{ variant: 'caption', noWrap: true }}
												/>
											</ListItemButton>
										);
									})}
								</List>
							</Collapse>
						</Box>
					);
				})}
			</Box>
			<Divider />
			<Box sx={{ px: 2, py: 1.25, display: 'flex', alignItems: 'center', gap: 1.25 }}>
				<Avatar sx={{ width: 28, height: 28, bgcolor: 'primary.main' }}>
					<PersonIcon sx={{ fontSize: 18 }} />
				</Avatar>
				<Box sx={{ lineHeight: 1.2, minWidth: 0 }}>
					<Typography variant="body2" noWrap sx={{ fontWeight: 600 }}>
						KB Admin
					</Typography>
					<Typography variant="caption" color="text.secondary">
						Administrator
					</Typography>
				</Box>
			</Box>
		</Box>
	);
}

/*
 * Shell: activity bar + navigation sidebar, without any main content or data.
 * The active view comes from the router location; icon clicks navigate.
 */
const Shell = ({ sections = [], selectedItemId, onSelectItem }) => {
	const location = useLocation();
	const navigate = useNavigate();
	const [collapsed, setCollapsed] = useState({});

	const activity = activityForPath(location.pathname);

	function handleSelectActivity(key) {
		const target = ACTIVITIES.find((a) => a.key === key);
		if (!target || target.key === activity.key) return;
		navigate(target.path);
	}

	function handleToggleSection(title) {
		const key = `${activity.key}:${title}`;
		setCollapsed((prev) => ({ ...prev, [key]: !prev[key] }));
	}

	function handleSelectItem(item) {
		// section titles toggle their collapse state; items navigate
		if (typeof item === 'string') {
			handleToggleSection(item);
			return;
		}
		if (item.path) {
			if (item.path !== location.pathname) navigate(item.path);
			return;
		}
	}

	return (
		<Box sx={{ display: 'flex', minHeight: 0, flexShrink: 0 }}>
			<ActivityBar activityKey={activity.key} onSelect={handleSelectActivity} />
			<NavSidebar
				activity={activity}
				sections={sections}
				collapsed={collapsed}
				onSelectItem={handleSelectItem}
				selectedItemId={selectedItemId}
			/>
		</Box>
	);
};

export default Shell;