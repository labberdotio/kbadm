//
// Copyright (c) 2026, John Grundback
// All rights reserved.
//

import { useEffect } from 'react';
import { useOS } from '../store/os';

/**
 * The confirmation dialog the unsaved-changes guard raises: a small
 * card over a dimmed backdrop, centred on the desktop. Escape (or a
 * click on the backdrop) cancels; the confirm button runs the pending
 * action - closing a window that still has changes to lose.
 */
export default function ConfirmDialog() {

	const confirm = useOS((s) => s.confirm);
	const resolve = useOS((s) => s.resolveConfirm);

	// Escape cancels, the way a sheet would
	useEffect(() => {
		if( !confirm ) {
			return;
		}
		const onKey = (e) => {
			if( e.key === 'Escape' ) {
				e.stopPropagation();
				resolve(false);
			}
		};
		window.addEventListener('keydown', onKey, true);
		return () => window.removeEventListener('keydown', onKey, true);
	}, [confirm, resolve]);

	if( !confirm ) {
		return null;
	}

	return (
		<div
			className="confirm-backdrop"
			onClick={() => resolve(false)}
		>
			<div
				className="confirm-dialog"
				onClick={(e) => e.stopPropagation()}
			>
				<div className="confirm-title">{confirm.title}</div>
				{confirm.body && (
					<div className="confirm-body">{confirm.body}</div>
				)}
				<div className="confirm-actions">
					<button onClick={() => resolve(false)}>
						{confirm.cancelLabel ?? 'Cancel'}
					</button>
					<button
						className="confirm-btn"
						onClick={() => resolve(true)}
					>
						{confirm.confirmLabel ?? 'Confirm'}
					</button>
				</div>
			</div>
		</div>
	);

}