//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useRef } from 'react';
import { useOS, focusedWindow } from '../store/os';
import IconTile from './IconTile';

const MIN_W = 380;
const MIN_H = 240;
const MENUBAR_H = 30;

/**
 * A free floating window: draggable title bar, minimise/maximise/
 * close buttons, corner resize handle, focus-on-click z ordering.
 */
export default function WindowFrame(
	{
		win,
		def,
		children,
	}
) {

	const focusWindow = useOS((s) => s.focusWindow);
	const requestClose = useOS((s) => s.requestClose);
	const toggleMinimize = useOS((s) => s.toggleMinimize);
	const toggleMaximize = useOS((s) => s.toggleMaximize);
	const patchWindow = useOS((s) => s.patchWindow);
	// the focused window's title runs bright, the rest dim: the
	// Yaru behaviour, driven by the same z ordering the store keeps
	const focusedId = useOS((s) => focusedWindow(s.windows)?.id);
	const dragging = useRef(false);

	const startDrag = (e) => {
		if( e.button !== 0 || win.maximized ) {
			return;
		}
		focusWindow(win.id);
		dragging.current = true;
		const startX = e.clientX;
		const startY = e.clientY;
		const origX = win.x;
		const origY = win.y;

		const move = (ev) => {
			patchWindow(win.id, {
				x: Math.max(-win.w + 120, Math.min(innerWidth - 80, origX + ev.clientX - startX)),
				y: Math.max(MENUBAR_H, origY + ev.clientY - startY),
			});
		};
		const up = () => {
			dragging.current = false;
			window.removeEventListener('pointermove', move);
			window.removeEventListener('pointerup', up);
		};
		window.addEventListener('pointermove', move);
		window.addEventListener('pointerup', up);
	};

	const startResize = (e) => {
		if( e.button !== 0 || win.maximized ) {
			return;
		}
		e.stopPropagation();
		focusWindow(win.id);
		const startX = e.clientX;
		const startY = e.clientY;
		const origW = win.w;
		const origH = win.h;

		const move = (ev) => {
			patchWindow(win.id, {
				w: Math.max(MIN_W, origW + ev.clientX - startX),
				h: Math.max(MIN_H, origH + ev.clientY - startY),
			});
		};
		const up = () => {
			window.removeEventListener('pointermove', move);
			window.removeEventListener('pointerup', up);
		};
		window.addEventListener('pointermove', move);
		window.addEventListener('pointerup', up);
	};

	const style = win.maximized
		? { left: 0, top: MENUBAR_H, width: '100vw', height: `calc(100vh - ${MENUBAR_H}px)`, zIndex: win.z }
		: { left: win.x, top: win.y, width: win.w, height: win.h, zIndex: win.z };

	return (
		<div
			className={`window ${win.maximized ? 'maximized' : ''} ${
				focusedId === win.id ? 'active' : 'inactive'
			}`}
			style={style}
			onPointerDown={() => focusWindow(win.id)}
		>
			<div
				className="titlebar"
				onPointerDown={startDrag}
				onDoubleClick={() => toggleMaximize(win.id)}
			>
				<IconTile icon={def.icon} size="title" />
				{/* an app that is composing a document (Notes and the
				    editors, before its first save) makes the title an
				    editable field: it names the document the save
				    creates. It swallows the drag and the
				    double-click-maximise so typing never moves
				    the window. */}
				{win.titleEditable ? (
					<input
						className="title title-input"
						value={win.title ?? ''}
						placeholder="Document title"
						title="The document's title - the save creates it under this name"
						spellCheck={false}
						onPointerDown={(e) => e.stopPropagation()}
						onDoubleClick={(e) => e.stopPropagation()}
						onChange={(e) =>
							patchWindow(win.id, { title: e.target.value })
						}
					/>
				) : (
					<span className="title">{win.title || def.label}</span>
				)}
				{/* an app can portal its own controls in here - the
				    editors put their KB and document pickers here */}
				<span className="titlebar-slot" data-slot={win.id} />
				<span className="traffic">
					<button
						className="traffic-btn min"
						title="Minimise"
						onPointerDown={(e) => e.stopPropagation()}
						onClick={() => toggleMinimize(win.id)}
					>
						–
					</button>
					<button
						className="traffic-btn max"
						title={win.maximized ? 'Restore' : 'Maximise'}
						onPointerDown={(e) => e.stopPropagation()}
						onClick={() => toggleMaximize(win.id)}
					>
						□
					</button>
					<button
						className="traffic-btn close"
						title="Close"
						onPointerDown={(e) => e.stopPropagation()}
						// the store asks first when the window
						// carries unsaved changes
						onClick={() => requestClose(win.id)}
					>
						×
					</button>
				</span>
			</div>
			<div className="window-body">
				{children}
			</div>
			{!win.maximized && (
				<div
					className="resize-handle"
					onPointerDown={startResize}
				/>
			)}
		</div>
	);

}