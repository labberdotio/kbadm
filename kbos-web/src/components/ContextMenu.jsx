//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';

/**
 * A context menu rendered into document.body through a portal, so its
 * fixed position is always viewport-relative no matter which
 * transformed or filtered ancestor (windows carry a backdrop blur)
 * triggered it. It opens next to the given point and is nudged back
 * into the viewport when it would overflow an edge.
 *
 * `items` is a list of { label, action, glyph?, shortcut? }; `title`
 * optionally heads the menu (the Files app uses it for the document
 * name). `glyph` is optional icon art shown before the label - the
 * Activities menu uses it for the app tiles. An item may also carry
 * `heading: true` to render as a non-clickable section label,
 * `checked: true` to show a check mark (the Files document menu's
 * tag list), and `keepOpen: true` to stay open after the click, so
 * several tags can be toggled in a row.
 */
export default function ContextMenu(
	{
		x,
		y,
		title,
		items,
		onClose,
	}
) {

	const ref = useRef(null);
	const [pos, setPos] = useState({ x, y });

	// Measure the rendered menu once and pull it back inside the
	// viewport when it would hang off an edge, keeping it as close
	// to the click point as possible.
	useLayoutEffect(() => {
		const el = ref.current;
		if( !el ) {
			return;
		}
		const r = el.getBoundingClientRect();
		const nx = Math.max(8, Math.min(x, innerWidth - r.width - 8));
		const ny = Math.max(8, Math.min(y, innerHeight - r.height - 8));
		if( nx !== pos.x || ny !== pos.y ) {
			setPos({ x: nx, y: ny });
		}
		// eslint-disable-next-line react-hooks/exhaustive-deps
	}, []);

	return createPortal(
		<>
			<div
				className="menu-scrim"
				onClick={onClose}
				onContextMenu={(e) => {
					e.preventDefault();
					onClose();
				}}
			/>
			<div
				ref={ref}
				className="context-menu"
				style={{ left: pos.x, top: pos.y }}
			>
				{title && (
					<div className="context-menu-title">{title}</div>
				)}
				{items.map((item) =>
					item.heading ? (
						<div key={item.label} className="context-menu-heading">
							{item.label}
						</div>
					) : (
						<button
							key={item.label}
							className={item.checked ? 'checked' : ''}
							onClick={() => {
								item.action();
								if( !item.keepOpen ) {
									onClose();
								}
							}}
						>
							<span className="context-item-text">
								{item.glyph && (
									<span className="context-menu-glyph">{item.glyph}</span>
								)}
								{item.label}
							</span>
							{item.checked && (
								<span className="context-check">✓</span>
							)}
							{item.shortcut && (
								<span className="context-shortcut">
									{item.shortcut}
								</span>
							)}
						</button>
					)
				)}
			</div>
		</>,
		document.body
	);

}